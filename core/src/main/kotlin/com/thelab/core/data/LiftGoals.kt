package com.thelab.core.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.sqrt

/*
 * How a lift is doing against its goal, worked out from finished workouts each time it is shown. Nothing here is saved.
 * docs/WORKOUTS.md has the rules in words.
 */

/** An estimate older than this says little about now, and after a break this long the pace starts over. */
private const val RECENT_DAYS = 28L

/** How far back the pace looks. */
private const val PACE_WEEKS = 12

/** Fewer weeks than this could be a good and a bad day instead of a pace. */
const val LEAST_PACE_WEEKS = 4

/** Nobody keeps one pace for longer than this, so a date further away would be made up. */
private const val FARTHEST_DAYS = 365L

/** @property recent the best estimated max of the last 4 weeks. */
data class GoalProgress(val goal: LiftGoal, val recent: BestSet?, val outlook: Outlook)

/** What can honestly be said about when a goal is reached. */
sealed interface Outlook {
    /** The weight itself was lifted since the goal was set. [set] is the first time. */
    data class Lifted(val set: BestSet) : Outlook

    /** The estimated max is there, but the weight hasn't been lifted. */
    data object WithinReach : Outlook

    /** Around [day] at the pace of the last weeks, which goes from [paceG] on [paceDay] in a straight line. */
    data class Expected(val day: LocalDate, val paceDay: LocalDate, val paceG: Double) : Outlook

    data object OverAYear : Outlook

    /** @property weeks how many weeks it looked at. */
    data class NotRising(val weeks: Int) : Outlook

    /** It goes up, but jumps around so much that chance could explain it. */
    data object Uneven : Outlook

    /** @property weeks how many weeks have an estimate so far, of [LEAST_PACE_WEEKS]. */
    data class TooEarly(val weeks: Int) : Outlook

    data class Away(val lastDone: LocalDate) : Outlook
}

/** How this exercise is doing against [goal]. The sessions are those of [liftSessions]. The [lighter] weeks, easier days and the days of [easeBacks] say nothing about the pace. */
fun List<LiftSession>.progress(goal: LiftGoal, today: LocalDate, lighter: List<LighterWeek> = emptyList(), easeBacks: List<EaseBack> = emptyList()): GoalProgress {
    // A workout can be dated ahead of a phone that changed time zone.
    val sessions = filter { it.workout.day <= today }
    val tops = sessions.mapNotNull { it.top(Best.ESTIMATED_MAX) }
    // Days that were lighter on purpose say nothing about the pace.
    val full = sessions.filterNot { session -> session.workout.easier || lighter.any { session.workout.day in it } || easeBacks.any { session.workout.day in it } }.mapNotNull { it.top(Best.ESTIMATED_MAX) }
    val recent = tops.filter { it.day > today.minusDays(RECENT_DAYS) }.maxByOrNull { it.value }
    // Newest first, so the first time is the last one.
    val lifted = sessions.filter { it.workout.day >= goal.since }.mapNotNull { it.top(Best.WEIGHT) }.lastOrNull { it.value >= goal.weightG }
    val outlook = when {
        lifted != null -> Outlook.Lifted(lifted)
        tops.isEmpty() -> Outlook.TooEarly(0)
        recent == null -> Outlook.Away(tops.first().day)
        recent.value >= goal.weightG -> Outlook.WithinReach
        else -> full.ifEmpty { tops }.pace(goal.weightG, today)
    }
    return GoalProgress(goal, recent, outlook)
}

/**
 * A straight line through the best estimate of each week. The best, because most programs also have lighter days that
 * say nothing about strength. Weeks count back from the last workout, so that a new week never starts with a light day.
 */
private fun List<BestSet>.pace(goalG: Long, today: LocalDate): Outlook {
    val last = first().day
    val sinceBreak = 1 + zipWithNext().takeWhile { (newer, older) -> ChronoUnit.DAYS.between(older.day, newer.day) <= RECENT_DAYS }.size
    val weeks = take(sinceBreak).groupBy { ChronoUnit.DAYS.between(it.day, last).toInt() / 7 }.filterKeys { it < PACE_WEEKS }
    if (weeks.size < LEAST_PACE_WEEKS) return Outlook.TooEarly(weeks.size)

    // Days before the last workout, as negative numbers, so that the line is at `level` on that day.
    val points = weeks.values.map { week -> week.maxBy { it.value } }.map { -ChronoUnit.DAYS.between(it.day, last).toDouble() to it.value.toDouble() }
    val middleX = points.map { it.first }.average()
    val middleY = points.map { it.second }.average()
    val spread = points.sumOf { (x, _) -> (x - middleX) * (x - middleX) }
    val perDay = points.sumOf { (x, y) -> (x - middleX) * (y - middleY) } / spread
    val level = middleY - perDay * middleX
    if (perDay <= 0) return Outlook.NotRising(weeks.keys.max() + 1)
    val misses = points.sumOf { (x, y) -> (y - level - perDay * x).let { it * it } }
    val uncertainty = sqrt(misses / (points.size - 2) / spread)
    if (perDay < 2 * uncertainty) return Outlook.Uneven

    // A whole number of days can come out a hair above it.
    val days = ceil((goalG - level) / perDay - 0.001)
    if (days > FARTHEST_DAYS + ChronoUnit.DAYS.between(last, today)) return Outlook.OverAYear
    // The line can already be there while no set was. Then it could be any day, and a week is as exact as this gets.
    return Outlook.Expected(maxOf(last.plusDays(days.toLong()), today.plusDays(7)), last, level)
}

/** Every goal, by the id of its exercise. */
fun Reader.liftGoals(): Map<String, LiftGoal> =
    all(EXERCISE_SETTINGS).mapNotNull { (id, _, settings) -> settings.goal?.let { id to it } }.toMap()
