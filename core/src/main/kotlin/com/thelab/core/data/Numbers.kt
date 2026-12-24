package com.thelab.core.data

import kotlin.math.abs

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
    fun shown(total: Long, count: Int = 1): Double =
        if (this == ENERGY) divideRounded(total, 1000L * count).toDouble() else tenths(total, 1000L * count)
}

/** Builds [Nutrients] by asking for each one. */
internal inline fun nutrients(value: (Nutrient) -> Long?) = Nutrients(
    value(Nutrient.ENERGY), value(Nutrient.PROTEIN), value(Nutrient.CARBS), value(Nutrient.FAT), value(Nutrient.FIBER),
)

/** A weight, or a change in weight, with one decimal. 1 lb is exactly 453.59237 g. */
fun WeightUnit.shown(grams: Long): Double = when (this) {
    WeightUnit.KG -> tenths(grams, 1000)
    WeightUnit.LB -> tenths(grams * 100_000, 45_359_237)
}

private fun tenths(numerator: Long, divisor: Long) = divideRounded(numerator * 10, divisor) / 10.0

/** Exact halves round away from zero. */
internal fun divideRounded(numerator: Long, divisor: Long): Long {
    val rounded = (2 * abs(numerator) + divisor) / (2 * divisor)
    return if (numerator < 0) -rounded else rounded
}
