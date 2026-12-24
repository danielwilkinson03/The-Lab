package com.thelab.food.custom

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.thelab.core.data.CUSTOM_FOOD
import com.thelab.core.data.CustomFood
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Ingredient
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.RECIPE
import com.thelab.core.data.Recipe
import com.thelab.core.data.Record
import com.thelab.core.data.customFoodByBarcode
import com.thelab.core.data.used
import com.thelab.core.ui.LabTheme
import com.thelab.food.library.Portion
import com.thelab.food.library.Serving
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** Uses the screens the way a person would. All foods are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class MyFoodsTest {
    @get:Rule
    val compose = createComposeRule()

    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val store get() = LabStore.of(app)

    private val bar = CustomFood("Peanut bar", "Example Snacks", null, "1 bar", 60_000, null, Nutrients(250_000, 20_000, 23_000, 9_000, 3_000))
    private val rice = Ingredient("White rice, dry", null, "usda_lab", 200.0, "g", Ingredient.Measure.GRAMS, 1.0, 200.0, Nutrients(700_000, 14_000, 156_000, 1_200, 2_600))
    private val chicken = Ingredient("Chicken breast, raw", null, "usda_lab", 500.0, "g", Ingredient.Measure.GRAMS, 1.0, 500.0, Nutrients(600_000, 112_500, 0, 13_000, 0))
    private val bowl = Recipe("Chicken and rice", listOf(rice, chicken), 900_000, 4.0)

    /** Stands in for food search: finds the peanut bar, and always uses two. */
    private val twoBars = IngredientScreens(
        find = { _, onPick, _ -> LaunchedEffect(Unit) { onPick(Record("made-up", 1, bar).asFood()) } },
        amount = { start, _, _, onDone -> LaunchedEffect(Unit) { onDone(start.copy(amount = BigDecimal(2))) } },
    )

    @Composable
    private fun Page(content: @Composable () -> Unit) {
        LabTheme { Surface(color = MaterialTheme.colorScheme.background, content = content) }
    }

    private fun type(number: String) {
        for (key in number) compose.onNodeWithContentDescription(if (key == '.') "Decimal point" else "$key").performClick()
    }

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    /** Waits for loading and saving, which happen away from the screen. */
    private fun waitFor(text: String) = compose.waitUntil(5_000) {
        compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitUntilSaved(isSaved: () -> Boolean) = compose.waitUntil(5_000) {
        compose.waitForIdle()
        isSaved()
    }

    @Test
    fun anUnknownBarcodeBecomesAFoodThatIsFoundNextTime() {
        var savedId by mutableStateOf<String?>(null)
        val tester = StateRestorationTester(compose)
        tester.setContent { Page { EditFoodScreen(null, "0012345678905", onBack = {}, onSaved = { savedId = it }) } }
        compose.onNodeWithText("Save food").assertIsNotEnabled()
        compose.onNodeWithText("Name").performTextInput("Peanut bar ")
        compose.onNodeWithText("Serving").performTextReplacement("1 bar")
        picture("new-food-empty")
        compose.onNodeWithText("One serving is").performClick()
        for (number in listOf("60", "250", "9", "23")) {
            type(number)
            compose.onNodeWithContentDescription("Next").performClick()
        }
        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithContentDescription("Next").performClick()
        compose.onNodeWithText("Protein").assertIsDisplayed()
        type("20.5")
        picture("new-food-typing")
        compose.onNodeWithContentDescription("Done").performClick()
        compose.onNodeWithText("Save food").assertIsEnabled().performClick()
        waitUntilSaved { savedId != null }

        val expected = CustomFood("Peanut bar", null, "12345678905", "1 bar", 60_000, null, Nutrients(250_000, 20_500, 23_000, 9_000, null))
        assertEquals(expected, runBlocking { store.read { customFoodByBarcode("012345678905") } }?.data)
    }

    @Test
    fun whatWasFoundOnlineIsOnlySavedAfterACheck() {
        var savedId by mutableStateOf<String?>(null)
        val found = bar.copy(barcode = "12345678905")
        compose.setContent { Page { EditFoodScreen(null, "0012345678905", onBack = {}, onSaved = { savedId = it }, start = found) } }
        compose.onNodeWithText("Check every number against your label", substring = true).assertIsDisplayed()
        picture("new-food-from-open-food-facts")
        assertNull(runBlocking { store.read { customFoodByBarcode("12345678905") } })
        compose.onNodeWithText("Save food").performClick()
        waitUntilSaved { savedId != null }
        assertEquals(found, runBlocking { store.read { customFoodByBarcode("12345678905") } }?.data)
    }

    @Test
    fun editingARecipeLeavesPastEntriesUnchanged() {
        val logged = runBlocking {
            val id = store.edit { add(RECIPE, bowl) }
            val portion = Record(id, 1, bowl).asFood().let { Portion(it, BigDecimal(225), Serving("g", BigDecimal.ONE)) }
            val entry = FoodEntry(
                LocalDate.parse("2031-04-05"), OffsetDateTime.parse("2031-04-05T12:30:00-05:00"), portion.food.name, null,
                portion.food.origin.code, 225.0, "g", portion.weightMg, portion.nutrients,
            )
            store.edit { add(FOOD_ENTRY, entry) }
            store.read { all(FOOD_ENTRY) }
        }
        val id = runBlocking { store.read { all(RECIPE) }.single().id }
        var saved by mutableStateOf(false)
        compose.setContent { Page { EditRecipeScreen(id, onBack = {}, onSaved = { saved = true }, screens = twoBars) } }
        waitFor("Chicken and rice")
        picture("recipe-light")
        compose.onNodeWithContentDescription("Remove White rice, dry").performClick()
        compose.onNodeWithText("Add ingredient").performScrollTo().performClick()
        waitFor("Peanut bar")
        compose.onNodeWithText("Cooked weight").performScrollTo().performClick()
        type("700")
        picture("recipe-typing")
        compose.onNodeWithText("Save recipe").performClick()
        waitUntilSaved { saved }

        val changed = runBlocking { store.read { get(RECIPE, id) } }!!.data
        assertEquals(listOf("Chicken breast, raw", "Peanut bar"), changed.ingredients.map { it.name })
        assertEquals(500_000L, changed.ingredients.last().used.energyCal)
        assertEquals(700_000L, changed.cookedWeightMg)
        assertEquals(logged, runBlocking { store.read { all(FOOD_ENTRY) } })
    }

    @Test
    fun aDeletedFoodCanBeBroughtBack() {
        val id = runBlocking { store.edit { add(CUSTOM_FOOD, bar) } }
        var saved by mutableStateOf(false)
        compose.setContent { Page { EditFoodScreen(id, null, onBack = {}, onSaved = { saved = true }) } }
        waitFor("Delete food")
        compose.onNodeWithText("Delete food").performScrollTo().performClick()
        waitFor("Undo")
        assertNull(runBlocking { store.read { get(CUSTOM_FOOD, id) } })
        picture("food-deleted")
        compose.onNodeWithText("Undo").performClick()
        waitUntilSaved { saved }
        assertEquals(bar, runBlocking { store.read { get(CUSTOM_FOOD, id) } }?.data)
    }

    @Test
    fun leavingAsksOnlyWhenSomethingWasTyped() {
        var left by mutableStateOf(0)
        compose.setContent { Page { EditRecipeScreen(null, onBack = { left++ }, onSaved = {}, screens = twoBars) } }
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, left)
        compose.onNodeWithText("Name").performTextInput("Soup")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Leave without saving?").assertIsDisplayed()
        compose.onNodeWithText("Keep editing").performClick()
        compose.onNodeWithText("Soup").assertIsDisplayed()
        assertEquals(1, left)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Leave").performClick()
        assertEquals(2, left)
    }

    @Test
    fun leavingStillAsksAfterAddingAnIngredient() {
        var left by mutableStateOf(0)
        compose.setContent { Page { EditRecipeScreen(null, onBack = { left++ }, onSaved = {}, screens = twoBars) } }
        compose.onNodeWithText("Name").performTextInput("Soup")
        compose.onNodeWithText("Add ingredient").performClick()
        waitFor("Peanut bar")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Leave without saving?").assertIsDisplayed()
        assertEquals(0, left)
    }

    @Test
    fun aDoubleTapSavesOnce() {
        var saves by mutableStateOf(0)
        compose.setContent { Page { EditFoodScreen(null, null, onBack = {}, onSaved = { saves++ }) } }
        compose.onNodeWithText("Name").performTextInput("Peanut bar")
        compose.onNodeWithText("Calories").performClick()
        type("250")
        val save = compose.onNodeWithText("Save food").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnUiThread { save(); save() }
        waitUntilSaved { saves > 0 }
        compose.runOnUiThread { save() }
        compose.waitForIdle()
        assertEquals(1, saves)
        assertEquals(1, runBlocking { store.read { all(CUSTOM_FOOD) } }.size)
    }

    @Test
    fun aNumberThatIsFarTooLargeIsNotSavedAndSaysSo() {
        val huge = rice.copy(nutrients = rice.nutrients.copy(energyCal = 100_000_000))
        var saved by mutableStateOf(false)
        compose.setContent { Page { EditRecipeScreen(null, onBack = {}, onSaved = { saved = true }, screens = IngredientScreens(
            find = twoBars.find,
            amount = { start, _, _, onDone -> LaunchedEffect(Unit) { onDone(Portion(start.food.copy(nutrients = huge.nutrients), BigDecimal(2), start.serving)) } },
        )) } }
        compose.onNodeWithText("Name").performTextInput("Too much")
        compose.onNodeWithText("Add ingredient").performClick()
        waitFor("Save recipe")
        compose.onNodeWithText("Save recipe").performClick()
        waitFor("That didn't save. Check for a number that is far too large.")
        assertTrue(!saved)
    }

    /** The whole way through, with the real food search and amount pages. */
    @Test
    fun aRecipeCanMixDatabaseFoodsWithOneTypedInOnTheSpot() {
        var saved by mutableStateOf(false)
        compose.setContent { Page { EditRecipeScreen(null, onBack = {}, onSaved = { saved = true }) } }
        compose.onNodeWithText("Name").performTextInput("Bar crumble")
        compose.onNodeWithText("Add ingredient").performClick()
        compose.onNodeWithContentDescription("Search foods").performTextInput("banana")
        compose.waitUntil(20_000) { compose.onAllNodes(hasText("Banana, raw")).fetchSemanticsNodes().isNotEmpty() }
        picture("recipe-find-ingredient")
        compose.onNodeWithText("Banana, raw").performClick()
        compose.onNodeWithText("g").performScrollTo().performClick()
        type("200")
        compose.onNodeWithContentDescription("Add").performClick()

        repeat(2) { round ->
            compose.onNodeWithText("Add ingredient").performScrollTo().performClick()
            compose.onNodeWithText("Add a food that isn't listed").performClick()
            compose.onNodeWithText("Name").performTextInput("Made-up bar $round")
            compose.onNodeWithText("Calories").performClick()
            type("250")
            compose.onNodeWithText("Save food").performClick()
            waitFor("How much?")
            compose.onNodeWithContentDescription("Add").performClick()
            waitFor("Made-up bar $round")
        }
        // Opens at the amount that is in the recipe.
        compose.onNodeWithText("Banana, raw").performScrollTo().performClick()
        waitFor("How much?")
        assertEquals("one oz to choose", 1, compose.onAllNodes(hasText("oz")).fetchSemanticsNodes().size)
        assertEquals("one g to choose", 1, compose.onAllNodes(hasTextExactly("g") and isSelectable()).fetchSemanticsNodes().size)
        compose.onNodeWithText("200").assertIsDisplayed()
        type("100")
        compose.onNodeWithContentDescription("Save").performClick()
        picture("recipe-mixed")
        compose.onNodeWithText("Save recipe").performClick()
        waitUntilSaved { saved }

        val recipe = runBlocking { store.read { all(RECIPE) } }.single().data
        assertEquals(listOf(100.0, 1.0, 1.0), recipe.ingredients.map { it.amount })
        assertEquals("g", recipe.ingredients.first().unit)
        assertEquals(500_000L, recipe.ingredients.drop(1).sumOf { it.used.energyCal!! })
    }

    private fun showList(suffix: String) {
        runBlocking {
            store.edit {
                add(CUSTOM_FOOD, bar)
                add(CUSTOM_FOOD, CustomFood("Oat drink", null, null, "1 cup", null, 240_000, Nutrients(120_000, 3_000, 16_000, 5_000, null)))
                add(RECIPE, bowl)
            }
        }
        compose.setContent { Page { MyFoodsScreen({}, {}, {}, {}) } }
        waitFor("Oat drink")
        picture("my-foods-$suffix")
    }

    @Test
    fun listInLight() = showList("light")

    @Test
    @Config(qualifiers = "+night")
    fun listInDark() = showList("dark")

    @Test
    fun largeTextStillFits() {
        RuntimeEnvironment.setFontScale(1.5f)
        val id = runBlocking { store.edit { add(CUSTOM_FOOD, bar) } }
        compose.setContent { Page { EditFoodScreen(id, null, {}, {}) } }
        waitFor("Peanut bar")
        picture("edit-food-large-text")
        compose.onNodeWithText("Calories").performScrollTo().performClick()
        picture("edit-food-large-text-typing")
    }
}
