package com.thelab.workouts.history

import com.thelab.core.data.WeightUnit
import com.thelab.core.ui.asName
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import java.time.LocalDate

/** The Records page for Claude, or `null` when there are none. */
internal fun askAbout(lifts: List<ExerciseRecords>, unit: WeightUnit, today: LocalDate): String? {
    if (lifts.isEmpty()) return null
    val lines = lifts.flatMap { lift ->
        listOf("", lift.name.asName(100)) + lift.records.map { record ->
            "- ${record.label()}: ${listOfNotNull(record.valueText(unit), record.from(unit)?.let { "from $it" }, record.day.inFull()).joinToString(", ")}"
        }
    }
    return askClaudeText("My lifting records, as of ${today.inFull()}, the exercise done last first", *lines.toTypedArray())
}

/** One week of the Weekly sets page for Claude, or `null` when there is nothing in it. */
internal fun askAbout(week: Week, today: LocalDate): String? {
    val rows = week.goalRows(today) + week.otherRows()
    if (rows.isEmpty()) return null
    val going = if (week.isGoing(today)) ", which isn't over yet" else ""
    return askClaudeText(
        "My sets per muscle in the week of ${week.start.inFull()}$going: ${setsText(week.total)}",
        listOfNotNull(WHAT_COUNTS, "\"14 of 16\" is what I did and my own goal.".takeIf { week.goals.isNotEmpty() }).joinToString(" "),
        "",
        *rows.map { "- ${it.label}: ${it.value}, ${it.hint.replaceFirstChar(Char::lowercase)}" }.toTypedArray(),
    )
}
