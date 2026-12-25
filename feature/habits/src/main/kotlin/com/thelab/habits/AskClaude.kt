package com.thelab.habits

import com.thelab.core.data.HabitNow
import com.thelab.core.ui.asName
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import java.time.LocalDate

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
