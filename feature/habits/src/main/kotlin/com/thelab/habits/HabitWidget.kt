package com.thelab.habits

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import com.thelab.core.FeatureVisibility
import com.thelab.core.data.HabitNow
import com.thelab.core.data.LabStore
import com.thelab.core.data.habits
import com.thelab.core.openAppAt
import com.thelab.core.ui.AddWidgetCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime

/**
 * Today's habits on the Home Screen, each ticked with one tap. Never rename or move this class: Android would remove
 * the widget from the owner's Home Screen.
 */
class HabitWidget : AppWidgetProvider() {
    /** [HabitReceiver] does the work, because both need the same care to finish before Android stops the app. */
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        context.sendBroadcast(Intent(context, HabitReceiver::class.java).setAction(HabitReceiver.ALARM))
}

internal object HabitWidgets {
    private val oneAtATime = Mutex()

    /** One at a time, so that an older list never lands on top of a newer one. */
    suspend fun draw(app: Context, now: ZonedDateTime) = oneAtATime.withLock {
        val manager: AppWidgetManager = AppWidgetManager.getInstance(app) ?: return@withLock
        val widgets = manager.getAppWidgetIds(ComponentName(app, HabitWidget::class.java))
        if (widgets.isEmpty()) return@withLock
        // First, so that trouble with drawing can't leave yesterday's ticks there for good.
        drawAgainAtMidnight(app, now)
        manager.updateAppWidget(widgets, views(app, now))
    }

    suspend fun views(app: Context, now: ZonedDateTime): RemoteViews {
        if (!FeatureVisibility.load(app).isShown(HabitsFeature.id)) return message(app, R.string.habit_widget_hidden)
        val habits = try {
            LabStore.of(app).read { habits(now.toLocalDate()) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return message(app, R.string.habit_widget_unreadable)
        }
        val forToday = habits.filter { it.isForToday }
        return when {
            habits.isEmpty() -> message(app, R.string.habit_widget_none)
            forToday.isEmpty() -> message(app, if (habits.any { it.isOnHold }) R.string.habit_widget_on_hold else R.string.habit_widget_nothing_today)
            else -> list(app, forToday)
        }
    }

    private fun base(app: Context) = RemoteViews(app.packageName, R.layout.habit_widget).apply {
        setOnClickPendingIntent(android.R.id.background, openAppAt(app, HABITS_LINK))
    }

    private fun message(app: Context, text: Int) = base(app).apply {
        setTextViewText(R.id.done, "")
        setTextViewText(R.id.message, app.getString(text))
        setViewVisibility(R.id.message, View.VISIBLE)
        setViewVisibility(R.id.habits, View.GONE)
    }

    private fun list(app: Context, habits: List<HabitNow>) = base(app).apply {
        setTextViewText(R.id.done, habits.doneText())
        setViewVisibility(R.id.message, View.GONE)
        setViewVisibility(R.id.habits, View.VISIBLE)
        val rows = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
        for (habit in habits) rows.addItem(habit.habit.habitId.hashCode().toLong(), row(app, habit))
        setRemoteAdapter(R.id.habits, rows.build())
        setPendingIntentTemplate(R.id.habits, HabitReceiver.tickRows(app))
    }

    private fun row(app: Context, now: HabitNow) = RemoteViews(app.packageName, R.layout.habit_widget_row).apply {
        val done = now.isDoneToday
        val canTick = now.canChange(now.today)
        val goal = now.goalOn(now.today)
        setImageViewResource(
            R.id.tick,
            when {
                done -> R.drawable.widget_tick_done
                !canTick -> R.drawable.widget_tick_waiting
                goal != null -> R.drawable.widget_tick_add
                else -> R.drawable.widget_tick_open
            },
        )
        setTextViewText(R.id.name, now.habit.name)
        setTextViewText(R.id.summary, now.summary(withStrength = false))
        setContentDescription(R.id.row, listOfNotNull(now.habit.name, now.progressToday, if (done) "done" else "not done yet").joinToString())
        // Android reuses rows while scrolling. An empty one does nothing, but without it a tap would tick the habit that was in this row before.
        setOnClickFillInIntent(
            R.id.row,
            when {
                !canTick -> Intent()
                goal != null -> HabitReceiver.addIntent(now.habit.habitId, now.today, goal.step)
                else -> HabitReceiver.tickIntent(now.habit.habitId, now.today, !done)
            },
        )
    }

    /** Doesn't wake the phone: if it's asleep at midnight, this happens as soon as it wakes up. */
    @SuppressLint("MissingPermission") // USE_EXACT_ALARM is always granted, which this check doesn't know.
    private fun drawAgainAtMidnight(app: Context, now: ZonedDateTime) {
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        app.getSystemService(AlarmManager::class.java).setExact(AlarmManager.RTC, midnight, HabitReceiver.alarm(app, "midnight"))
    }
}

/** For Settings. */
@Composable
fun HabitWidgetCard() = AddWidgetCard("Habits widget", "Shows today's habits. One tap ticks each off, or adds to one with an amount.", "Add the habits widget", HabitWidget::class.java)
