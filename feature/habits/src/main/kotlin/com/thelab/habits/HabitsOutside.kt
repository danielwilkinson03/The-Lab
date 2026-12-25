package com.thelab.habits

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.thelab.core.FeatureVisibility
import com.thelab.core.data.Editor
import com.thelab.core.data.HabitNow
import com.thelab.core.data.addToHabit
import com.thelab.core.data.LabStore
import com.thelab.core.data.habits
import com.thelab.core.data.setHabitDone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZonedDateTime

/** Opens the Habits tab from a reminder or the widget. */
internal const val HABITS_LINK = "the-lab:habits"

private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/** What habits show outside the app: the reminders and the widget. Both follow what is saved, so a tick counts wherever it was made. */
object HabitsOutside {
    /** Call when the app starts. Brings both up to date now, after each save and when something is hidden or shown. */
    fun keepUpToDate(app: Context) {
        scope.launch { merge(LabStore.of(app).everySave, FeatureVisibility.changes(app)).conflate().collect { update(app) } }
    }

    internal suspend fun update(app: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        HabitReminders.update(app, now)
        HabitWidgets.draw(app, now)
    }
}

/** Gets the ticks from reminders and the widget, the alarms, and the news that the phone restarted or its clock changed. */
class HabitReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending: PendingResult? = goAsync()
        scope.launch {
            try {
                handle(context.applicationContext, intent)
            } finally {
                pending?.finish()
            }
        }
    }

    internal suspend fun handle(app: Context, intent: Intent, now: ZonedDateTime = ZonedDateTime.now()) {
        if (intent.action == TICK) {
            val id = intent.getStringExtra(HABIT_ID)
            val day = intent.getStringExtra(DAY)
            val add = intent.getIntExtra(ADD, 0)
            if (id != null && day != null) save(app) { change(id, LocalDate.parse(day), add, intent.getBooleanExtra(DONE, true)) }
        }
        // Also when nothing was saved, so that what the owner sees is how things are.
        HabitsOutside.update(app, now)
    }

    private suspend fun save(app: Context, change: Editor.() -> Unit) = try {
        LabStore.of(app).edit(change)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) { // Nothing was saved. The reminder and the widget still show it as not done.
    }

    /**
     * Nothing changes when the habit works in another way than when this was drawn: it may tick itself by now, or have
     * begun or stopped counting toward an amount.
     */
    private fun Editor.change(habitId: String, day: LocalDate, add: Int, done: Boolean) {
        val now: HabitNow = habits(day).firstOrNull { it.habit.habitId == habitId && it.canChange(day) } ?: return
        if ((now.goalOn(day) != null) != (add > 0)) return
        if (add > 0) addToHabit(habitId, day, add) else setHabitDone(habitId, day, done)
    }

    internal companion object {
        const val TICK = "com.thelab.habits.TICK"
        const val ALARM = "com.thelab.habits.ALARM"
        private const val HABIT_ID = "habit"
        private const val DAY = "day"
        private const val DONE = "done"
        private const val ADD = "add"

        /**
         * Says what it wants instead of "the other way", so a double tap can't undo itself. The day goes along too: a tap
         * just after midnight counts for the day that was on screen.
         */
        fun tickIntent(habitId: String, day: LocalDate, done: Boolean): Intent =
            Intent().putExtra(HABIT_ID, habitId).putExtra(DAY, day.toString()).putExtra(DONE, done)

        /** For a habit with a goal. Unlike a tick, each tap counts. */
        fun addIntent(habitId: String, day: LocalDate, amount: Int): Intent =
            Intent().putExtra(HABIT_ID, habitId).putExtra(DAY, day.toString()).putExtra(ADD, amount)

        /** The button of one reminder. It adds [add], or ticks the habit when that is `null`. */
        fun reminderButton(app: Context, habitId: String, day: LocalDate, add: Int?): PendingIntent = PendingIntent.getBroadcast(
            app, 0,
            // Android tells two buttons apart by their address, not by what goes along.
            to(app, TICK).setData(Uri.parse("habit:$habitId/$day${if (add == null) "" else "/add"}"))
                .putExtras(if (add == null) tickIntent(habitId, day, done = true) else addIntent(habitId, day, add)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        /** For all rows of the widget. Each row fills in its own [tickIntent] or [addIntent], which is why this one can change. It only reaches this app. */
        fun tickRows(app: Context): PendingIntent =
            PendingIntent.getBroadcast(app, 0, to(app, TICK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

        /** [name] tells the alarms apart. */
        fun alarm(app: Context, name: String): PendingIntent =
            PendingIntent.getBroadcast(app, 0, to(app, ALARM).setData(Uri.parse("alarm:$name")), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        private fun to(app: Context, action: String) =
            Intent(app, HabitReceiver::class.java).setAction(action).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
    }
}
