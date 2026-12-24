package com.thelab.food.custom

import com.thelab.core.data.CustomFood
import com.thelab.core.data.Ingredient
import com.thelab.core.data.Recipe
import com.thelab.core.data.Record
import com.thelab.core.data.total
import com.thelab.food.library.Food
import com.thelab.food.library.FoodOrigin
import com.thelab.food.library.Measure
import com.thelab.food.library.Portion
import com.thelab.food.library.Serving
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** By grams or milliliters when the label gave them, otherwise only by the serving. */
@JvmName("customFoodAsFood")
internal fun Record<CustomFood>.asFood(): Food {
    val (measure, size) = when {
        data.servingWeightMg != null -> Measure.GRAMS to thousandths(data.servingWeightMg!!)
        data.servingVolumeUl != null -> Measure.MILLILITERS to thousandths(data.servingVolumeUl!!)
        else -> Measure.SERVINGS to BigDecimal.ONE
    }
    return Food(
        id = "custom-$id",
        name = data.name,
        brand = data.brand,
        origin = FoodOrigin.CUSTOM,
        measure = measure,
        per = size,
        nutrients = data.nutrients,
        servings = listOf(Serving(data.servingName, size)),
        barcode = data.barcode,
    )
}

/** By cooked weight when the dish was weighed, otherwise only by the serving. */
@JvmName("recipeAsFood")
internal fun Record<Recipe>.asFood(): Food {
    val servings = BigDecimal.valueOf(data.servings)
    val cooked = data.cookedWeightMg?.let(::thousandths)
    val whole = cooked ?: servings
    val serving = Serving("1 serving", if (cooked == null) BigDecimal.ONE else cooked.divide(servings, 3, RoundingMode.HALF_UP))
    return Food(
        id = "recipe-$id",
        name = data.name,
        brand = null,
        origin = FoodOrigin.RECIPE,
        measure = if (cooked == null) Measure.SERVINGS else Measure.GRAMS,
        per = whole,
        nutrients = data.total,
        servings = if (servings.compareTo(BigDecimal.ONE) == 0) listOf(Serving("whole recipe", whole)) else listOf(serving, Serving("whole recipe", whole)),
    )
}

internal fun Portion.asIngredient() = Ingredient(
    name = food.name,
    brand = food.brand,
    source = food.origin.code,
    amount = amount.toDouble(),
    unit = serving.label,
    weightMg = weightMg,
    nutrients = nutrients,
)

/** Made from the ingredient's own copy, so its amount can change even when the food it came from is gone. */
internal fun Ingredient.asFood(): Food {
    val used = BigDecimal.valueOf(amount)
    val weight = weightMg?.takeIf { it > 0 }?.let(::thousandths)
    return Food(
        id = "ingredient",
        name = name,
        brand = brand,
        origin = FoodOrigin.entries.find { it.code == source } ?: FoodOrigin.CUSTOM,
        measure = if (weight == null) Measure.SERVINGS else Measure.GRAMS,
        per = weight ?: used,
        nutrients = nutrients,
        servings = listOf(Serving(unit, if (weight == null) BigDecimal.ONE else weight.divide(used, MathContext.DECIMAL64))),
    )
}

private fun thousandths(amount: Long) = BigDecimal.valueOf(amount, 3)
