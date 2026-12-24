package com.thelab.food.custom

import android.database.sqlite.SQLiteDatabase
import com.thelab.core.data.CUSTOM_FOOD
import com.thelab.core.data.Ingredient
import com.thelab.core.data.LabStore
import com.thelab.core.data.RECIPE
import com.thelab.core.data.Recipe
import com.thelab.core.data.withoutLeadingZeros
import com.thelab.food.library.FoodLibrary
import com.thelab.food.library.FoodOrigin
import com.thelab.food.library.Portion
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.math.BigDecimal

/** The owner's foods beside the real food database. */
@RunWith(RobolectricTestRunner::class)
class OwnFoodsInLibraryTest {
    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val library = FoodLibrary.of(RuntimeEnvironment.getApplication())

    @Test
    fun aCorrectedFoodReplacesThePackagedOneEverywhere() = runBlocking {
        val packaged = library.search("chobani vanilla").first { it.origin == FoodOrigin.LABEL }
        val barcode = packaged.barcode!!
        val fixed = packaged.asCustomFood().let { it.copy(nutrients = it.nutrients.copy(proteinMg = 99_000)) }
        val id = store.edit { add(CUSTOM_FOOD, fixed) }

        assertEquals(FoodOrigin.CUSTOM, library.findBarcode("00$barcode")!!.origin)
        val found = library.search("chobani vanilla")
        assertEquals("mine comes first", "custom-$id", found.first().id)
        assertEquals("and only once", 1, found.count { it.barcode == barcode })

        store.edit { delete(CUSTOM_FOOD, id) }
        assertNull(library.find("custom-$id"))
        assertEquals(packaged, library.findBarcode(barcode))
    }

    @Test
    fun aShortBarcodeIsFoundToo() = runBlocking {
        val food = library.search("banana").first().asCustomFood().copy(barcode = withoutLeadingZeros("00012348"))
        store.edit { add(CUSTOM_FOOD, food) }
        assertEquals(FoodOrigin.CUSTOM, library.findBarcode("00012348")?.origin)
    }

    @Test
    fun foodsCanStillBeSearchedWhenOneOfMineIsUnreadable() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val banana = library.search("banana").first().asCustomFood()
        val id = store.edit { add(CUSTOM_FOOD, banana) }
        SQLiteDatabase.openDatabase(app.getDatabasePath("the-lab.db").path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("UPDATE records SET json = '{}' WHERE id = '$id'")
        }
        assertEquals("Banana, raw", library.search("banana").first().name)
    }

    @Test
    fun aRecipeCanBeSearchedAndFoundAgain() = runBlocking {
        val oats = library.search("oats").first()
        val portion = Portion(oats, BigDecimal(2), oats.servings.first())
        val ingredients: List<Ingredient> = listOf(portion.asIngredient())
        val id = store.edit { add(RECIPE, Recipe("Zebra breakfast", ingredients, null, 2.0)) }
        val found = library.search("zebra break").first()
        assertEquals("recipe-$id", found.id)
        assertEquals(found, library.find("recipe-$id"))
    }
}
