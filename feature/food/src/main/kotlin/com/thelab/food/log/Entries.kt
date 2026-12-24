package com.thelab.food.log

import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.food.library.Food
import com.thelab.food.library.FoodOrigin
import com.thelab.food.library.Measure
import com.thelab.food.library.Portion
import com.thelab.food.library.Serving
import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale

/* Turns a chosen portion into a saved entry, and a saved entry back into something to choose a portion of. */

/** The `source` of an entry that has only typed-in numbers. */
const val QUICK_ADD = "quick_add"
const val QUICK_ADD_NAME = "Quick add"

fun Portion.toEntry(time: LogTime) = FoodEntry(
    time.day, time.at, food.name, food.brand, food.origin.code, amount.toDouble(), serving.label, weightMg, nutrients, food.id,
)

/** The same amount and serving as [entry], or `null` when this food no longer has that serving. */
fun Food.portionLike(entry: FoodEntry): Portion? {
    val amount = entry.amount?.takeIf { it > 0 } ?: return null
    val serving = servings.find { it.label == entry.unit }
        ?: Serving(measure.unit, BigDecimal.ONE).takeIf { it.label == entry.unit && measure != Measure.SERVINGS }
        ?: return null
    return Portion(this, amount.exact(), serving)
}

/** Whether there is an amount to change. A quick add has only numbers. */
val FoodEntry.hasAmount get() = amount != null && amount!! > 0 && unit != null

/**
 * The food as it was when [this] was logged, so that changing how much was eaten keeps the entry's own numbers.
 * Only for an entry that [hasAmount].
 */
fun FoodEntry.asFood(): Food {
    val amount = amount!!.exact()
    val unit = unit!!
    val grams = weightMg?.takeIf { it > 0 }?.let { BigDecimal(it).movePointLeft(3) }
    val (measure, per, servings) = when {
        grams != null && unit == Measure.GRAMS.unit -> Triple(Measure.GRAMS, grams, emptyList())
        grams != null -> Triple(Measure.GRAMS, grams, listOf(Serving(unit, grams.divide(amount, MathContext.DECIMAL64))))
        unit == Measure.MILLILITERS.unit -> Triple(Measure.MILLILITERS, amount, emptyList())
        else -> Triple(Measure.SERVINGS, amount, listOf(Serving(unit, BigDecimal.ONE)))
    }
    val origin = FoodOrigin.entries.find { it.code == source } ?: FoodOrigin.PAST_ENTRY
    return Food(foodId ?: "past", name, brand, origin, measure, per, nutrients, servings)
}

/** This entry with another amount. An unchanged amount keeps every number exactly as it was. */
fun FoodEntry.with(portion: Portion): FoodEntry {
    if (portion.serving.label == unit && portion.amount.compareTo(amount?.exact()) == 0) return this
    val n = portion.nutrients
    return copy(
        amount = portion.amount.toDouble(), unit = portion.serving.label, weightMg = portion.weightMg,
        energyCal = n.energyCal, proteinMg = n.proteinMg, carbsMg = n.carbsMg, fatMg = n.fatMg, fiberMg = n.fiberMg,
    )
}

/** How much, such as "60 g", "1 cup, chopped" or "1.5 × 1 cup, chopped". `null` when only numbers were logged. */
val FoodEntry.amountText: String?
    get() {
        val unit = unit ?: return null
        val amount = amount?.exact()?.stripTrailingZeros() ?: return null
        return when {
            unit.firstOrNull()?.isDigit() == true -> if (amount.compareTo(BigDecimal.ONE) == 0) unit else "${amount.toPlainString()} × $unit"
            else -> "${amount.toPlainString()} $unit"
        }
    }

/** Adds up what is known. A nutrient that no entry has a value for stays `null`. */
fun List<Nutrients>.total(): Nutrients {
    fun of(n: Nutrient) = mapNotNull(n.of).takeIf { it.isNotEmpty() }?.sum()
    return Nutrients(of(Nutrient.ENERGY), of(Nutrient.PROTEIN), of(Nutrient.CARBS), of(Nutrient.FAT), of(Nutrient.FIBER))
}

/** Such as "640 kcal", or "? kcal" when unknown. */
fun Nutrients.kcalText(): String = "${energyCal?.let { grouped(Nutrient.ENERGY.shown(it)) } ?: "?"} kcal"

/** Such as "P 42.0  C 71.5  F 12.3", in grams. A letter never ends up on another line than its number. */
fun Nutrients.macroText(): String =
    listOf("P" to Nutrient.PROTEIN, "C" to Nutrient.CARBS, "F" to Nutrient.FAT)
        .joinToString("  ") { (letter, n) -> "$letter\u00A0${n.of(this)?.let { grouped(n.shown(it)) } ?: "?"}" }

fun grouped(value: BigDecimal): String = "%,.${value.scale().coerceAtLeast(0)}f".format(Locale.US, value)

/** The number as it was typed: 0.1 stays 0.1. */
private fun Double.exact() = BigDecimal(toString())
