package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FoodsTest {
    private val store = LabStore(app)
    private val bar = CustomFood("Peanut bar", null, "12345678905", "1 bar", 60_000, null, Nutrients(250_000, 20_000, 23_000, 9_000, null))
    private val rice = Ingredient("Rice", null, "usda_lab", 200.0, "g", Ingredient.Measure.GRAMS, 1.0, 200.0, Nutrients(700_000, 14_000, 156_000, 1_200, 2_600))
    private val chili = Recipe("Chili", listOf(rice), 900_000, 4.0)

    @Test
    fun aBarcodeIsFoundWithOrWithoutItsLeadingZeros() = runBlocking {
        store.edit { add(CUSTOM_FOOD, bar.copy(name = "Older")) }
        store.edit { add(CUSTOM_FOOD, bar) }
        for (scanned in listOf("012345678905", "0012345678905", "12345678905")) {
            assertEquals(scanned, bar, store.read { customFoodByBarcode(scanned) }?.data)
        }
        for (other in listOf("12345678904", "", "000", "abc")) assertNull(other, store.read { customFoodByBarcode(other) })
    }

    @Test
    fun aRecipeAddsUpItsIngredientsButNeverGuessesAMissingValue() {
        val beans = rice.copy(name = "Beans", nutrients = Nutrients(330_000, 21_000, 60_000, 1_300, null))
        assertEquals(Nutrients(1_030_000, 35_000, 216_000, 2_500, null), chili.copy(ingredients = listOf(rice, beans)).total)
        assertEquals(rice.nutrients, chili.total)
    }

    @Test
    fun anIngredientIsScaledFromTheFoodsOwnNumbers() {
        val cups = rice.copy(amount = 1.5, unit = "1 cup", unitSize = 185.0, per = 100.0, nutrients = Nutrients(365_000, 7_100, 80_000, 700, null))
        assertEquals(Nutrients(1_012_875, 19_703, 222_000, 1_943, null), cups.used)
    }

    @Test
    fun impossibleFoodsAndRecipesAreNeverSaved() = runBlocking {
        val refused: List<Editor.() -> Unit> = listOf(
            { add(CUSTOM_FOOD, bar.copy(name = " ")) },
            { add(CUSTOM_FOOD, bar.copy(servingName = "")) },
            { add(CUSTOM_FOOD, bar.copy(barcode = "012345678905")) },
            { add(CUSTOM_FOOD, bar.copy(servingWeightMg = 0)) },
            { add(CUSTOM_FOOD, bar.copy(servingVolumeUl = 240_000)) },
            { add(CUSTOM_FOOD, bar.copy(nutrients = bar.nutrients.copy(fatMg = -1))) },
            { add(RECIPE, chili.copy(ingredients = emptyList())) },
            { add(RECIPE, chili.copy(cookedWeightMg = 0)) },
            { add(RECIPE, chili.copy(ingredients = listOf(rice.copy(per = 0.0)))) },
            { add(RECIPE, chili.copy(ingredients = listOf(rice.copy(amount = 1_000_000.0)))) },
            { add(RECIPE, chili.copy(servings = 0.0)) },
            { add(RECIPE, chili.copy(servings = Double.NaN)) },
            { add(RECIPE, chili.copy(ingredients = List(200) { rice.copy(nutrients = rice.nutrients.copy(energyCal = 1_000_000)) })) },
        )
        refused.forEachIndexed { i, save -> assertTrue("number $i", runCatching { store.edit(save) }.isFailure) }
        assertEquals(emptyList<RawRecord>(), store.read { everything() })
    }
}
