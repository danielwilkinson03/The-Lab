package com.thelab.food.custom

import com.thelab.core.data.CustomFood
import com.thelab.core.data.Ingredient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.Recipe
import com.thelab.core.data.Record
import com.thelab.core.data.used
import com.thelab.food.library.FoodOrigin
import com.thelab.food.library.Measure
import com.thelab.food.library.Portion
import com.thelab.food.library.Serving
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class AsFoodTest {
    private val gram = Serving("g", BigDecimal.ONE)
    private val bar = CustomFood("Peanut bar", "Example Snacks", "12345678905", "1 bar", 60_000, null, Nutrients(250_000, 20_000, 23_000, 9_000, null))
    private val rice = Ingredient("Rice", null, "usda_lab", 200.0, "g", Ingredient.Measure.GRAMS, 1.0, 200.0, Nutrients(700_000, 14_000, 156_000, 1_200, 2_600))
    private val chicken = Ingredient("Chicken", null, "usda_lab", 500.0, "g", Ingredient.Measure.GRAMS, 1.0, 500.0, Nutrients(600_000, 112_500, 0, 13_000, 0))
    private val bowl = Recipe("Chicken and rice", listOf(rice, chicken), 900_000, 4.0)

    @Test
    fun aRecipeIsLoggedByItsCookedWeight() {
        val portion = Portion(Record("made-up", 1, bowl).asFood(), BigDecimal(225), gram)
        assertEquals("a quarter of the 900 g dish", Nutrients(325_000, 31_625, 39_000, 3_550, 650), portion.nutrients)
        assertEquals(225_000L, portion.weightMg)
    }

    @Test
    fun aServingIsTheSameWithAndWithoutACookedWeight() {
        for (recipe in listOf(bowl, bowl.copy(cookedWeightMg = null))) {
            val food = Record("made-up", 1, recipe).asFood()
            assertEquals(Nutrients(325_000, 31_625, 39_000, 3_550, 650), Portion(food, BigDecimal.ONE, food.servings.first()).nutrients)
        }
    }

    @Test
    fun aFoodWithoutAWeightIsOnlyMeasuredInServings() {
        val food = Record("made-up", 1, bar.copy(servingWeightMg = null)).asFood()
        assertEquals(Measure.SERVINGS, food.measure)
        val two = Portion(food, BigDecimal(2), food.servings.single())
        assertEquals(500_000L, two.nutrients.energyCal)
        assertNull("still unknown, not zero", two.nutrients.fiberMg)
        assertNull(two.weightMg)
    }

    @Test
    fun aDrinkIsMeasuredInMilliliters() {
        val food = Record("made-up", 1, bar.copy(servingWeightMg = null, servingVolumeUl = 240_000)).asFood()
        val portion = Portion(food, BigDecimal(480), Serving("ml", BigDecimal.ONE))
        assertEquals(500_000L, portion.nutrients.energyCal)
        assertNull(portion.weightMg)
    }

    @Test
    fun anIngredientsAmountCanChangeWithoutItsFoodOrRoundingTwice() {
        for (servingBarMg in listOf(60_000L, null)) {
            val food = Record("made-up", 1, bar.copy(servingWeightMg = servingBarMg)).asFood()
            val tiny = Portion(food, BigDecimal("0.01"), food.servings.first()).asIngredient()
            val again = Portion(tiny.asFood(), BigDecimal(3), tiny.asFood().servings.single())
            assertEquals(Nutrients(750_000, 60_000, 69_000, 27_000, null), again.nutrients)
            assertEquals(again.nutrients, again.asIngredient().used)
        }
    }

    @Test
    fun anIngredientFromClaudeStaysMarkedAsClaudes() {
        val garlic = Ingredient("Garlic", null, "claude", 3.0, "1 clove", Ingredient.Measure.GRAMS, 10.0 / 3, 10.0, Nutrients(14_900, 640, 3_300, 50, 210))
        val portion = garlic.asPortion()
        assertEquals(FoodOrigin.CLAUDE, portion.food.origin)
        assertEquals("3 × 1 clove (10 g)", portion.describe())
        assertEquals("changing nothing keeps every number", garlic, portion.asIngredient())
    }

    @Test
    fun aCorrectedLabelStartsFromOneServingInLabelNumbers() {
        val scanned = Record("made-up", 1, bar).asFood().copy(
            per = BigDecimal(100),
            nutrients = Nutrients(416_670, 33_333, 38_333, 15_000, null),
            servings = listOf(Serving("1 bar", BigDecimal(60))),
        )
        assertEquals(bar, scanned.asCustomFood())
        val loose = scanned.copy(servings = emptyList()).asCustomFood()
        assertEquals("100 g" to 100_000L, loose.servingName to loose.servingWeightMg)
    }
}
