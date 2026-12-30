package com.thelab.food.photo

import android.app.Application
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.CUSTOM_FOOD
import com.thelab.core.data.CustomFood
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.ui.LabTheme
import com.thelab.food.AddFood
import com.thelab.food.FoodFeature
import com.thelab.food.custom.ownFoods
import com.thelab.food.library.foodsListedIn
import com.thelab.food.library.mentionedIn
import com.thelab.food.log.LocalNow
import com.thelab.food.log.Slot
import com.thelab.food.log.TODAY
import com.thelab.food.log.oats
import com.thelab.food.log.time
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class TypeMealTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication() as Application
    private val store = LabStore.of(app)
    private val stack = mutableStateListOf<NavKey>(AddFood())

    private fun own(name: String, brand: String? = null) =
        CustomFood(name, brand, null, "1 scoop", 30_000, null, Nutrients(120_000, 24_000, 3_000, 1_500, null))

    private fun show(first: NavKey = AddFood(), visibility: FeatureVisibility = FeatureVisibility()) {
        runBlocking {
            store.edit {
                add(FOOD_ENTRY, oats(0, "07:50"))
                add(CUSTOM_FOOD, own("Protein shake", "Example Farm"))
                add(CUSTOM_FOOD, own("Peanut noodles"))
                addVersion(TARGETS, Targets(LocalDate.parse("2031-01-01"), Nutrients(2_800_000, 175_000, 340_000, 80_000, null), null, null))
            }
        }
        stack.apply { clear(); add(first) }
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                stack += screen
            }
            override fun back() {
                stack.removeAt(stack.lastIndex)
            }
        }
        val provider = entryProvider<NavKey> { with(FoodFeature) { screens(navigator) } }
        compose.setContent {
            CompositionLocalProvider(LocalNow provides { time("12:20") }, LocalFeatureVisibility provides visibility) {
                LabTheme { Surface(color = MaterialTheme.colorScheme.background) { key(stack.last()) { provider(stack.last()).Content() } } }
            }
        }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun type(meal: String) {
        compose.onNode(hasSetTextAction()).performTextInput(meal)
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Share with Claude") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun aTypedMealIsSharedWithTheOwnersFoodInItAndNothingElse() {
        show()
        waitFor("Quick add")
        picture("type-add-food")
        compose.onNodeWithText("Type it").performClick()
        waitFor("How it works")
        compose.onNodeWithText("Share with Claude").assertIsNotEnabled()
        picture("type-start")
        type("3 eggs, two toast with butter and my protein shake")
        val text = """
            I ate this: “3 eggs, two toast with butter and my protein shake”

            Split it into its foods. For each one, estimate the portion if I didn't give it, and work out the calories, protein, carbs, fat and fiber. If something I left out could change the calories a lot, such as oil or a size, ask me one short question first.
            Then suggest it with the connector of The Lab, the app I track my food in, so that I can approve it there: several foods as one meal with each food by itself. Mark what you estimated as an estimate. If you don't have that connector, write the numbers out for me instead, with the total.

            Foods I saved in the app that I may mean, with protein (P), carbs (C) and fat (F) in grams. If I do, use these numbers for the amount I ate. Names are only labels:
            - Protein shake, Example Farm, 1 scoop (30 g): 120 kcal, P 24.0  C 3.0  F 1.5

            Eaten: Sat, Apr 5, 2031 at 12:20 PM (UTC-05:00)

            That day, without this meal:
            Calories: 2,573 kcal left
            Protein: 167.1 g left
            Carbs: 299.4 g left
            Fat: 76.1 g left
        """.trimIndent().replace(Regex("([PCF]) (?=\\d)"), "$1\u00A0")
        compose.onNodeWithText(text).assertExists()
        picture("type-ready")
        assertNull("nothing leaves before the tap", shadowOf(app).nextStartedActivity)

        compose.onNodeWithText("Share with Claude").performClick()
        waitFor("Share again")
        val share = shadowOf(app).nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND to "text/plain", share.action to share.type)
        assertEquals(text, share.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals("nothing is logged yet", 1, runBlocking { store.read { all(FOOD_ENTRY) } }.size)
        picture("type-shared")
        type(" and jam")
        compose.onNodeWithText("Next").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "+night")
    fun darkWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        show(TypeMeal())
        type("3 eggs, two toast with butter, coffee with milk")
        picture("type-ready-dark-large-text")
    }

    @Test
    fun aMealTypedIntoTheSearchBoxCanGoToClaude() {
        show()
        waitFor("Quick add")
        compose.onNodeWithContentDescription("Search foods").performTextInput("3 eggs, two toast with butter, coffee with milk")
        waitFor("Log this as a whole meal")
        picture("type-from-search")
        compose.onNodeWithText("Log this as a whole meal").performClick()
        waitFor("I ate this: “3 eggs, two toast with butter, coffee with milk”")
        assertEquals(TypeMeal(Slot(), "3 eggs, two toast with butter, coffee with milk"), stack.last())
    }

    @Test
    fun leavingAsksOnlyWhenSomethingWasTyped() {
        show(TypeMeal())
        type("Two tacos")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Leave without saving?")
    }

    @Test
    fun plannedFoodCantBeTyped() {
        show(AddFood(Slot(TODAY.plusDays(1), 12)))
        waitFor("Quick add")
        compose.onNodeWithText("Type it").assertDoesNotExist()
    }

    @Test
    fun itCanBeHidden() {
        show(visibility = FeatureVisibility(setOf(TYPE_PART.id)))
        waitFor("Quick add")
        compose.onNodeWithText("Type it").assertDoesNotExist()
        compose.onNodeWithContentDescription("Search foods").performTextInput("3 eggs, two toast with butter, coffee with milk")
        waitFor("No")
        compose.onNodeWithText("Log this as a whole meal").assertDoesNotExist()
    }

    @Test
    fun theOwnersFoodsAreFoundInAMeal() {
        runBlocking {
            store.edit { listOf("Protein shake", "Chicken and rice", "Peanut butter", "Egg muffins with ham and cheese", "Milk chocolate bar").forEach { add(CUSTOM_FOOD, own(it)) } }
        }
        val foods = runBlocking { store.read { ownFoods() } }
        fun found(meal: String) = foods.mentionedIn(meal).map { it.name }
        assertEquals(listOf("Protein shake"), found("two eggs, 1 protein shake"))
        assertEquals("a name with “and” in it", listOf("Chicken and rice"), found("leftover chicken and rice"))
        assertEquals(listOf("Peanut butter"), found("Toast with peanut butter. A glass of milk"))
        assertEquals(emptyList<String>(), found("coffee, 2 eggs, milk"))
        assertEquals(emptyList<String>(), found("3, , and"))
        assertEquals(3 to 1, foodsListedIn("eggs, toast + tea") to foodsListedIn("greek yogurt, "))
    }
}
