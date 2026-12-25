package com.thelab.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/*
 * One switch for when life gets in the way. Only the pause itself is saved. Habits, targets and the program are never
 * touched: whoever reads them looks at the pause too, so turning it off brings everything back by itself.
 */

/** Every pause, past ones included. Saved with [startLifePause] and [endLifePause], and never two at the same time. */
val LIFE_PAUSE = EntryKind("life_pause", LifePause.serializer(), LifePause::check)

private const val MOST_CAL = 100_000_000L

@Serializable
data class LifePause(
    /** The first day. */
    val day: Day,
    /** The last day, or `null` while it is on. */
    @SerialName("last_day") val lastDay: Day?,
    val reason: Reason,
    /** What to eat on each of its days to hold weight, worked out when it started. `null` without a calorie target. */
    @SerialName("energy_cal") val energyCal: Long?,
) {
    @Serializable
    enum class Reason {
        @SerialName("sick") SICK,
        @SerialName("traveling") TRAVELING,
        @SerialName("swamped") SWAMPED,
    }

    operator fun contains(other: LocalDate) = other >= day && (lastDay == null || other <= lastDay)

    internal fun check() {
        checkDay(day)
        lastDay?.let(::checkDay)
        require(lastDay == null || lastDay >= day) { "a pause can't end before it starts" }
        require(energyCal == null || energyCal in LEAST_CAL..MOST_CAL) { "the calories are out of range" }
    }
}

/** For the end of a sentence. */
val LifePause.Reason.whileText: String
    get() = when (this) {
        LifePause.Reason.SICK -> "while you're sick"
        LifePause.Reason.TRAVELING -> "while you're traveling"
        LifePause.Reason.SWAMPED -> "while you're swamped"
    }

/** Oldest first. */
fun Reader.lifePauses(): List<LifePause> = all(LIFE_PAUSE).map { it.data }

/** The one that is on, if any. */
fun Reader.lifePause(): LifePause? = lifePauses().lastOrNull { it.lastDay == null }

/** True when [day] is in one of these. */
fun List<LifePause>.cover(day: LocalDate): Boolean = any { day in it }

/** Does nothing while one is on. */
fun Editor.startLifePause(reason: LifePause.Reason, today: LocalDate) {
    if (lifePause() == null) add(LIFE_PAUSE, LifePause(today, null, reason, maintenance(today)))
}

/** Yesterday was the last day, so today is a normal one again. One from today is gone, as if it never was. */
fun Editor.endLifePause(today: LocalDate) {
    for ((id, _, pause) in all(LIFE_PAUSE)) {
        if (pause.lastDay != null) continue
        if (pause.day >= today) delete(LIFE_PAUSE, id) else change(LIFE_PAUSE, id, pause.copy(lastDay = today.minusDays(1)))
    }
}

/**
 * The calories that hold weight. That is what the owner burns, or without an estimate the current target without the
 * part that is there to gain or lose. `null` when there is no calorie target to replace.
 */
fun Reader.maintenance(today: LocalDate): Long? {
    val target = inForce(TARGETS, today)?.data?.everyDay?.energyCal ?: return null
    val goal = inForce(GOAL, today)?.data
    if (goal == null || goal.phase == Goal.Phase.MAINTAIN) return maxOf(LEAST_CAL, target)
    val burned = burned(today).estimate?.perDayCal
    val pace = goal.weeklyChangeG ?: usualPace(goal.phase, trendWeight(today))
    return maxOf(LEAST_CAL, if (burned != null) energyFor(burned, 0) else energyFor(target, -pace))
}

/** What a program with a cycle of weeks stands still for. */
data class Standstill(val lighter: List<LighterWeek>, val pauses: List<LifePause>) {
    /** How many weeks it stood still from [since], the first day of the cycle, until the week of [day]. */
    internal fun weeksBefore(day: LocalDate, since: LocalDate, weekStart: WeekStart): Int =
        lighter.weeksBefore(day, since) + pausedWeeks(day, since, weekStart)

    /**
     * Weeks that were mostly in a pause. The program takes those again. Days of a whole lighter week are left out,
     * because the cycle already stands still for that one.
     */
    private fun pausedWeeks(day: LocalDate, since: LocalDate, weekStart: WeekStart): Int {
        val first = maxOf(since, (pauses.minOfOrNull { it.day } ?: return 0).weekStart(weekStart))
        val whole = lighter.filter { it.isWhole }
        return (0 until ChronoUnit.WEEKS.between(first, day.weekStart(weekStart))).count { n ->
            val week = first.plusWeeks(n)
            week.daysThrough(week.plusDays(6)).count { pauses.cover(it) && whole.none { lighter -> it in lighter } } >= MOST_OF_A_WEEK
        }
    }

    companion object {
        val NONE = Standstill(emptyList(), emptyList())
        private const val MOST_OF_A_WEEK = 4
    }
}

fun Reader.standstill() = Standstill(lighterWeeks(), lifePauses())
