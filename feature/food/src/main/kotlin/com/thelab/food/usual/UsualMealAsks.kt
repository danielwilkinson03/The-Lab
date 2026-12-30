package com.thelab.food.usual

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.thelab.core.Background
import com.thelab.core.FeatureVisibility
import com.thelab.core.Voice
import com.thelab.core.data.AutoMode
import com.thelab.core.data.Automation
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.LabStore
import com.thelab.core.data.NUTRITION_DAY
import com.thelab.core.data.NutritionDay
import com.thelab.core.data.USUAL_DAYS
import com.thelab.core.data.modeOf
import com.thelab.core.openAppAt
import com.thelab.core.ui.usuallyAround
import com.thelab.food.FoodFeature
import com.thelab.food.R
import com.thelab.food.log.FoodLog
import com.thelab.food.log.LogTime
import com.thelab.food.log.kcalText
import com.thelab.food.log.macroText
import com.thelab.food.log.summary
import com.thelab.food.log.total
import com.thelab.food.plan.FORGOTTEN_AFTER
import com.thelab.food.plan.PLAN_PART
import com.thelab.food.plan.plannedMeals
import com.thelab.food.today.FOOD_LINK
import com.thelab.food.today.usualName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime

/** There is no "Do it": food is never logged without a tap. */
val USUAL_MEALS = Automation(
    "usual-meals", "Usual meals",
    "Brings up a meal in a notification when it's time for it, if you eat it most days. One tap logs it. Nothing is logged without your tap.",
    modes = listOf(AutoMode.ASK, AutoMode.OFF),
)

/** The owner can change how it sounds in Android's settings. Never rename it: that undoes their choice. */
internal const val USUAL_MEALS_CHANNEL = "usual_meals"

/** Together with the meal's key as the tag, so that each meal has one notification at most. */
internal const val USUAL_MEAL_ID = 20

/** When to look again after the saved data couldn't be read. */
private const val RETRY_MINUTES = 30L

/** How long Undo stays in the list of notifications. After that it is still in the app. */
private val UNDO_SHOWN = Duration.ofMinutes(10)

private const val FOODS = "foods"

private val foodsJson = ListSerializer(FoodEntry.serializer())

/** Brings up each usual meal at its time, unless it was eaten already. One alarm waits for the next, whichever it is. */
object UsualMealAsks {
    private val oneAtATime = Mutex()

    /** Call when the app starts. Follows every save, so food logged anywhere takes its notification away. */
    fun keepUpToDate(app: Context) {
        // Made before any screen. A screen that is being drawn can't read what another thread makes meanwhile, and the app would close.
        FoodLog.of(app)
        Background.of(app).launch { merge(LabStore.of(app).everySave, FeatureVisibility.changes(app)).conflate().collect { update(app) } }
    }

    internal suspend fun update(app: Context, now: ZonedDateTime = ZonedDateTime.now()) = oneAtATime.withLock {
        val notifications = app.getSystemService(NotificationManager::class.java)
        val clock = now.toLocalDateTime()
        val plan = try {
            if (FeatureVisibility.load(app).isShown(FoodFeature.id)) read(app, clock) else Plan(emptyList(), null, null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { // Unreadable data. The app says so, and nothing here is known to be out of date.
            setAlarm(app, clock.plusMinutes(RETRY_MINUTES), now)
            return@withLock
        }
        val today = Today(app, clock.toLocalDate())
        val shown = notifications.activeNotifications.filter { it.id == USUAL_MEAL_ID }.associate { it.tag to it.notification }
        for (key in shown.keys) if (key !in today.answered && plan.open.none { it.key == key }) notifications.cancel(key, USUAL_MEAL_ID)
        // While Android doesn't show them, none counts as brought up.
        if (notifications.areNotificationsEnabled()) {
            for (usual in plan.open) {
                if (usual.key in today.answered) continue
                val foods = usual.meal.entries.map { FoodLog.of(app).current(it) }
                val isNew = usual.key !in today.broughtUp && usual.isOnTime(clock)
                // A recipe may have changed since. Silently: it isn't news.
                val isBehind = shown[usual.key]?.let { it.extras.getString(FOODS) != foods.asText() } == true
                if (isNew || isBehind) ask(app, notifications, usual, foods, usual.key == plan.first, now, silently = !isNew)
                // Only now, so that a phone that dies in between asks twice rather than never.
                today.broughtUp += usual.key
            }
        }
        setAlarm(app, plan.next, now)
    }

    /** [open] are the meals whose time has come. [first] is the key of the day's first meal, until something was eaten. */
    private class Plan(val open: List<UsualMeal>, val first: String?, val next: LocalDateTime?)

    private suspend fun read(app: Context, clock: LocalDateTime): Plan {
        val today = clock.toLocalDate()
        val planShown = FeatureVisibility.load(app).isShown(PLAN_PART.id)
        val (history, planned, fasted) = LabStore.of(app).read {
            if (modeOf(USUAL_MEALS) == AutoMode.OFF) null
            else Triple(
                between(FOOD_ENTRY, today.minusDays(USUAL_DAYS), today).map { it.data },
                if (planShown) plannedMeals(today) else emptyList(),
                get(NUTRITION_DAY, today)?.data?.status == NutritionDay.Status.FASTED,
            )
        } ?: return Plan(emptyList(), null, null)
        val eaten = history.filter { it.day == today }
        val meals = mealsToExpect(history, today)
        val forToday = meals.filter { today.dayOfWeek in it.weekdays }
        return Plan(
            open = if (fasted) emptyList() else forToday.filter { it.isOpen(clock, eaten, planned, forToday) },
            first = forToday.firstOrNull()?.key.takeIf { eaten.isEmpty() },
            // Tomorrow also knows what was eaten today, which can make a meal regular.
            next = forToday.map { today.atTime(it.at) }.filter { it > clock }.minOrNull()
                ?: mealsToExpect(history, today.plusDays(1)).next(today.atTime(LocalTime.MAX)),
        )
    }

    /** Logs what the notification showed. A second tap finds it logged already, and does nothing. */
    internal suspend fun log(app: Context, key: String, day: LocalDate, at: LocalTime, foods: List<FoodEntry>, now: ZonedDateTime) = oneAtATime.withLock {
        // After a while it was more likely eaten on time than just now, the same as for a planned meal.
        val usually = day.atTime(at).atZone(now.zone)
        val time = LogTime(day, (if (now.toLocalDate() == day && now <= usually.plusMinutes(FORGOTTEN_AFTER)) now else usually).toOffsetDateTime())
        val notifications = app.getSystemService(NotificationManager::class.java)
        val change = try {
            FoodLog.of(app).logUsual(foods, time, "${at.usuallyAround()}. You tapped Log it in the notification.", now.toOffsetDateTime())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { // Nothing was saved. The notification stays, to try again.
            return@withLock
        }
        if (change == null) return@withLock // The update that follows takes the notification away, unless this meal was just logged with it.
        Today(app, now.toLocalDate()).answered += key
        notifications.notify(
            key, USUAL_MEAL_ID,
            base(app).setContentTitle("Logged ${foods.summary()}")
                .setContentText(foods.map { it.nutrients }.total().kcalText())
                .setOnlyAlertOnce(true)
                .setTimeoutAfter(UNDO_SHOWN.toMillis())
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(base(app).setContentTitle("Meal logged").build())
                .addAction(Notification.Action.Builder(null, "Undo", UsualMealReceiver.undo(app, key, change)).build())
                .build(),
        )
    }

    internal suspend fun undo(app: Context, key: String, change: String, now: ZonedDateTime) = oneAtATime.withLock {
        val undone = try {
            FoodLog.of(app).undoUsual(change, now.toOffsetDateTime())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { // Nothing was changed. The button stays, to try again.
            return@withLock
        }
        val notifications = app.getSystemService(NotificationManager::class.java)
        if (undone) notifications.cancel(key, USUAL_MEAL_ID)
        else notifications.notify(
            key, USUAL_MEAL_ID,
            base(app).setContentTitle("Nothing to undo").setContentText("This food was changed or taken back since.")
                .setOnlyAlertOnce(true).setTimeoutAfter(UNDO_SHOWN.toMillis()).build(),
        )
    }

    // Does nothing until the owner allows notifications, which the Food page asks.
    @SuppressLint("MissingPermission")
    private fun ask(app: Context, notifications: NotificationManager, usual: UsualMeal, foods: List<FoodEntry>, isFirst: Boolean, now: ZonedDateTime, silently: Boolean) {
        notifications.createNotificationChannel(
            NotificationChannel(USUAL_MEALS_CHANNEL, "Usual meals", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "A meal you eat most days, at its usual time, to log with one tap."
            },
        )
        val time = now.toLocalDate().atTime(usual.at).atZone(now.zone)
        val end = minOf(time.plusHours(HOURS_SHOWN), now.toLocalDate().plusDays(1).atStartOfDay(now.zone))
        fun timed() = base(app).setWhen(time.toInstant().toEpochMilli()).setShowWhen(true).setTimeoutAfter(Duration.between(now, end).toMillis())
        val numbers = foods.map { it.nutrients }.total()
        val names = foods.joinToString { it.name }
        notifications.notify(
            usual.key, USUAL_MEAL_ID,
            timed().setContentTitle(Voice.of(app).timeFor(usualName(usual.at, isFirst)))
                .setContentText("${numbers.kcalText()}  ·  $names")
                .setStyle(Notification.BigTextStyle().bigText("$names\n${numbers.kcalText()}  ·  ${numbers.macroText()}"))
                .setOnlyAlertOnce(silently)
                .addExtras(Bundle().apply { putString(FOODS, foods.asText()) })
                // What it is stays off a locked screen, unless the phone is set to show private notifications there.
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(timed().setContentTitle("Usual meal").build())
                .addAction(Notification.Action.Builder(null, "Log it", UsualMealReceiver.log(app, usual, now.toLocalDate(), foods.asText())).build())
                .build(),
        )
    }

    private fun base(app: Context) = Notification.Builder(app, USUAL_MEALS_CHANNEL)
        .setSmallIcon(R.drawable.ic_food)
        .setCategory(Notification.CATEGORY_REMINDER)
        .setAutoCancel(true)
        .setContentIntent(openAppAt(app, FOOD_LINK))

    @SuppressLint("MissingPermission") // USE_EXACT_ALARM is always granted, which this check doesn't know.
    private fun setAlarm(app: Context, next: LocalDateTime?, now: ZonedDateTime) {
        val alarms = app.getSystemService(AlarmManager::class.java)
        val alarm = UsualMealReceiver.alarm(app)
        if (next == null) alarms.cancel(alarm)
        else alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.atZone(now.zone).toInstant().toEpochMilli(), alarm)
    }

    /** The meals that were brought up on [day], and those that were logged from their notification. Only today matters, so another day starts empty. */
    private class Today(app: Context, private val day: LocalDate) {
        private val saved = app.getSharedPreferences("usual_meals", Context.MODE_PRIVATE)

        var broughtUp by Keys("brought_up")
        var answered by Keys("answered")

        private inner class Keys(private val name: String) {
            operator fun getValue(today: Today, property: Any?): Set<String> =
                if (saved.getString("day", null) == day.toString()) saved.getStringSet(name, null).orEmpty().toSet() else emptySet()

            operator fun setValue(today: Today, property: Any?, keys: Set<String>) {
                val isNewDay = saved.getString("day", null) != day.toString()
                saved.edit().apply { if (isNewDay) clear() }.putString("day", day.toString()).putStringSet(name, keys).apply()
            }
        }
    }
}

/** [meal] such as "breakfast" or "10 AM meal". */
private fun Voice.timeFor(meal: String) = when (this) {
    Voice.PLAIN -> "Your usual $meal"
    Voice.HYPE -> "FUEL UP! Your usual $meal"
    Voice.SERGEANT -> "Chow time. Your usual $meal"
    Voice.SCIENTIST -> "Predicted: your usual $meal"
}

private fun List<FoodEntry>.asText() = Json.encodeToString(foodsJson, this)

/** Gets the taps on a notification, the alarm, and the news that the phone restarted or its clock changed. */
class UsualMealReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending: PendingResult? = goAsync()
        Background.of(context).launch {
            try {
                handle(context.applicationContext, intent)
            } finally {
                pending?.finish()
            }
        }
    }

    internal suspend fun handle(app: Context, intent: Intent, now: ZonedDateTime = ZonedDateTime.now()) {
        val key = intent.getStringExtra(KEY)
        when (intent.action) {
            LOG -> UsualMealAsks.log(
                app, key!!, LocalDate.parse(intent.getStringExtra(DAY)), LocalTime.parse(intent.getStringExtra(AT)),
                Json.decodeFromString(foodsJson, intent.getStringExtra(FOODS)!!), now,
            )
            UNDO -> UsualMealAsks.undo(app, key!!, intent.getStringExtra(CHANGE)!!, now)
        }
        // Also when nothing was saved, so that what the owner sees is how things are.
        UsualMealAsks.update(app, now)
    }

    internal companion object {
        private const val LOG = "com.thelab.food.LOG_USUAL"
        private const val UNDO = "com.thelab.food.UNDO_USUAL"
        private const val ALARM = "com.thelab.food.USUAL_ALARM"
        private const val KEY = "key"
        private const val DAY = "day"
        private const val AT = "at"
        private const val CHANGE = "change"

        /** Carries the food itself, so that a tap logs exactly what was on screen. */
        fun log(app: Context, usual: UsualMeal, day: LocalDate, foods: String): PendingIntent = button(
            app, to(app, LOG).setData(Uri.fromParts("usual", "$day/${usual.key}", null))
                .putExtra(KEY, usual.key).putExtra(DAY, day.toString()).putExtra(AT, usual.at.toString()).putExtra(FOODS, foods),
        )

        fun undo(app: Context, key: String, change: String): PendingIntent =
            button(app, to(app, UNDO).setData(Uri.fromParts("usual", change, null)).putExtra(KEY, key).putExtra(CHANGE, change))

        fun alarm(app: Context): PendingIntent = button(app, to(app, ALARM))

        // Android tells two buttons apart by their address, not by what goes along.
        private fun button(app: Context, intent: Intent) =
            PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        private fun to(app: Context, action: String) =
            Intent(app, UsualMealReceiver::class.java).setAction(action).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
    }
}
