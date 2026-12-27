package com.thelab.habits

import android.content.Context
import com.thelab.core.FeatureVisibility
import com.thelab.core.WeekTip
import com.thelab.core.data.HabitHistory
import com.thelab.core.data.Reader
import com.thelab.core.data.WeekReview
import com.thelab.core.data.habitWeeks
import java.time.LocalDate

/* What the Habits tab suggests for the week ahead, in the weekly review. */

/** One or two weeks like that happen to anyone. */
private const val WEEKS = 3

/** More would read like a list of failures. */
private const val MOST_HABITS = 2

internal fun Reader.habitWeekTips(week: WeekReview, today: LocalDate, context: Context, visibility: FeatureVisibility): List<WeekTip> {
    val times = ReminderTimes.of(context)
    val moves = if (visibility.isShown(HabitsFeature.REMINDERS.id)) with(times) { suggestedMoves(today) } else emptyList()
    val reminders = moves.map { move ->
        WeekTip(
            "habits.reminder.${move.habitId}", move.title(context), move.why(context), HabitInfo(move.habitId), "Change to ${move.to.text(context)}",
        ) { now -> with(times) { accept(move, now) } }
    }
    if (!week.isOver(today)) return reminders
    return reminders + habitWeeks(week.through, WEEKS, today).filter { it.isTooMuch() }.sortedBy { it.weeks.last().strength }.take(MOST_HABITS).map { habit ->
        val done = habit.weeks.map { "${it.done} of ${it.planned}" }.let { "${it.dropLast(1).joinToString(", ")} and ${it.last()}" }
        val smaller = if (habit.now.habit.goal != null) "a smaller amount or fewer days" else "fewer days"
        WeekTip(
            "habits.easier.${habit.now.habit.habitId}", "Make ${habit.now.habit.name} easier to keep",
            "The last $WEEKS weeks had $done. Try $smaller, and add more once it sticks.", EditHabit(habit.now.habit.habitId),
        )
    }
}

/** At most half of what was planned, week after week, with the plan it still has. Nothing about a habit that ticks itself is up to its plan. */
private fun HabitHistory.isTooMuch(): Boolean {
    val habit = now.habit
    if (habit.paused || habit.auto != null || weeks.size < WEEKS) return false
    // Not when it was changed since, nor for a habit that asks for so little that there is nothing to take away.
    return habit.effectiveFrom <= weeks.first().from && weeks.all { it.daysOnHold == 0 && it.planned > 1 && it.done * 2 <= it.planned }
}
