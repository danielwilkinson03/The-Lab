package com.thelab.core.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/*
 * How the weight trend is worked out. docs/SYNC_FORMAT.md explains it in words, and relay/fixtures/make_fixture.py
 * does the same sums a second time as a check. Change all three together. The next save of a weigh-in then
 * brings the whole saved trend up to date.
 */

/** How much a weigh-in still counts a day later. Its weight falls by 10% a day, so it halves in about a week. */
private const val KEPT_PER_DAY = 0.9

/** Skipped days between two weigh-ins get a value in between. In a longer gap that would be guesswork. */
private const val LONGEST_GAP_DAYS = 14

/**
 * The trend for each day that has one. On a day with a weigh-in it is the average of every weigh-in so far, where
 * older ones count less. It only looks back, so logging today never changes what earlier days showed, except
 * to fill in the skipped days just before.
 */
internal fun weightTrend(weighIns: List<WeighIn>): List<WeightTrendDay> = buildList {
    // The first of a day counts: it is the morning one, and the best to compare with other mornings.
    val oneADay = weighIns.groupBy { it.day }.toSortedMap().values.map { sameDay -> sameDay.minBy { it.at.toInstant() } }
    var sum = 0.0
    var count = 0.0
    var before: Pair<LocalDate, Double>? = null
    for (weighIn in oneADay) {
        val gap = before?.let { ChronoUnit.DAYS.between(it.first, weighIn.day).toInt() } ?: 0
        var kept = 1.0
        repeat(gap) { kept *= KEPT_PER_DAY }
        sum = sum * kept + weighIn.weightG
        count = count * kept + 1
        val trend = sum / count
        before?.let { (day, old) ->
            if (gap <= LONGEST_GAP_DAYS) {
                for (n in 1 until gap) add(WeightTrendDay(day.plusDays(n.toLong()), Math.round(old + (trend - old) * n / gap)))
            }
        }
        add(WeightTrendDay(weighIn.day, Math.round(trend)))
        before = weighIn.day to trend
    }
}

/** The newest trend, and how much it changed. [change7DaysG] is `null` when there was no trend 7 days before [day]. */
data class TrendNow(val day: LocalDate, val weightG: Long, val change7DaysG: Long?, val change28DaysG: Long?)

fun Reader.trendNow(today: LocalDate): TrendNow? {
    val now = latest(WEIGHT_TREND_DAY, today)?.data ?: return null
    fun change(days: Long) = get(WEIGHT_TREND_DAY, now.day.minusDays(days))?.let { now.weightG - it.data.weightG }
    return TrendNow(now.day, now.weightG, change(7), change(28))
}
