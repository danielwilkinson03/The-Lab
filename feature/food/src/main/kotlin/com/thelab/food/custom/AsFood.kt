package com.thelab.food.custom

import com.thelab.core.data.CUSTOM_FOOD
import com.thelab.core.data.CustomFood
import com.thelab.core.data.Ingredient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.RECIPE
import com.thelab.core.data.Reader
import com.thelab.core.data.Recipe
import com.thelab.core.data.Record
import com.thelab.core.data.total
import com.thelab.food.library.Food
import com.thelab.food.library.FoodOrigin
import com.thelab.food.library.Measure
import com.thelab.food.library.Portion
import com.thelab.food.library.Serving
import com.thelab.food.library.isUnit
import com.thelab.food.library.usualPortion
import java.math.BigDecimal
import java.math.RoundingMode

internal const val CUSTOM_PREFIX = "custom-"
internal const val RECIPE_PREFIX = "recipe-"

/** Every custom food and recipe. */
internal fun Reader.ownFoods(): List<Food> = all(CUSTOM_FOOD).map { it.asFood() } + all(RECIPE).map { it.asFood() }

/** A start for the owner's own version of this food, with the numbers for one usual serving rounded like a label's. */
internal fun Food.asCustomFood(): CustomFood {
    val portion = usualPortion()
    fun Long?.to(step: Long) = this?.let { (it + step / 2) / step * step }
    val size = portion.size.movePointRight(3).setScale(0, RoundingMode.HALF_UP).toLong()
    return CustomFood(
        name = name,
        brand = brand,
        barcode = barcode,
        servingName = if (portion.serving.isUnit) portion.describe() else portion.serving.label,
        servingWeightMg = size.takeIf { measure == Measure.GRAMS },
        servingVolumeUl = size.takeIf { measure == Measure.MILLILITERS },
        nutrients = with(portion.nutrients) { Nutrients(energyCal.to(1000), proteinMg.to(100), carbsMg.to(100), fatMg.to(100), fiberMg.to(100)) },
    )
}

/** By grams or milliliters when the label gave them, otherwise only by the serving. */
@JvmName("customFoodAsFood")
internal fun Record<CustomFood>.asFood(): Food {
    val (measure, size) = when {
        data.servingWeightMg != null -> Measure.GRAMS to thousandths(data.servingWeightMg!!)
        data.servingVolumeUl != null -> Measure.MILLILITERS to thousandths(data.servingVolumeUl!!)
        else -> Measure.SERVINGS to BigDecimal.ONE
    }
    return Food(
        id = CUSTOM_PREFIX + id,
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
        id = RECIPE_PREFIX + id,
        name = data.name,
        brand = null,
        origin = FoodOrigin.RECIPE,
        measure = if (cooked == null) Measure.SERVINGS else Measure.GRAMS,
        per = whole,
        nutrients = data.total,
        servings = if (servings.compareTo(BigDecimal.ONE) == 0) listOf(Serving("whole recipe", whole)) else listOf(serving, Serving("whole recipe", whole)),
    )
}

/** The amount that is in the recipe now. */
internal fun Ingredient.asPortion() = Portion(asFood(), BigDecimal.valueOf(amount), serving)

internal fun Portion.asIngredient() = Ingredient(
    name = food.name,
    brand = food.brand,
    source = food.origin.code,
    amount = amount.toDouble(),
    unit = serving.label,
    measure = when (food.measure) {
        Measure.GRAMS -> Ingredient.Measure.GRAMS
        Measure.MILLILITERS -> Ingredient.Measure.MILLILITERS
        Measure.SERVINGS -> Ingredient.Measure.SERVINGS
    },
    unitSize = serving.size.toDouble(),
    per = food.per.toDouble(),
    nutrients = food.nutrients,
)

/** Made from the ingredient's own copy, so its amount can change even when the food it came from is gone. */
internal fun Ingredient.asFood() = Food(
    id = "ingredient",
    name = name,
    brand = brand,
    origin = FoodOrigin.entries.find { it.code == source } ?: FoodOrigin.CUSTOM,
    measure = when (measure) {
        Ingredient.Measure.GRAMS -> Measure.GRAMS
        Ingredient.Measure.MILLILITERS -> Measure.MILLILITERS
        Ingredient.Measure.SERVINGS -> Measure.SERVINGS
    },
    per = BigDecimal.valueOf(per),
    nutrients = nutrients,
    servings = listOf(serving).filterNot { it.isUnit },
)

// Serving compares sizes exactly, so 1.0 g has to become 1 g again.
private val Ingredient.serving get() = Serving(unit, BigDecimal.valueOf(unitSize).stripTrailingZeros())

private fun thousandths(amount: Long) = BigDecimal.valueOf(amount, 3)
