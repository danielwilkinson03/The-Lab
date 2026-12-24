package com.thelab.food.custom

import com.thelab.core.data.CustomFood
import com.thelab.core.data.Ingredient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.Recipe
import com.thelab.core.data.Record
import com.thelab.core.data.used
import com.thelab.food.library.Measure
import com.thelab.food.library.Portion
import com.thelab.food.library.Serving
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
    fun amountsNeverReadAsAnotherNumber() {
        assertEquals("60 g", amountText(60.0, "g"))
        assertEquals("1.5 × 1 cup", amountText(1.5, "1 cup"))
        assertEquals("2 × ½ cup", amountText(2.0, "½ cup"))
    }

    @Test
    fun caloriesThatDoNotFitTheMacrosArePointedOut() {
        fun check(calories: Int, protein: Int, carbs: Int, fat: Int) =
            mismatch(BigDecimal(calories), BigDecimal(protein), BigDecimal(carbs), BigDecimal(fat))
        assertNull(check(250, 20, 23, 9))
        assertNull("rounding on a small label", check(5, 0, 2, 0))
        assertNotNull("a missing digit", check(25, 20, 23, 9))
        assertNull(mismatch(BigDecimal(250), null, BigDecimal(23), BigDecimal(9)))
    }
}
