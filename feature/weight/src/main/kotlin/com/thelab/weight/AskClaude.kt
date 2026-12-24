package com.thelab.weight

import com.thelab.core.data.daysThrough
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import java.time.LocalDate

/** The Weight page for Claude: the trend and the days first listed, or `null` before the first weigh-in. */
internal fun askAbout(history: WeightHistory, today: LocalDate): String? {
    val (unit, trend) = history
    if (trend == null) return null
    val from = maxOf(history.days.first().day, today.minusDays(DAYS_LISTED - 1L))
    val days = from.daysThrough(today).asReversed().flatMap { day ->
        val weighIns = history.weighIns[day].orEmpty().map { unit.text(it.data.weightG) }
        weighIns.ifEmpty { listOf(NO_WEIGH_IN) }.map { "- ${day.inFull()}: $it" }
    }
    return askClaudeText(
        "My weight, as of ${today.inFull()}",
        "Trend: ${unit.text(trend.weightG)}, estimated from weigh-ins up to ${trend.day.inFull()}",
        *trend.changes.map { (label, change) -> "$label: ${unit.changeOrWhyNot(change)}" }.toTypedArray(),
        "",
        "Weigh-ins, newest first:",
        *days.toTypedArray(),
    )
}
