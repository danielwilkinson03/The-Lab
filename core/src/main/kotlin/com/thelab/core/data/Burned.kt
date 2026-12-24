package com.thelab.core.data

import java.time.LocalDate
import kotlin.math.roundToLong

/*
 * The estimate of calories burned. Food that isn't burned ends up as body weight, so what was eaten and how
 * weight moved together say what was burned. It uses up to four weeks, because one weigh-in says little: water
 * alone moves weight by more than a week of steady gaining does.
 */

/** Small calories in a gram of body weight gained or lost: the usual 7,700 kcal per kg, or 3,500 per lb. */
internal const val CAL_PER_GRAM = 7_700L

/** How much was logged in one of the weeks the estimate looks at. */
data class LoggedWeek(val from: LocalDate, val foodDays: Int, val weighInDays: Int) {
    val to: LocalDate get() = from.plusDays(6)

    /** False flags a week with too little data to say anything. */
    val isEnough get() = foodDays >= FOOD_DAYS_NEEDED && weighInDays >= WEIGH_IN_DAYS_NEEDED

    companion object {
        const val FOOD_DAYS_NEEDED = 5
        const val WEIGH_IN_DAYS_NEEDED = 3
    }
}

/** Calories burned per day, and what that is based on. [weightChangeG] over the whole period explains the difference. */
data class Burned(
    val perDayCal: Long,
    val eatenPerDayCal: Long,
    val weightChangeG: Long,
    val from: LocalDate,
    val to: LocalDate,
    /** Days without a full food log. They are taken to be like the others. */
    val daysLeftOut: Int,
)

/** [estimate] is `null` when there is too little to go on. [weeks] says why, newest first. */
data class BurnedCheck(val weeks: List<LoggedWeek>, val estimate: Burned?)

private const val WEEKS = 4
internal const val BURNED_DAYS = WEEKS * 7L
private const val WEEKS_NEEDED = 3

/** The last day that can be saved. */
private val LAST_DAY = LocalDate.of(2099, 12, 31)

/** What a wrong or half-kept log can lead to is not an estimate. */
private val BELIEVABLE_CAL = 800_000L..10_000_000L

/** Works out the estimate on the morning of [day], from finished days only. */
fun Reader.burned(day: LocalDate): BurnedCheck = BurnedData(this, day, day).check(day)

/** What the estimates for [first] through [last] need, read once. */
internal class BurnedData(reader: Reader, first: LocalDate, last: LocalDate) {
    private val start = first.minusDays(BURNED_DAYS)
    /** A day counts only when all of its calories are known. */
    private val eaten: Map<LocalDate, Long> = reader.foodDays(start, last)
        .filter { (it.status == DayStatus.LOGGED || it.status == DayStatus.FASTED) && Nutrient.ENERGY !in it.unknown }
        .associate { it.day to it.totals.energyCal!! }
    private val weighed: Map<LocalDate, Long> = reader.between(WEIGH_IN, start, last)
        .groupBy { it.data.day }.mapValues { (_, sameDay) -> sameDay.first().data.weightG }
    private val switches: List<LocalDate> = reader.phaseSwitches(start, last)

    fun check(day: LocalDate): BurnedCheck {
        val weeks = (1..WEEKS).map { back ->
            val from = day.minusDays(back * 7L)
            val days = from.daysThrough(from.plusDays(6))
            LoggedWeek(from, days.count { it in eaten }, days.count { it in weighed })
        }
        val enough = weeks.filter { it.isEnough }
        if (enough.size < WEEKS_NEEDED || !weeks.first().isEnough) return BurnedCheck(weeks, null)
        return BurnedCheck(weeks, estimate(enough.last().from, day.minusDays(1)).takeIf { it.perDayCal in BELIEVABLE_CAL })
    }

    /**
     * Fits a line through "energy held as body weight, minus everything eaten so far". With nothing burned that
     * would be flat, so how fast it falls is what was burned. Unlike comparing two averages, this stays right when
     * the amount eaten changes halfway, as it does when a bulk turns into a cut.
     *
     * Such a switch also moves a kilo or so of water within days, which is not burned or stored energy. The fit
     * therefore allows one step in weight at the switch, and [CAUTION] keeps it from explaining a real change away.
     */
    private fun estimate(from: LocalDate, to: LocalDate): Burned {
        val days = from.daysThrough(to)
        val known = days.mapNotNull { eaten[it] }
        val average = known.average()
        val eatenBefore = days.runningFold(0.0) { sum, day -> sum + (eaten[day]?.toDouble() ?: average) }
        val switch = switches.lastOrNull { it > from && it <= to }

        val points = days.withIndex().filter { it.value in weighed }
        val x = points.map { it.index.toDouble() }.centered()
        val y = points.map { CAL_PER_GRAM.toDouble() * weighed.getValue(it.value) - eatenBefore[it.index] }.centered()
        // A weigh-in is from the morning, so the day of the switch itself still shows the old phase.
        val step = points.map { if (switch != null && it.value > switch) 1.0 else 0.0 }.centered()

        val steps = step.dot(step) + CAUTION
        val slope = (x.dot(y) * steps - x.dot(step) * step.dot(y)) / (x.dot(x) * steps - x.dot(step) * x.dot(step))
        val burned = -slope
        return Burned(
            perDayCal = burned.roundToLong(),
            eatenPerDayCal = average.roundToLong(),
            weightChangeG = ((average - burned) * days.size / CAL_PER_GRAM).roundToLong(),
            from = from,
            to = to,
            daysLeftOut = days.size - known.size,
        )
    }

    private companion object {
        /** From a scatter of about 0.6 kg between weigh-ins, and water steps of about 0.8 kg: (0.6 / 0.8)². */
        const val CAUTION = 0.56
    }
}

private fun List<Double>.centered(): List<Double> = average().let { middle -> map { it - middle } }

private fun List<Double>.dot(other: List<Double>) = zip(other).sumOf { (a, b) -> a * b }

/** The days on which a different phase started. */
private fun Reader.phaseSwitches(from: LocalDate, to: LocalDate): List<LocalDate> {
    // Oldest first. Of two that start together, the newest change is last and counts.
    val phases = all(GOAL).associate { it.data.effectiveFrom to it.data.phase }.toList()
    return phases.zipWithNext().filter { (old, new) -> old.second != new.second }.map { (_, new) -> new.first }
        .filter { it > from && it <= to }
}

/** The days on which an edit changed something the estimate depends on. */
internal class BurnedChanges {
    var first: LocalDate? = null
        private set
    var last: LocalDate? = null
        private set

    fun note(kind: String, day: LocalDate) {
        first = minOf(first ?: day, day)
        // Changing a phase can also turn the next one into a switch or stop it being one, however much later.
        val until = if (kind == GOAL.name) LAST_DAY else day
        last = maxOf(last ?: until, until)
    }

    companion object {
        val KINDS = setOf(FOOD_ENTRY, NUTRITION_DAY, WEIGH_IN, GOAL).map { it.name }.toSet()
    }
}

/**
 * Keeps [EXPENDITURE_DAY] right, for charts and for Claude: one estimate for each day up to the last one with
 * something logged, as it was on that morning. A day with too little to go on gets none. Only days that an edit
 * could have changed are worked out again, so logging a food stays quick however long the history is.
 */
internal fun Editor.updateBurned(changes: BurnedChanges) {
    val firstChange = changes.first ?: return
    val end = listOf(FOOD_ENTRY, WEIGH_IN).mapNotNull { kind -> latest(kind, LAST_DAY)?.data }
        .maxOfOrNull { if (it is FoodEntry) it.day else (it as WeighIn).day }
    val savedLast = latest(EXPENDITURE_DAY, LAST_DAY)?.data?.day
    if (savedLast != null) {
        val tooLate = if (end == null) all(EXPENDITURE_DAY) else between(EXPENDITURE_DAY, end.plusDays(1), savedLast)
        tooLate.forEach { clear(EXPENDITURE_DAY, it.data.day) }
    }
    if (end == null) return
    val lastTouched = changes.last!!.let { if (it >= end) end else minOf(end, it.plusDays(BURNED_DAYS)) }
    saveBurned(firstChange.plusDays(1), lastTouched)
    // And the days since the last estimate, once something is logged on them.
    saveBurned(savedLast?.plusDays(1) ?: end.minusDays(BURNED_DAYS), end)
}

private fun Editor.saveBurned(first: LocalDate, last: LocalDate) {
    if (first > last) return
    val data = BurnedData(this, first, last)
    val saved = between(EXPENDITURE_DAY, first, last).associate { it.data.day to it.data.energyCal }
    for (day in first.daysThrough(last)) {
        val estimate = data.check(day).estimate?.perDayCal
        if (estimate == saved[day]) continue
        if (estimate == null) clear(EXPENDITURE_DAY, day) else set(EXPENDITURE_DAY, ExpenditureDay(day, estimate))
    }
}
