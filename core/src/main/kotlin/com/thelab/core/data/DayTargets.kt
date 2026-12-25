package com.thelab.core.data

import java.time.LocalDate

/* What to eat on one day. Every screen, the widget, habits and the weekly review ask here, so they always agree. */

enum class DayType { TRAINING, REST }

/** The targets that apply on one day. [type] is `null` when they are the same for every kind of day. */
data class DayTargets(val nutrients: Nutrients, val type: DayType?)

/** Looks up the targets of any day it was made for. See [Reader.dayTargets]. */
class DayTargetsLookup internal constructor(private val versions: List<Targets>, private val trainingDays: Set<LocalDate>) {
    /** `null` before the first targets. */
    fun on(day: LocalDate): DayTargets? {
        val targets = versionOn(day) ?: return null
        if (!targets.differByDay) return DayTargets(targets.everyDay, null)
        return if (day in trainingDays) DayTargets(targets.trainingDay ?: targets.everyDay, DayType.TRAINING)
        else DayTargets(targets.restDay ?: targets.everyDay, DayType.REST)
    }

    internal fun versionOn(day: LocalDate): Targets? = versions.lastOrNull { it.effectiveFrom <= day }
}

/** True with separate targets for training or rest days. */
val Targets.differByDay: Boolean get() = trainingDay != null || restDay != null

/** The targets for each day in the range. */
fun Reader.dayTargets(from: LocalDate, to: LocalDate): DayTargetsLookup {
    val versions = all(TARGETS).map { it.data }
    // Most people eat the same every day, and then nobody needs to know when they trained.
    return DayTargetsLookup(versions, if (versions.any { it.differByDay }) trainingDays(from, to) else emptySet())
}

fun Reader.dayTargets(day: LocalDate): DayTargets? = dayTargets(day, day).on(day)

/**
 * A training day is one with a workout that has a set done, or one that the program planned for that weekday, so that
 * breakfast can already count on it. A planned day stays one when the workout is skipped: the owner ate by the target
 * that was shown. A program without fixed days can't say so in advance.
 */
private fun Reader.trainingDays(from: LocalDate, to: LocalDate): Set<LocalDate> =
    plannedDays(from, to) + between(WORKOUT, from, to).filter { it.data.doneSets.isNotEmpty() }.map { it.data.day }
