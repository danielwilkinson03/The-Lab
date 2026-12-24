package com.thelab.food.library

import com.thelab.core.data.Nutrients
import java.math.BigDecimal

/** An amount of a food that the owner chose, such as 1.5 of "1 cup" or 140 of "g". */
data class Portion(val food: Food, val amount: BigDecimal, val serving: Serving) {
    /** In the food's [Measure]. */
    val size: BigDecimal get() = amount * serving.size

    val nutrients: Nutrients get() = food.nutrients(size)

    /** For `FoodEntry.weightMg`. `null` when the weight isn't known, such as a drink measured in milliliters. */
    val weightMg: Long? get() = if (food.measure == Measure.GRAMS) size.movePointRight(3).toLong() else null
}
