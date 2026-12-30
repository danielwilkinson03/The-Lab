package com.thelab.core.data

import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime

/*
 * A rough guess of how recovered each muscle is, from the sets it got and the time since. In studies a muscle is mostly
 * back to its strength one to two days after a few sets, and three days or more after many sets or sets to failure. Sleep,
 * food and how hard the sets were are left out, so always show it as a guess.
 */

/** A session with this many sets leaves a muscle with nothing at first. */
private const val EMPTY_AFTER = 8.0

/** An exercise tires its helping muscles about half as much. */
private const val HELPING = 0.5
private const val LEAST_HOURS = 24.0
private const val HOURS_PER_SET = 5.0

/** More sets than this in one workout don't make it take longer. */
private const val MOST_SETS = 12.0
private const val FRESH = 0.95

/** How long after a workout it can still matter. */
private val LONGEST = (LEAST_HOURS + HOURS_PER_SET * MOST_SETS).toLong()

/**
 * @property share from 0 to 1.
 * @property readyAt about when it is fresh again, or `null` when it is.
 * @property lastDay when it was last trained, as far as that still matters. @property sets what it got that day.
 */
data class Recovery(val share: Double, val readyAt: OffsetDateTime?, val lastDay: LocalDate, val sets: MuscleSets) {
    val fresh: Boolean get() = readyAt == null
}

/** Only the muscles that were trained in the last days. All others are fresh. */
fun Reader.recovery(now: OffsetDateTime): Map<Muscle, Recovery> {
    // A day more on both sides, for workouts in another time zone.
    val today = now.toLocalDate()
    val workouts = between(WORKOUT, today.minusDays(LONGEST / 24 + 2), today.plusDays(1)).map { it.data }
        .filter { it.endedAt != null && Duration.between(it.endedAt, now).toHours() < LONGEST }
    val worked = workouts.map { it to listOf(it).muscleSets() }
    return worked.flatMap { it.second.keys }.distinct().associateWith { muscle ->
        val trained = worked.mapNotNull { (workout, muscles) -> muscles[muscle]?.let { workout to it } }
        fun share(at: OffsetDateTime) = 1 - trained.sumOf { (workout, sets) -> tired(sets, Duration.between(workout.endedAt, at)) }.coerceIn(0.0, 1.0)
        val lastDay = trained.maxOf { it.first.day }
        val that = trained.filter { it.first.day == lastDay }.map { it.second }
        Recovery(
            share = share(now),
            readyAt = if (share(now) >= FRESH) null else (1..LONGEST).map(now::plusHours).let { hours -> hours.firstOrNull { share(it) >= FRESH } ?: hours.last() },
            lastDay = lastDay,
            sets = MuscleSets(that.sumOf { it.main }, that.sumOf { it.helping }),
        )
    }
}

/** What is left of one workout [after] it, where 1 is all the muscle has. */
private fun tired(sets: MuscleSets, after: Duration): Double {
    val count = minOf(sets.main + HELPING * sets.helping, MOST_SETS)
    val hours = LEAST_HOURS + HOURS_PER_SET * count
    return count / EMPTY_AFTER * (1 - after.toMinutes() / 60.0 / hours).coerceIn(0.0, 1.0)
}
