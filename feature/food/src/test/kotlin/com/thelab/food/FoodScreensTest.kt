package com.thelab.food

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.thelab.core.ui.LabTheme
import com.thelab.food.library.Food
import com.thelab.food.library.FoodLibrary
import com.thelab.food.library.Portion
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Looks up foods in the real food database, the way a person would. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
@OptIn(ExperimentalTestApi::class)
class FoodScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private var picked by mutableStateOf<Food?>(null)
    private var done: Portion? = null

    private fun show(start: Portion? = null) = compose.setContent {
        LabTheme {
            Surface(color = MaterialTheme.colorScheme.background) {
                val food = picked
                if (food == null) {
                    FoodSearchScreen(onBack = {}, onPick = { picked = it }) { Text("Your usual foods") }
                } else {
                    FoodAmountScreen(food, "Log", onBack = {}, onDone = { done = it }, start = start)
                }
            }
        }
    }

    private fun type(query: String, expect: String) {
        compose.onNodeWithContentDescription("Search foods").performTextReplacement(query)
        compose.waitUntil(20_000) { compose.onAllNodesWithText(expect).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun searchAndPick(suffix: String) {
        show()
        compose.onNodeWithText("Your usual foods").assertIsDisplayed()
        type("chicken breast", "Chicken breast, skinless, roasted")
        compose.onNodeWithText("Your usual foods").assertDoesNotExist()
        picture("food-search-$suffix")
        compose.onNodeWithText("Chicken breast, skinless, roasted").performClick()
        compose.onNodeWithText("How much?").assertIsDisplayed()
        picture("food-amount-$suffix")
    }

    @Test
    fun light() {
        searchAndPick("light")
        // The first serving is chosen. Switching to grams keeps the amount of food.
        val serving = picked!!.servings.first()
        compose.onNodeWithText("g").performScrollTo().performClick()
        for (key in "150") compose.onNodeWithContentDescription("$key").performClick()
        compose.onNodeWithText("46.5 g").assertExists()
        compose.onNodeWithContentDescription("Log").performClick()
        assertEquals("150 g", done!!.describe())
        assertEquals(247_500L, done!!.nutrients.energyCal)
        compose.onNodeWithText(serving.label).performScrollTo().performClick()
        compose.onNodeWithContentDescription("Log").performClick()
        assertEquals(Portion(picked!!, BigDecimal(1), serving), done)
    }

    @Test
    @Config(qualifiers = "+night")
    fun dark() = searchAndPick("dark")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        searchAndPick("large-text")
    }

    @Test
    fun showsBrandsClosestMatchesAndNothing() {
        show()
        type("chobani vanilla", "Packaged foods")
        picture("food-search-brand")
        type("banana xqzxqz", "Nothing has all of those words. These are the closest.")
        type("xqzxqz", "No food matches “xqzxqz”. Try fewer or simpler words, such as “chicken breast”.")
        picture("food-search-nothing")
        compose.onNodeWithContentDescription("Clear").performClick()
        compose.onNodeWithText("Your usual foods").assertIsDisplayed()
    }

    @Test
    fun saysSoWhenAFoodIsGone() {
        compose.setContent { LabTheme { FoodById("usda-0", onBack = {}) { Text("found") } } }
        compose.waitUntil(20_000) { compose.onAllNodesWithText("This food is no longer in the food list.", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun oneLetterIsNotASearchYet() {
        show()
        compose.onNodeWithContentDescription("Search foods").performTextReplacement("c")
        compose.onNodeWithText("Your usual foods").assertIsDisplayed()
    }

    @Test
    fun showMoreListsTheRest() {
        show()
        type("cheese", "Common foods")
        compose.onAllNodes(hasText("Show 14 more"))[0].performScrollTo().performClick()
        compose.onNodeWithText("Show 14 more").assertDoesNotExist()
    }

    @Test
    fun startsFromLastTimesAmountAndIgnoresImpossibleOnes() {
        val food = runBlocking { FoodLibrary.of(RuntimeEnvironment.getApplication()).search("chicken breast").first() }
        picked = food
        show(start = Portion(food, BigDecimal("2.5"), food.servings.last()))
        compose.onNodeWithContentDescription("Log").performClick()
        assertEquals("2.5", done!!.amount.toPlainString())
        assertEquals(food.servings.last(), done!!.serving)
        done = null
        compose.onNodeWithContentDescription("0").performClick()
        compose.onNodeWithContentDescription("Log").performClick()
        for (key in "99999") compose.onNodeWithContentDescription("$key").performClick()
        compose.onNodeWithContentDescription("Log").performClick()
        compose.onNodeWithText("That is more than can be logged at once.").performScrollTo().assertIsDisplayed()
        assertEquals(null, done)
    }
}
