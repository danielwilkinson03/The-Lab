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
    /** What [per] and [Serving.size] are measured in. */
    val measure: Measure,
    /** The amount that [nutrients] is for: 100 for a USDA food, or the label's own serving, so nothing is rounded. */
    val per: BigDecimal,
    /** For [per] of the food. `null` means the source doesn't say, never zero. */
    val nutrients: Nutrients,
    /** The usual ones, best first. May be empty for grams and milliliters, which can always be typed. */
    val servings: List<Serving>,
    /** Digits only, without leading zeros. */
    val barcode: String? = null,
) {
    /** The nutrition of [size], in the food's [measure]. */
    fun nutrients(size: BigDecimal): Nutrients {
        fun of(amount: Long?) = amount?.let { (BigDecimal(it) * size).divide(per, 0, RoundingMode.HALF_UP).toLong() }
        return with(nutrients) { Nutrients(of(energyCal), of(proteinMg), of(carbsMg), of(fatMg), of(fiberMg)) }
    }
}

/** One serving, such as "1 cup, chopped" at 140 g. [size] is in the food's [Measure]. */
data class Serving(val label: String, val size: BigDecimal)

enum class Measure(val unit: String) {
    GRAMS("g"),
    MILLILITERS("ml"),
    /** For a food whose weight nobody knows, such as a typed-in "1 bar". */
    SERVINGS("serving"),
}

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
    CUSTOM("custom", "Your food", "You typed these numbers in, or checked them against the label."),
    RECIPE("recipe", "Your recipe", "Added up from the ingredients you chose."),
    MENU("restaurant_menu", "Restaurant menu", "From the restaurant's own published numbers, for one standard serving. What you were served may be a little more or less."),
    CLAUDE("claude", "From Claude", "Claude's numbers, which you approved. They can be estimates."),
    CLAUDE_ESTIMATE("claude_estimate", "Estimate by Claude", "Claude estimated this, such as from a photo. The real numbers can be well off."),
    /** Only for showing. A food rebuilt from an old entry keeps that entry's own `source` when it is logged again. */
    PAST_ENTRY("past_entry", "From your log", "The numbers you logged last time."),
}
