package com.thelab.food.custom

import com.thelab.core.data.Ingredient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.Recipe
import com.thelab.core.data.total
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** All foods are made up. */
class RecipeOnceTest {
    private fun food(name: String, grams: Double, calories: Long) =
        Ingredient(name, null, "usda_lab", grams, "g", Ingredient.Measure.GRAMS, 1.0, 100.0, Nutrients(calories, 0, 0, 0, 0))

    private val turkey = food("Turkey, ground, raw", 500.0, 150_000)
    private val beans = food("Beans, kidney", 400.0, 100_000)
    private val cheese = food("Cheese, cheddar", 100.0, 400_000)
    private val beef = food("Beef, ground, raw", 500.0, 250_000)
    private val chili = Recipe("Chili", listOf(turkey, beans, cheese), 1_500_000, 4.0)
    private val usual = RecipeOnce(chili)

    private fun changesWith(vararg ingredients: Ingredient?, recipe: Recipe = chili) = RecipeOnce(recipe, ingredients.toList()).changes()

    @Test
    fun withoutChangesItIsTheSavedRecipe() {
        assertFalse(usual.isChanged)
        assertEquals(chili, usual.recipe())
    }

    @Test
    fun aSwapAndSomethingLeftOutChangeTheNumbersAndTheName() {
        val once = usual.copy(ingredients = listOf(beef, beans, null))
        assertTrue(once.isChanged)
        val recipe = once.recipe()!!
        assertEquals("Chili (Beef instead of Turkey, no Cheese)", recipe.name)
        assertEquals(1_250_000L + 400_000L, recipe.total.energyCal)
        assertEquals("the saved recipe is still what it was", chili, once.saved)
    }

    @Test
    fun onlyARealDifferenceInAmountCounts() {
        assertEquals(listOf("more Beans", "less Cheese"), changesWith(turkey, beans.copy(amount = 500.0), cheese.copy(amount = 50.0)))
        val sameInKilos = beans.copy(amount = 0.4, unit = "bag", unitSize = 1000.0)
        assertEquals(emptyList<String>(), changesWith(turkey, sameInKilos, cheese))
    }

    @Test
    fun namesThatStartTheSameAreWrittenOut() {
        val broth = food("Turkey, broth", 200.0, 5_000)
        assertEquals(listOf("no Turkey, broth"), changesWith(turkey, null, recipe = chili.copy(ingredients = listOf(turkey, broth))))
        assertEquals(listOf("Cheese, feta instead of Cheese, cheddar"), changesWith(turkey, beans, food("Cheese, feta", 100.0, 260_000)))
        assertEquals("other numbers, same name", listOf("another Cheese"), changesWith(turkey, beans, cheese.copy(source = "custom", nutrients = beef.nutrients)))
    }

    @Test
    fun manyChangesAreCounted() {
        val four = Recipe("Bowl", listOf(turkey, beans, cheese, beef), null, 1.0)
        val once = RecipeOnce(four, four.ingredients.map { it.copy(amount = 10.0) })
        assertEquals("Bowl (less Turkey, less Beans and 2 more changes)", once.recipe()!!.name)
    }

    @Test
    fun nothingLeftIsNotARecipe() {
        assertNull(usual.copy(ingredients = listOf(null, null, null)).asFood())
    }

    @Test
    fun anotherCookedWeightChangesAGramButNotAServing() {
        val heavier = usual.copy(cookedWeightMg = 2_000_000)
        assertTrue(heavier.isChanged)
        assertEquals("Chili", heavier.recipe()!!.name)
        fun serving(once: RecipeOnce) = once.asFood()!!.let { it.nutrients(it.servings.first().size) }
        assertEquals(serving(usual), serving(heavier))
        assertEquals("1,550 kcal in 2,000 g", 77_500L, heavier.asFood()!!.nutrients(100.toBigDecimal()).energyCal)
    }
}
