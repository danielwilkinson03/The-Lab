package com.thelab.core.data

import java.time.LocalDate

/*
 * Days with so little food in the log that some of it is probably missing. They look like eating less, so they pull the
 * averages and the calories burned down. Only the owner knows, so the app asks, and a yes or no is saved as the day's mark.
 */

/** There is no "Do it": a real day of eating little must never be left out by itself. */
val LOW_DAYS = Automation(
    id = "low-days",
    label = "Days that look low",
    description = "Asks in the weekly review whether you logged everything on a day with far less food than usual. The weekly calorie update waits up to three days for your answer.",
    modes = listOf(AutoMode.ASK, AutoMode.OFF),
)

/** Less than this share of a usual day, and of the day's target, looks low. */
private const val LOW_PERCENT = 60

/** With fewer days to compare with, only the target says what is usual. */
private const val DAYS_TO_COMPARE = 5

/** @property usualCal the middle one of the days around it. @property targetCal what that day's target was. At least one is known. */
data class LowDay(val day: LocalDate, val energyCal: Long, val usualCal: Long?, val targetCal: Long?)

/**
 * The finished days from [from] through [to] to ask about, oldest first. Not those the owner already said something about,
 * nor days on hold, nor those too old to matter for the calories burned.
 */
fun Reader.lowDays(from: LocalDate, to: LocalDate, today: LocalDate): List<LowDay> {
    if (modeOf(LOW_DAYS) == AutoMode.OFF) return emptyList()
    val first = maxOf(from, today.minusDays(BURNED_DAYS))
    val last = minOf(to, today.minusDays(1))
    if (first > last) return emptyList()
    // A day with unknown calories says on its own page that it is higher than it looks.
    val known = foodDays(first.minusDays(BURNED_DAYS), last).filter { it.status == DayStatus.LOGGED && Nutrient.ENERGY !in it.unknown }
    val answered = between(NUTRITION_DAY, first, last).map { it.data.day }.toSet()
    val pauses = lifePauses()
    val targets = dayTargets(first, last)
    return known.filter { it.day >= first && it.day !in answered && !pauses.cover(it.day) }.mapNotNull { day ->
        val energy = day.totals.energyCal!!
        val others = known.filter { it.day != day.day && it.day >= day.day.minusDays(BURNED_DAYS) }.map { it.totals.energyCal!! }.sorted()
        val usual = others.takeIf { it.size >= DAYS_TO_COMPARE }?.let { it[it.size / 2] }
        val target = targets.on(day.day)?.nutrients?.energyCal
        // Both have to agree: after a bulk turns into a cut, or when saving up for a big day, less is as planned.
        val isLow = listOfNotNull(usual, target).let { all -> all.isNotEmpty() && all.all { energy * 100 < it * LOW_PERCENT } }
        if (isLow) LowDay(day.day, energy, usual, target) else null
    }
}
