package com.thelab.habits

import com.thelab.core.data.DayCalendar
import com.thelab.core.data.HabitNow
import com.thelab.core.ui.asName
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import java.time.LocalDate
import java.time.YearMonth

/** The Habits page for Claude, or `null` when no habit is listed. Paused habits are left out, because the page hides them too. */
internal fun askAbout(habits: List<HabitNow>, today: LocalDate, withStrength: Boolean): String? {
    val (forToday, others) = habits.filterNot { it.habit.paused }.partition { it.isForToday }
    if (forToday.isEmpty() && others.isEmpty()) return null
    return askClaudeText(
        "My habits, as of ${today.inFull()}",
        *forToday.map { "- ${it.line(withStrength)} · ${if (it.isDoneToday) "done today" else "not done yet today"}" }.toTypedArray(),
        *others.map { "- ${it.line(withStrength)} · ${if (it.isOnHold) "on hold" else "not needed today"}" }.toTypedArray(),
        if (withStrength) "\nStrength goes from 0 to 100%. It rises each time I do the habit and falls a little when I miss a planned time." else null,
    )
}

private fun HabitNow.line(withStrength: Boolean) = "${habit.name.asName(100)}: ${summary(withStrength)}"

/** One calendar for Claude: its streaks, and the last twelve months. `null` when nothing was ever done. */
internal fun askAbout(name: String, calendar: DayCalendar, everyDay: Boolean): String? {
    val since = calendar.since ?: return null
    val now = YearMonth.from(calendar.today)
    val months = generateSequence(maxOf(YearMonth.from(since), now.minusMonths(11))) { it.plusMonths(1) }.takeWhile { it <= now }
    return askClaudeText(
        "My calendar for \"${name.asName(100)}\", as of ${calendar.today.inFull()}",
        "- Streak: ${calendar.streak.run { text(current) }}, longest ${calendar.streak.run { text(longest) }}",
        "- In all: ${days(calendar.total)}",
        *months.map { "- ${it.name()}: ${calendar.countText(it.atDay(1), it.atEndOfMonth(), everyDay)}" }.toList().toTypedArray(),
    )
}
