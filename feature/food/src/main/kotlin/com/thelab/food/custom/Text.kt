package com.thelab.food.custom

import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.food.text

/** Such as "320 kcal · 25.0 g protein · 30.0 g carbs · 8.0 g fat". */
internal fun Nutrients.summary() = listOf(
    calories(),
    Nutrient.PROTEIN.text(this) + " g protein",
    Nutrient.CARBS.text(this) + " g carbs",
    Nutrient.FAT.text(this) + " g fat",
).joinToString(" · ")

internal fun Nutrients.calories() = Nutrient.ENERGY.text(this) + " kcal"

internal val Nutrient.label
    get() = when (this) {
        Nutrient.ENERGY -> "Calories"
        Nutrient.PROTEIN -> "Protein"
        Nutrient.CARBS -> "Carbs"
        Nutrient.FAT -> "Fat"
        Nutrient.FIBER -> "Fiber"
    }
