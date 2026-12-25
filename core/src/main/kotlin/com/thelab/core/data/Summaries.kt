package com.thelab.core.data

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/*
 * The sums that more than one screen needs. Use these instead of adding things up in a screen, so that the
 * same question gets the same answer everywhere, Claude included.
 */

enum class DayStatus {
    LOGGED,
    /** Something is logged, but the owner said it isn't everything. */
    PARTIAL,
    /** A real zero. */
    FASTED,
    /** Nobody logged anything. Never show it as zero. */
    MISSING,
}

/** A day of eating. [totals] adds up the known values, and [unknown] counts the entries that had none. */
data class FoodDay(val day: LocalDate, val status: DayStatus, val entries: Int, val totals: Nutrients, val unknown: Map<Nutrient, Int>)

/** One [FoodDay] for every day in the range, missing ones included. */
fun Reader.foodDays(from: LocalDate, to: LocalDate): List<FoodDay> {
    val entriesByDay = between(FOOD_ENTRY, from, to).groupBy({ it.data.day }, { it.data.nutrients })
    val marks = between(NUTRITION_DAY, from, to).associate { it.data.day to it.data.status }
    return from.daysThrough(to).map { day ->
        val eaten = entriesByDay[day].orEmpty()
        val status = when {
            eaten.isEmpty() -> if (marks[day] == NutritionDay.Status.FASTED) DayStatus.FASTED else DayStatus.MISSING
            marks[day] == NutritionDay.Status.PARTIAL -> DayStatus.PARTIAL
            else -> DayStatus.LOGGED
        }
        FoodDay(
            day = day,
            status = status,
            entries = eaten.size,
            totals = if (status == DayStatus.FASTED) Nutrients(0, 0, 0, 0, 0) else nutrients { n -> eaten.mapNotNull(n.of).takeIf { it.isNotEmpty() }?.sum() },
            unknown = Nutrient.entries.associateWith { n -> eaten.count { n.of(it) == null } }.filterValues { it > 0 },
        )
    }
}

/** This day as it would be with [planned] eaten too. Only for looking ahead, never for a page about what was eaten. */
fun FoodDay.withPlanned(planned: List<FoodEntry>): FoodDay {
    if (planned.isEmpty()) return this
    val more = planned.map { it.nutrients }
    return copy(
        status = if (status == DayStatus.PARTIAL) DayStatus.PARTIAL else DayStatus.LOGGED,
        entries = entries + planned.size,
        totals = nutrients { n -> (listOfNotNull(n.of(totals)) + more.mapNotNull(n.of)).takeIf { it.isNotEmpty() }?.sum() },
        unknown = Nutrient.entries.associateWith { n -> (unknown[n] ?: 0) + more.count { n.of(it) == null } }.filterValues { it > 0 },
    )
}

/** [perDay] is ready to show, and leaves out a nutrient that no counted day had a value for. */
data class FoodAverage(val daysCounted: Int, val daysMissing: Int, val daysPartial: Int, val perDay: Map<Nutrient, BigDecimal>)

/** Averages finished days that were logged or fasted: not missing or partial days, and not today. */
fun List<FoodDay>.average(today: LocalDate): FoodAverage {
    val finished = filter { it.day < today }
    val counted = finished.filter { it.status == DayStatus.LOGGED || it.status == DayStatus.FASTED }
    val perDay = Nutrient.entries.mapNotNull { n ->
        val known = counted.mapNotNull { n.of(it.totals) }
        if (known.isEmpty()) null else n to n.shown(known.sum(), known.size)
    }
    return FoodAverage(
        daysCounted = counted.size,
        daysMissing = finished.count { it.status == DayStatus.MISSING },
        daysPartial = finished.count { it.status == DayStatus.PARTIAL },
        perDay = perDay.toMap(),
    )
}

/** The first day of the week that this day is in. */
fun LocalDate.weekStart(startsOn: WeekStart): LocalDate = with(TemporalAdjusters.previousOrSame(startsOn.day))

/** Weight on one day. [trendG] and [burnedCal] are the app's estimates, and `null` when there is none. */
data class WeightDay(val day: LocalDate, val weighIns: List<WeighIn>, val trendG: Long?, val burnedCal: Long?)

/** One [WeightDay] for every day in the range, including days without a weigh-in. */
fun Reader.weightDays(from: LocalDate, to: LocalDate): List<WeightDay> {
    val weighIns = between(WEIGH_IN, from, to).map { it.data }.groupBy { it.day }
    val trend = between(WEIGHT_TREND_DAY, from, to).associate { it.data.day to it.data.weightG }
    val burned = between(EXPENDITURE_DAY, from, to).associate { it.data.day to it.data.energyCal }
    return from.daysThrough(to).map { WeightDay(it, weighIns[it].orEmpty(), trend[it], burned[it]) }
}

/**
 * The nutrition of the whole dish. A nutrient is unknown as soon as one ingredient doesn't have it, because
 * adding up the rest would look exact while being too low.
 */
val Recipe.total: Nutrients
    get() = nutrients { n -> ingredients.map { n.of(it.used) }.reduceOrNull { sum, next -> if (sum == null || next == null) null else sum + next } }

/** The nutrition of the amount that goes into the dish. */
val Ingredient.used: Nutrients
    get() {
        val size = BigDecimal.valueOf(amount) * BigDecimal.valueOf(unitSize)
        return nutrients { n -> n.of(nutrients)?.let { (BigDecimal(it) * size).divide(BigDecimal.valueOf(per), 0, RoundingMode.HALF_UP).toLong() } }
    }

/** The food the owner saved for a barcode, as scanned. The newest one, if there are several. */
fun Reader.customFoodByBarcode(barcode: String): Record<CustomFood>? {
    val digits = withoutLeadingZeros(barcode) ?: return null
    return all(CUSTOM_FOOD).filter { it.data.barcode == digits }.maxByOrNull { it.rev }
}

/** Scanners and food databases disagree on leading zeros, so barcodes are saved and compared without them. */
fun withoutLeadingZeros(barcode: String): String? =
    barcode.takeIf { code -> code.all { it in '0'..'9' } }?.trimStart('0')?.takeIf { it.length in 1..14 }
