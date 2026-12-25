package com.thelab.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.pow

/*
 * When the owner usually does something, worked out from what was logged. Nothing extra is saved, so it can never
 * disagree with the log.
 */

/** How many days to look back. Older ones have faded to almost nothing. */
const val USUAL_DAYS = 56L

/** After this many days, a day counts half as much. A new routine takes over in two to three weeks. */
private const val HALF_AS_MUCH_DAYS = 14.0

/**
 * @property fit how likely it is to happen about now, from 0 to 1.
 * @property at the time in the middle of all the times it was done, or the first guess.
 * @property learned false when [at] is only the first guess.
 */
data class UsualTime(val fit: Double, val at: LocalTime, val learned: Boolean)

/**
 * How well [now] fits the [times] that something was done, one for each day before today. `null` without any time or guess.
 *
 * @param days the days on which it could have been done. The ones without a time make it less likely.
 * @param guess the time to go by until there is a history. It counts as one day, so it soon stops mattering.
 * @param late how likely it still is once its time is long past, from 0 to 1.
 */
fun usualTime(times: Map<LocalDate, LocalTime>, days: Collection<LocalDate>, now: ZonedDateTime, guess: LocalTime? = null, late: Double = 0.0): UsualTime? {
    val today = now.toLocalDate()
    val past = times.filterKeys { it < today }
    if (past.isEmpty() && guess == null) return null
    val clock = now.toLocalTime()
    var likely = if (guess == null) 0.0 else closeness(clock, guess, late)
    var all = if (guess == null) 0.0 else 1.0
    for (day in past.keys + days.filter { it < today }) {
        val weight = day.weight(today)
        all += weight
        past[day]?.let { likely += weight * closeness(clock, it, late) }
    }
    return UsualTime(likely / all, if (past.isEmpty()) guess!! else middle(past, today), past.isNotEmpty())
}

/** 1 from half an hour before [time] until an hour after it. Two hours before it that is 0, and four hours after it [late]. */
fun closeness(now: LocalTime, time: LocalTime, late: Double): Double {
    val past = ChronoUnit.MINUTES.between(time, now).toDouble()
    return when {
        past < -120 -> 0.0
        past < -30 -> (past + 120) / 90
        past <= 60 -> 1.0
        past < 240 -> 1 - (1 - late) * (past - 60) / 180
        else -> late
    }
}

/** Half of the times are before it and half after it, with the recent ones counting more. */
private fun middle(times: Map<LocalDate, LocalTime>, today: LocalDate): LocalTime {
    val sorted = times.entries.sortedBy { it.value }
    val half = sorted.sumOf { it.key.weight(today) } / 2
    var sum = 0.0
    return sorted.first { entry ->
        sum += entry.key.weight(today)
        sum >= half
    }.value
}

private fun LocalDate.weight(today: LocalDate) = 0.5.pow(ChronoUnit.DAYS.between(this, today) / HALF_AS_MUCH_DAYS)

/**
 * The time of day each habit was ticked, or last added to, by habit id. Days that were filled in later are left out,
 * because nobody knows the time.
 */
fun Reader.habitTimes(from: LocalDate, to: LocalDate, zone: ZoneId): Map<String, Map<LocalDate, LocalTime>> {
    fun <T : Any> times(kind: Kind<T>, habitId: (T) -> String, day: (T) -> LocalDate) =
        raw("kind = ? AND json IS NOT NULL AND day BETWEEN ? AND ?", arrayOf(kind.name, from.toString(), to.toString()), "day").mapNotNull { saved ->
            val data = kind.fromJson(saved.json!!)
            val at = Instant.ofEpochMilli(saved.savedAt).atZone(zone)
            if (at.toLocalDate() == day(data)) Triple(habitId(data), day(data), at.toLocalTime()) else null
        }
    return (times(HABIT_CHECK, { it.habitId }, { it.day }) + times(HABIT_COUNT, { it.habitId }, { it.day }))
        .groupBy({ it.first }, { it.second to it.third }).mapValues { it.value.toMap() }
}
