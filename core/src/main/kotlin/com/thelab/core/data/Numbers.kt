package com.thelab.core.data

import java.math.BigDecimal
import java.math.RoundingMode

/*
 * Turning saved whole numbers into the numbers people read. The rules are in docs/SYNC_FORMAT.md under
 * "Numbers": add up first, then round once. The relay does the same, so Claude's answers match the screens.
 */

enum class Nutrient(val of: (Nutrients) -> Long?) {
    ENERGY(Nutrients::energyCal),
    PROTEIN(Nutrients::proteinMg),
    CARBS(Nutrients::carbsMg),
    FAT(Nutrients::fatMg),
    FIBER(Nutrients::fiberMg);

    /** Whole kcal, or grams with one decimal. [count] is for averages, so that they are rounded only once. */
    fun shown(total: Long, count: Int = 1): BigDecimal =
        divide(total, BigDecimal(1000L * count), decimals = if (this == ENERGY) 0 else 1)
}

/** Builds [Nutrients] by asking for each one. */
internal inline fun nutrients(value: (Nutrient) -> Long?) = Nutrients(
    value(Nutrient.ENERGY), value(Nutrient.PROTEIN), value(Nutrient.CARBS), value(Nutrient.FAT), value(Nutrient.FIBER),
)

/** A weight, or a change in weight, with one decimal. */
fun WeightUnit.shown(grams: Long): BigDecimal = divide(grams, gramsEach, decimals = 1)

/** A weight to lift, with as many decimals as it needs, up to two: 61.25 kg, 135 lb. */
fun WeightUnit.shownLoad(grams: Long): BigDecimal =
    divide(grams, gramsEach, decimals = 2).stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }

/** A pace per week, with two decimals: 0.25 and 0.3 kg a week are 55 kcal a day apart. */
fun WeightUnit.shownPace(gramsPerWeek: Long): BigDecimal = divide(gramsPerWeek, gramsEach, decimals = 2)

/** A typed weight as the whole grams to save. Showing it again gives the same number. */
fun WeightUnit.toGrams(typed: BigDecimal): Long = (typed * gramsEach).setScale(0, RoundingMode.HALF_UP).toLong()

private val WeightUnit.gramsEach
    get() = when (this) {
        WeightUnit.KG -> BigDecimal(1000)
        WeightUnit.LB -> BigDecimal("453.59237")
    }

/** HALF_UP sends exact halves away from zero, for negative numbers too. */
private fun divide(value: Long, by: BigDecimal, decimals: Int) = BigDecimal(value).divide(by, decimals, RoundingMode.HALF_UP)
