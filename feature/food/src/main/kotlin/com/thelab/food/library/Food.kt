package com.thelab.food.library

import com.thelab.core.data.Nutrients
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * A food that can be logged, wherever it came from. It is only looked up, never saved: logging copies the
 * numbers into a `FoodEntry`, so a newer food database can't change history.
 */
data class Food(
    /**
     * Finds the food again with [FoodLibrary.find]. Letters, digits and dashes only. A newer database can drop a
     * food, so anything that saves an id must cope with it no longer being found.
     */
    val id: String,
    val name: String,
    val brand: String?,
    val origin: FoodOrigin,
    /** What [per100] and [Serving.size] are measured in. */
    val measure: Measure,
    /** For 100 g or 100 ml. `null` means the source doesn't say, never zero. */
    val per100: Nutrients,
    /** The usual ones, best first. May be empty: grams or milliliters always work. */
    val servings: List<Serving>,
    /** Digits only, without leading zeros. */
    val barcode: String? = null,
) {
    /** The nutrition of [size] grams or milliliters. */
    fun nutrients(size: BigDecimal): Nutrients {
        fun of(per100: Long?) = per100?.let { (BigDecimal(it) * size).divide(HUNDRED, 0, RoundingMode.HALF_UP).toLong() }
        return Nutrients(of(per100.energyCal), of(per100.proteinMg), of(per100.carbsMg), of(per100.fatMg), of(per100.fiberMg))
    }

    private companion object {
        val HUNDRED = BigDecimal(100)
    }
}

/** One serving, such as "1 cup, chopped" at 140 g. [size] is in the food's [Measure]. */
data class Serving(val label: String, val size: BigDecimal)

enum class Measure(val unit: String) { GRAMS("g"), MILLILITERS("ml") }

/** Where the numbers come from, which says how far to trust them. */
enum class FoodOrigin(
    /** Saved as `source` in a `FoodEntry`. Never change one that was released. */
    val code: String,
    /** Shown on every food. */
    val label: String,
    val explanation: String,
) {
    LAB("usda_lab", "Lab tested", "Measured by the USDA, the US food agency."),
    REFERENCE("usda_reference", "USDA reference", "From the USDA's standard food tables, last updated in 2018."),
    ESTIMATE("usda_estimate", "Estimate", "A USDA estimate of a typical recipe. Yours may differ."),
    LABEL("usda_label", "From the label", "What the maker told the USDA. The label in your hand wins if they differ."),
}
