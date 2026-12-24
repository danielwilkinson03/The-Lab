package com.thelab.food.custom

import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import java.math.BigDecimal
import java.util.Locale

/** Such as "320 kcal · 25.0 g protein · 30.0 g carbs · 8.0 g fat". An unknown value shows as a question mark. */
internal fun Nutrients.summary() = listOf(
    calories(),
    shown(Nutrient.PROTEIN) + " g protein",
    shown(Nutrient.CARBS) + " g carbs",
    shown(Nutrient.FAT) + " g fat",
).joinToString(" · ")

internal fun Nutrients.calories() = shown(Nutrient.ENERGY) + " kcal"

internal val Nutrient.label
    get() = when (this) {
        Nutrient.ENERGY -> "Calories"
        Nutrient.PROTEIN -> "Protein"
        Nutrient.CARBS -> "Carbs"
        Nutrient.FAT -> "Fat"
        Nutrient.FIBER -> "Fiber"
    }

private fun Nutrients.shown(nutrient: Nutrient) =
    nutrient.of(this)?.let { "%,.${if (nutrient == Nutrient.ENERGY) 0 else 1}f".format(Locale.US, nutrient.shown(it)) } ?: "?"

internal fun BigDecimal.plain(): String = if (signum() == 0) "0" else stripTrailingZeros().toPlainString()

/** Such as "60 g" or "1.5 × ½ cup", because "1.5 ½ cup" would read as another amount. */
internal fun amountText(amount: Double, unit: String): String {
    val number = BigDecimal.valueOf(amount).plain()
    return if (unit.first().isLetter()) "$number $unit" else "$number × $unit"
}
