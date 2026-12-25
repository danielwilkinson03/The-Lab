package com.thelab.core.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/* What to eat on one day. Every screen, the widget, habits and the weekly review ask here, so they always agree. */

enum class DayType {
    TRAINING,
    REST,
    /** In a [LifePause]: maintenance, whatever the phase and whether or not there was training. */
    ON_HOLD,
}

/**
 * The targets that apply on one day.
 *
 * @property type `null` when they are the same for every kind of day.
 * @property shiftCal how much more or less than usual [nutrients] has, to save for a big day. See [ShiftedWeek].
 */
data class DayTargets(val nutrients: Nutrients, val type: DayType?, val shiftCal: Long = 0)

/** Looks up the targets of any day it was made for. See [Reader.dayTargets]. */
class DayTargetsLookup internal constructor(
    private val versions: List<Targets>, private val trainingDays: Set<LocalDate>, private val shifts: Map<LocalDate, Long>,
    private val pauses: List<LifePause>,
) {
    /** `null` before the first targets. */
    fun on(day: LocalDate): DayTargets? {
        val usual = usualOn(day) ?: return null
        val old = usual.nutrients.energyCal ?: return usual
        val new = old.shifted(shiftOn(day))
        return if (new == old) usual else usual.copy(nutrients = usual.nutrients.withEnergy(new), shiftCal = new - old)
    }

    /** The same without what is saved for a big day. */
    internal fun usualOn(day: LocalDate): DayTargets? {
        val targets = versionOn(day) ?: return null
        maintenanceOn(day)?.let { return DayTargets(it, DayType.ON_HOLD) }
        if (!targets.differByDay) return DayTargets(targets.everyDay, null)
        return if (day in trainingDays) DayTargets(targets.trainingDay ?: targets.everyDay, DayType.TRAINING)
        else DayTargets(targets.restDay ?: targets.everyDay, DayType.REST)
    }

    /** What a pause makes of the average day, or `null` when nothing is on hold on [day]. */
    internal fun maintenanceOn(day: LocalDate): Nutrients? {
        val energy = pauses.lastOrNull { day in it }?.energyCal ?: return null
        return versionOn(day)?.takeIf { it.everyDay.energyCal != null }?.movedTo(energy, day)?.everyDay
    }

    internal fun shiftOn(day: LocalDate): Long = shifts[day] ?: 0

    internal fun versionOn(day: LocalDate): Targets? = versions.lastOrNull { it.effectiveFrom <= day }
}

/** True with separate targets for training or rest days. */
val Targets.differByDay: Boolean get() = trainingDay != null || restDay != null

/** The targets for each day in the range. */
fun Reader.dayTargets(from: LocalDate, to: LocalDate): DayTargetsLookup {
    val versions = all(TARGETS).map { it.data }
    // Most people eat the same every day, and then nobody needs to know when they trained.
    return DayTargetsLookup(
        versions,
        if (versions.any { it.differByDay }) trainingDays(from, to) else emptySet(),
        between(TARGET_SHIFT, from, to).associate { it.data.day to it.data.energyCal },
        lifePauses(),
    )
}

fun Reader.dayTargets(day: LocalDate): DayTargets? = dayTargets(day, day).on(day)

/** Training days a week in a program with fixed days, averaged over the next four weeks. `null` without such a program. */
fun Reader.plannedTrainingDaysAWeek(today: LocalDate): Int? =
    plannedDays(today, today.plusDays(27)).size.takeIf { it > 0 }?.let { aWeek(it, 28) }

/** Training days a week over the last four weeks, or `null` with less than two weeks to go by. */
fun Reader.recentTrainingDaysAWeek(today: LocalDate): Int? {
    val lifted = between(WORKOUT, today.minusDays(28), today.minusDays(1)).filter { it.data.doneSets.isNotEmpty() }.map { it.data.day }.toSet()
    val days = ChronoUnit.DAYS.between(lifted.minOrNull() ?: return null, today)
    return if (days < 14) null else aWeek(lifted.size, days)
}

private fun aWeek(count: Int, days: Long) = (count * 7.0 / days).roundToInt().coerceIn(1, 7)

/**
 * A training day is one with a workout that has a set done, or one that the program planned for that weekday, so that
 * breakfast can already count on it. A planned day stays one when the workout is skipped: the owner ate by the target
 * that was shown. A program without fixed days can't say so in advance.
 */
private fun Reader.trainingDays(from: LocalDate, to: LocalDate): Set<LocalDate> =
    plannedDays(from, to) + between(WORKOUT, from, to).filter { it.data.doneSets.isNotEmpty() }.map { it.data.day }
