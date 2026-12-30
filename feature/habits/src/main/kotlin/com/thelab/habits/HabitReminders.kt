package com.thelab.habits

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import com.thelab.core.FeatureVisibility
import com.thelab.core.Voice
import com.thelab.core.data.HabitNow
import com.thelab.core.data.LabStore
import com.thelab.core.data.habitReminders
import com.thelab.core.data.habits
import com.thelab.core.openAppAt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime

/** The owner can change how it sounds in Android's settings. Never rename it: that undoes their choice. */
internal const val REMINDERS_CHANNEL = "habit_reminders"

/** Together with the habit's id as the tag, so that each habit has one reminder at most. */
internal const val REMINDER_ID = 10

/** How long into the night a reminder still counts for the day before. */
private val NIGHT = Duration.ofHours(3)

/** When to look again after the saved data couldn't be read. */
private val RETRY = Duration.ofMinutes(30)

private const val DAY = "day"

/** Reminds the owner of habits that aren't done yet. One alarm waits for the next time, whichever habit it is for. */
internal object HabitReminders {
    private val oneAtATime = Mutex()

    /**
     * Shows what is due, takes away what no longer applies, and sets the alarm for the next time.
     *
     * Something is due when its time came since the alarm was last set, however late this runs. So a phone that was off
     * at the time catches up when it starts, and a reminder set for a time that has passed today waits for tomorrow.
     */
    suspend fun update(app: Context, now: ZonedDateTime) = oneAtATime.withLock {
        val saved = app.getSharedPreferences("habit_reminders", Context.MODE_PRIVATE)
        val notifications = app.getSystemService(NotificationManager::class.java)
        // By the clock on the wall, so that a trip to another time zone doesn't shift it.
        val clock = now.toLocalDateTime()
        val waitingFor = saved.getString("next", null)?.let(LocalDateTime::parse)
        val shown = notifications.activeNotifications.filter { it.id == REMINDER_ID }
            .associate { it.tag to it.notification }

        val plan = try {
            if (FeatureVisibility.load(app).run { isShown(HabitsFeature.id) && isShown(HabitsFeature.REMINDERS.id) }) read(app, clock) else Plan(emptyList(), null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { // Unreadable data. The app says so, and nothing here is known to be out of date.
            // The alarm that led here is used up. With "next" left as it was, the retry catches up.
            if (waitingFor != null) setAlarm(app, maxOf(waitingFor, clock + RETRY), now)
            return@withLock
        }

        for ((habitId, old) in shown) {
            val day = old.extras.getString(DAY)?.let(LocalDate::parse)
            if (plan.waiting.none { it.habitId == habitId && it.at.toLocalDate() == day }) notifications.cancel(habitId, REMINDER_ID)
        }
        for (reminder in plan.waiting) {
            val isDue = waitingFor != null && reminder.at in waitingFor..clock
            // One that is still there says how far along the habit is, so it changes with every glass. Silently: it isn't news.
            val isBehind = shown[reminder.habitId]?.let { !it.says(reminder) } == true
            if (isDue || isBehind) show(app, notifications, reminder, now, silently = !isDue)
        }
        // Only now, so that a phone that dies in between reminds twice rather than never.
        saved.edit().putString("next", plan.next?.toString()).apply()
        setAlarm(app, plan.next, now)
    }

    private class Reminder(val now: HabitNow, val at: LocalDateTime, private val voice: Voice) {
        val habitId get() = now.habit.habitId
        val goal get() = now.goalOn(now.today)
        val text: String
            get() = now.habit.auto?.explanation ?: voice.notDone(at.toLocalDate().toEpochDay() + now.habit.habitId.hashCode()).let { if (goal == null && now.habit.timesAWeek == null) it else "$it · ${now.summary(withStrength = false)}" }
        val button: String? get() = if (now.habit.auto != null) null else goal?.let { "Add ${it.step}" } ?: "Done"
    }

    private fun Notification.says(reminder: Reminder) =
        extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() == reminder.text && actions?.firstOrNull()?.title?.toString() == reminder.button

    /** The same all day for one habit, so that a reminder on screen is only drawn again when something changed. */
    private fun Voice.notDone(turn: Long): String = when (this) {
        Voice.PLAIN -> "Not done yet"
        Voice.HYPE -> pick(turn, "It's GO time!", "You've got this!", "Time to shine!")
        Voice.SERGEANT -> pick(turn, "You're up. Move", "On your feet, this one's next", "Time to get it done")
        Voice.SCIENTIST -> pick(turn, "Awaiting today's data", "Status: pending", "Next step of the protocol")
    }

    /** [waiting] are the reminders whose time has come for a habit that still isn't done. */
    private class Plan(val waiting: List<Reminder>, val next: LocalDateTime?)

    private suspend fun read(app: Context, clock: LocalDateTime): Plan = LabStore.of(app).read {
        val times = habitReminders()
        if (times.isEmpty()) return@read Plan(emptyList(), null)
        val today = clock.toLocalDate()
        val habitsToday = habits(today)
        val voice = Voice.of(app)
        fun waiting(habits: List<HabitNow>) = habits.mapNotNull { habit ->
            times[habit.habit.habitId]?.let { Reminder(habit, habit.today.atTime(it), voice) }
                ?.takeIf { habit.isForToday && !habit.isDoneToday && !habit.needsTarget && it.at <= clock }
        }
        val lastNight = if (clock < today.atStartOfDay() + NIGHT) waiting(habits(today.minusDays(1))) else emptyList()
        val forToday = waiting(habitsToday)
        Plan(
            // One per habit: today's takes the place of last night's.
            waiting = lastNight.filter { late -> forToday.none { it.habitId == late.habitId } } + forToday,
            next = habitsToday.filterNot { it.habit.paused }.mapNotNull { times[it.habit.habitId] }.minOfOrNull { clock.next(it) },
        )
    }

    private fun LocalDateTime.next(time: LocalTime): LocalDateTime = toLocalDate().atTime(time).let { if (it > this) it else it.plusDays(1) }

    // Does nothing until the owner allows notifications, which the app asks when a reminder is set.
    @SuppressLint("MissingPermission")
    private fun show(app: Context, notifications: NotificationManager, reminder: Reminder, now: ZonedDateTime, silently: Boolean) {
        notifications.createNotificationChannel(
            NotificationChannel(REMINDERS_CHANNEL, "Habit reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "At the times you set, on days when a habit isn't done yet."
            },
        )
        val habit = reminder.now.habit
        val day = reminder.at.toLocalDate()
        val end = day.plusDays(1).atStartOfDay(now.zone) + NIGHT
        fun base() = Notification.Builder(app, REMINDERS_CHANNEL)
            .setSmallIcon(R.drawable.ic_habits)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setWhen(reminder.at.atZone(now.zone).toInstant().toEpochMilli())
            .setShowWhen(true)
            .setTimeoutAfter(Duration.between(now, end).toMillis())
            .setAutoCancel(true)
            .setContentIntent(openAppAt(app, HABITS_LINK))
        val notification = base()
            .setContentTitle(habit.name)
            .setContentText(reminder.text)
            .setOnlyAlertOnce(silently)
            .addExtras(Bundle().apply { putString(DAY, day.toString()) })
            // Which habit it is stays off a locked screen, unless the phone is set to show private notifications there.
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle("Habit reminder").build())
        reminder.button?.let {
            notification.addAction(Notification.Action.Builder(null, it, HabitReceiver.reminderButton(app, habit.habitId, day, reminder.goal?.step)).build())
        }
        notifications.notify(habit.habitId, REMINDER_ID, notification.build())
    }

    @SuppressLint("MissingPermission") // USE_EXACT_ALARM is always granted, which this check doesn't know.
    private fun setAlarm(app: Context, next: LocalDateTime?, now: ZonedDateTime) {
        val alarms = app.getSystemService(AlarmManager::class.java)
        val alarm = HabitReceiver.alarm(app, "reminder")
        if (next == null) alarms.cancel(alarm)
        else alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.atZone(now.zone).toInstant().toEpochMilli(), alarm)
    }
}
