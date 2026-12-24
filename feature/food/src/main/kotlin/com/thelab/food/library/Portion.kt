package com.thelab.food.library

import com.thelab.core.data.Nutrients
import java.math.BigDecimal

/** An amount of a food that the owner chose, such as 1.5 of "1 cup" or 140 of "g". */
data class Portion(val food: Food, val amount: BigDecimal, val serving: Serving) {
    /** In grams or milliliters. */
    val size: BigDecimal get() = amount * serving.size

    val nutrients: Nutrients get() = food.nutrients(size)

    /** For `FoodEntry.weightMg`. `null` for a drink measured in milliliters, whose weight isn't known. */
    val weightMg: Long? get() = if (food.measure == Measure.GRAMS) size.movePointRight(3).toLong() else null
}
