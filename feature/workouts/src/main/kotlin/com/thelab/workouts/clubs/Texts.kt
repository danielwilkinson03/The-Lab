package com.thelab.workouts.clubs

import com.thelab.core.data.Best
import com.thelab.core.data.WeightUnit
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.workouts.history.from
import com.thelab.workouts.history.label
import com.thelab.workouts.history.valueText
import com.thelab.workouts.session.label
import java.time.LocalDate

private val NUMBERS = listOf("No", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten")

private fun number(plates: Int) = NUMBERS.getOrNull(plates) ?: "$plates"

internal fun clubName(plates: Int) = if (plates == 0) "Before the first plate" else "${number(plates)}-plate club"

/** Such as "79 lb to three plates (315 lb)". */
internal fun Standing.nextText(): String {
    val next = plates + 1
    return "$toGo ${unit.label} to ${number(next).lowercase()} ${if (next == 1) "plate" else "plates"} ($nextWeight ${unit.label})"
}

/** What to know about a club that only the estimate has reached. `null` once the weight was lifted. */
internal fun Standing.estimateText(): String? =
    if (plates == 0 || lifted) null else "By your estimated max. You haven't logged a set with ${unit.clubWeight(plates)} ${unit.label} yet."

/** What a club is, for the top of the page. */
internal val WeightUnit.clubRule get() = "One plate is the bar with one $plate $label plate on each side, ${clubWeight(1)} $label in all. Each club after that is one more plate on each side."

/** The Plate clubs page for Claude, or `null` when nothing was lifted yet. */
internal fun askAbout(standings: List<Standing>, today: LocalDate): String? {
    val unit = standings.firstOrNull()?.unit ?: return null
    val lines = standings.flatMap { standing ->
        val best = standing.best
        listOfNotNull(
            "",
            "${standing.lift.label}: ${clubName(standing.plates)}" + standing.since?.let { ", first reached on ${it.inFull()}" }.orEmpty(),
            "- ${best.label()}: ${listOfNotNull(best.valueText(unit), best.from(unit).takeIf { best.best == Best.ESTIMATED_MAX }?.let { "from $it" }, best.day.inFull()).joinToString(", ")}",
            standing.estimateText()?.let { "- $it" },
            "- ${standing.nextText()}",
        )
    }
    return askClaudeText("My plate clubs, as of ${today.inFull()}. ${unit.clubRule}", *lines.toTypedArray())
}
