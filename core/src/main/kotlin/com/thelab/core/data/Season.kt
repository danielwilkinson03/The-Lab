package com.thelab.core.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/*
 * The whole cycle of bulks, cuts and maintenance. Nothing here is saved: it is read from the phases and the weight
 * trend. A block lasts until the next one starts, so only first days are ever chosen.
 */

/** A bulk, a cut or a time of holding weight, from its first day until the next one starts. */
data class Block(
    /** The newest plan for it. Changing the pace on the way doesn't start another block. */
    val goal: Goal,
    val from: LocalDate,
    /** The last day, or `null` when nothing is planned after it. */
    val until: LocalDate?,
    /** The trend on its first day, or for a planned one the weight to expect then. */
    val startWeightG: Long?,
    /** The trend when it ended, or the weight to expect by then. `null` while it has no end, or without a weight. */
    val endWeightG: Long?,
    /** The day the goal weight comes at the planned pace, even when that is after [until]. */
    val reachesGoalOn: LocalDate?,
)

/** @property weightG where the expected weights start from, last known on [weightDay]. */
data class Season(
    val today: LocalDate,
    val past: List<Block>,
    val current: Block?,
    val planned: List<Block>,
    val weightG: Long?,
    val weightDay: LocalDate?,
) {
    val ahead: List<Block> get() = listOfNotNull(current) + planned

    /** The weight on [day], from today on, if every block keeps its pace. An estimate, never a promise. */
    fun expectedOn(day: LocalDate): Long? = weightG?.let { it + ahead.map { block -> Stretch(block.goal, block.from) }.changeBetween(today, day) }

    /**
     * When the next block could start: once the last one reaches its goal weight, or else after a usual length for
     * it. Always after today, and after the last block's first day.
     */
    fun nextStart(): LocalDate {
        val last = ahead.lastOrNull() ?: return today.plusWeeks(4)
        val least = maxOf(last.from, today)
        val usual = least.plusWeeks(usualWeeks(last.goal.phase))
        return last.reachesGoalOn?.takeIf { it > least && it <= today.plusYears(5) } ?: usual
    }

    /** What would come of following [goal] from today on, with the planned blocks still to come. [past] stays as it is. */
    fun trying(goal: Goal): Season {
        val from = current?.takeIf { it.goal.phase == goal.phase }?.from ?: today
        val blocks = (listOf(Stretch(goal, from)) + planned.map { Stretch(it.goal, it.from) }).blocks(today, weightG) { day ->
            if (day == current?.from) current.startWeightG else weightG
        }
        return copy(current = blocks.first(), planned = blocks.drop(1))
    }

    /** How far a picture of it should go. */
    fun horizon(): LocalDate = nextStart().coerceAtMost(maxOf(ahead.lastOrNull()?.from ?: today, today).plusYears(1))
}

/** A starting guess for how long a phase without a goal weight lasts. */
private fun usualWeeks(phase: Goal.Phase): Long = when (phase) {
    Goal.Phase.BULK -> 16
    Goal.Phase.CUT -> 10
    Goal.Phase.MAINTAIN -> 4
}

private data class Stretch(val goal: Goal, val from: LocalDate)

/** The planned change in grams, added up over the stretches first and rounded once. */
private fun List<Stretch>.changeBetween(from: LocalDate, to: LocalDate): Long = Math.round(
    withIndex().sumOf { (i, stretch) ->
        val start = maxOf(stretch.from, from)
        val end = minOf(getOrNull(i + 1)?.from ?: to, to)
        (stretch.goal.weeklyChangeG ?: 0) * maxOf(0, ChronoUnit.DAYS.between(start, end))
    } / 7.0,
)

/** What each stretch comes to. [measured] is the weight on a day that has come. */
private fun List<Stretch>.blocks(today: LocalDate, weightG: Long?, measured: (LocalDate) -> Long?): List<Block> {
    fun weightOn(day: LocalDate) = if (day > today) weightG?.let { it + changeBetween(today, day) } else measured(day)
    return mapIndexed { i, stretch ->
        val next = getOrNull(i + 1)?.from
        val startWeight = weightOn(stretch.from)
        Block(
            goal = stretch.goal,
            from = stretch.from,
            until = next?.minusDays(1),
            startWeightG = startWeight,
            endWeightG = next?.let(::weightOn),
            reachesGoalOn = if (next != null && next <= today) null else
                (if (stretch.from > today) startWeight else weightG)?.let { stretch.goal.reachedOn(it, maxOf(stretch.from, today)) },
        )
    }
}

/** All blocks as of [today]. Pass [without] to leave out a planned one that is about to be changed. */
fun Reader.season(today: LocalDate, without: LocalDate? = null): Season {
    // Of two that start on the same day, the newest change counts.
    val versions = all(GOAL).associateBy({ it.data.effectiveFrom }, { it.data }).values.sortedBy { it.effectiveFrom }
    val (started, planned) = versions.partition { it.effectiveFrom <= today }
    val stretches = buildList<Stretch> {
        for (goal in started) {
            val before = lastOrNull()
            if (before?.goal?.phase == goal.phase) set(lastIndex, Stretch(goal, before.from)) else add(Stretch(goal, goal.effectiveFrom))
        }
        for (goal in planned) if (goal.effectiveFrom != without) add(Stretch(goal, goal.effectiveFrom))
    }
    val trend = latest(WEIGHT_TREND_DAY, today)?.data
    val weightG = trendWeight(today)
    val blocks = stretches.blocks(today, weightG) { trendAround(it, today) }
    val (begun, ahead) = blocks.partition { it.from <= today }
    return Season(today, begun.dropLast(1), begun.lastOrNull(), ahead, weightG, trend?.day ?: latest(WEIGH_IN, today)?.data?.day)
}

/** The trend on [day], or the nearest one within a week: before it if possible. */
private fun Reader.trendAround(day: LocalDate, today: LocalDate): Long? =
    (between(WEIGHT_TREND_DAY, day.minusDays(7), day).lastOrNull() ?: between(WEIGHT_TREND_DAY, day, minOf(day.plusDays(7), today)).firstOrNull())?.data?.weightG

/** When someone of [weightG] on [from] gets to the goal weight. `null` when it is already reached or never will be. */
private fun Goal.reachedOn(weightG: Long, from: LocalDate): LocalDate? {
    val pace = weeklyChangeG?.takeIf { it != 0L } ?: return null
    val left = (goalWeightG ?: return null) - weightG
    if (left == 0L || (left > 0) != (pace > 0)) return null
    return from.plusDays((abs(left) * 7 + abs(pace) - 1) / abs(pace))
}

/** A lifting program that starts together with a planned block. [program] is as it is now, and may have been put away. */
data class PlannedSwitch(val goal: Goal, val program: Program)

/** The programs that planned blocks switch to, soonest first. */
fun Reader.plannedSwitches(today: LocalDate): List<PlannedSwitch> {
    val followed = all(ACTIVE_PROGRAM).filter { it.data.effectiveFrom > today }.associate { it.data.effectiveFrom to it.data.programId }
    if (followed.isEmpty()) return emptyList()
    val programs = all(PROGRAM).associate { it.data.programId to it.data }
    return all(GOAL).associate { it.data.effectiveFrom to it.data }.values.sortedBy { it.effectiveFrom }.mapNotNull { goal ->
        followed[goal.effectiveFrom]?.let(programs::get)?.let { PlannedSwitch(goal, it) }
    }
}
