package com.thelab.core.data

import java.time.LocalDate
import kotlin.math.sign

/*
 * Saving calories for a big day, such as a dinner out: a little less on some days of a week, and as much more on one
 * of them. Only the difference of each day is saved, so whatever changes the targets themselves, such as the weekly
 * update or a workout on a rest day, still counts, and the total of the week stays what it would have been.
 */

/** One week as it can be planned. [days] has all seven. */
data class ShiftedWeek(val days: List<Day>, val today: LocalDate) {
    /** @property usualCal the target without any [shiftCal]. `null` without a target. */
    data class Day(val day: LocalDate, val type: DayType?, val usualCal: Long?, val shiftCal: Long) {
        val energyCal: Long? get() = usualCal?.shifted(shiftCal)
    }

    /** Days that can still change. What applied on a past day stays. */
    val open: List<Day> get() = days.filter { it.day >= today }

    /** What past days ate less than usual, by their targets. Negative when a big day has been and is still to be made up for. */
    val savedCal: Long get() = -days.filter { it.day < today }.sumOf { it.shiftCal }

    /** The day with the most extra, if any. */
    val bigDay: Day? get() = days.filter { it.shiftCal > 0 }.maxByOrNull { it.shiftCal }

    /** True while a day that isn't over yet differs from usual. */
    val isPlanned: Boolean get() = open.any { it.shiftCal != 0L }

    /** What the targets of the week add up to, or `null` when a day has none. */
    fun totalCal(of: (Day) -> Long?): Long? = days.map(of).let { all -> if (null in all) null else all.sumOf { it!! } }
}

/** What came of asking for a big day. */
sealed interface BigDayPlan {
    /** @property week the week with the new shifts, which add up to nothing. */
    data class Fits(val week: ShiftedWeek) : BigDayPlan

    /** Nothing was picked to take the calories from. */
    data object NoDays : BigDayPlan

    /** [day] would end up below [LEAST_CAL]. */
    data class TooLittleLeft(val day: LocalDate, val energyCal: Long) : BigDayPlan

    /** More than [extraCal] is already saved. */
    data class AlreadySaved(val savedCal: Long) : BigDayPlan
}

/** The week that [day] is in, by the owner's first day of the week. */
fun Reader.shiftedWeek(day: LocalDate, today: LocalDate): ShiftedWeek {
    val from = day.weekStart(preferences().weekStartsOn)
    val lookup = dayTargets(from, from.plusDays(6))
    return ShiftedWeek(
        from.daysThrough(from.plusDays(6)).map { date ->
            val usual = lookup.usualOn(date)
            ShiftedWeek.Day(date, usual?.type, usual?.nutrients?.energyCal, lookup.shiftOn(date))
        },
        today,
    )
}

/**
 * [extraCal] more on [bigDay], taken in equal parts from the days in [from], in steps of 10 kcal where that comes out
 * even. What past days saved already counts, and this replaces whatever else the rest of the week had planned.
 */
fun ShiftedWeek.withBigDay(bigDay: LocalDate, extraCal: Long, from: Set<LocalDate>): BigDayPlan {
    require(extraCal > 0) { "a big day has more than usual" }
    val payers = open.map { it.day }.filter { it in from && it != bigDay }
    val needed = extraCal - savedCal
    if (needed < 0) return BigDayPlan.AlreadySaved(savedCal)
    if (needed > 0 && payers.isEmpty()) return BigDayPlan.NoDays
    val shares = if (needed == 0L) emptyMap() else payers.zip(needed.inParts(payers.size)).toMap()
    val new = copy(
        days = days.map { day ->
            when {
                day.day < today -> day
                day.day == bigDay -> day.copy(shiftCal = extraCal)
                else -> day.copy(shiftCal = -(shares[day.day] ?: 0))
            }
        },
    )
    val short = new.open.firstOrNull { it.shiftCal < 0 && (it.usualCal ?: 0) + it.shiftCal < LEAST_CAL }
    return if (short != null) BigDayPlan.TooLittleLeft(short.day, (short.usualCal ?: 0) + short.shiftCal) else BigDayPlan.Fits(new)
}

private fun Long.inParts(count: Int): List<Long> {
    val step = if (this % 10_000 == 0L) 10_000L else 1L
    val steps = this / step
    return List(count) { n -> (steps / count + if (n < steps % count) 1 else 0) * step }
}

/** Saves a plan that [withBigDay] made. Past days are never touched. */
fun Editor.saveShifts(week: ShiftedWeek) = week.open.forEach { day ->
    if (day.shiftCal != 0L) set(TARGET_SHIFT, TargetShift(day.day, day.shiftCal)) else if (get(TARGET_SHIFT, day.day) != null) clear(TARGET_SHIFT, day.day)
}

/** The usual targets for the rest of the week. */
fun Editor.dropBigDay(week: ShiftedWeek) = saveShifts(week.copy(days = week.days.map { if (it.day < week.today) it else it.copy(shiftCal = 0) }))

/**
 * A target of [this] with a shift. If the target itself went down since the shift was planned, it stops at [LEAST_CAL],
 * or at the target when that is lower still.
 */
internal fun Long.shifted(shiftCal: Long): Long = if (shiftCal.sign >= 0) this + shiftCal else maxOf(minOf(this, LEAST_CAL), this + shiftCal)
