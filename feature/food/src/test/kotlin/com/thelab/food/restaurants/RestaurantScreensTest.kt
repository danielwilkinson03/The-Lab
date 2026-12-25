package com.thelab.food.restaurants

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.LabStore
import com.thelab.core.data.PLANNED_FOOD
import com.thelab.core.data.RESTAURANT_MENU
import com.thelab.core.ui.LabTheme
import com.thelab.food.AddFood
import com.thelab.food.FoodFeature
import com.thelab.food.log.LocalNow
import com.thelab.food.log.Slot
import com.thelab.food.log.TODAY
import com.thelab.food.log.time
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Uses the real screens and saved data with made-up menus. Android's file screen is replaced: it always picks the menu file. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class RestaurantScreensTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val visibility = FeatureVisibility()

    private object Screens : Navigator {
        val stack = mutableStateListOf<NavKey>()
        override fun open(screen: NavKey) {
            stack += screen
        }
        override fun back() {
            stack.removeAt(stack.lastIndex)
        }
    }

    private val filePicker = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                val file = folder.newFile().apply { writeText(MADE_UP_MENUS) }
                dispatchResult(requestCode, Uri.fromFile(file))
            }
        }
    }

    private fun show(first: NavKey) {
        Screens.stack.apply { clear(); add(first) }
        val provider = entryProvider<NavKey> { with(FoodFeature) { screens(Screens) } }
        compose.setContent {
            CompositionLocalProvider(
                LocalNow provides { time("12:30") }, LocalActivityResultRegistryOwner provides filePicker, LocalFeatureVisibility provides visibility,
            ) {
                LabTheme {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        val key = Screens.stack.last()
                        rememberSaveableStateHolder().SaveableStateProvider("${Screens.stack.size}-$key") { provider(key).Content() }
                    }
                }
            }
        }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun entries() = runBlocking { store.read { between(FOOD_ENTRY, TODAY, TODAY) } }.map { it.data }
    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun addMenus() {
        runBlocking { store.edit { saveMenus(readMenuFile(MADE_UP_MENUS.byteInputStream())) } }
    }

    @Test
    fun menusAreAddedFromAFileAndABuiltMealIsLogged() {
        show(AddFood())
        waitFor("Restaurants")
        picture("restaurants-add-food")
        compose.onNodeWithText("Restaurants").performClick()
        waitFor("No menus yet")
        picture("restaurants-none")
        compose.onNodeWithText("Add menus from a file").performClick()
        waitFor("Added Example Grill, Made-Up Burger.")
        waitFor("8 items · checked Apr 1, 2031")
        waitFor("over 6 months old")
        picture("restaurants-list")

        compose.onNodeWithText("Example Grill").performClick()
        waitFor("Grilled chicken bowl")
        picture("restaurants-menu")
        compose.onNodeWithText("Build your own").performClick()
        for (part in listOf("Chicken", "White rice", "Black beans")) {
            compose.onNodeWithContentDescription("Add $part").performScrollTo().performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Take back $part")).fetchSemanticsNodes().isNotEmpty() }
        }
        waitFor("Added here: 3 items, 520 kcal")
        picture("restaurants-built-meal")
        assertEquals(listOf("Chicken", "White rice", "Black beans"), entries().map { it.name })
        assertEquals(setOf("Example Grill" to "restaurant_menu"), entries().map { it.brand to it.source }.toSet())

        Thread.sleep(700) // Sooner would count as a double tap.
        compose.onNodeWithContentDescription("Take back White rice").performScrollTo().performClick()
        waitFor("Added here: 2 items, 310 kcal")
        assertEquals(2, entries().size)
    }

    @Test
    fun anItemCanBeSearchedForAndRemovingTheMenuKeepsTheLog() {
        addMenus()
        show(OpenMenu("menu-examplegrill"))
        waitFor("Grilled chicken bowl")
        compose.onNodeWithText("Search this menu").performTextInput("lemon")
        waitFor("1 large")
        picture("restaurants-menu-search")
        compose.onNodeWithText("1 large", substring = true).performClick()
        waitFor("How much?")
        waitFor("Restaurant menu")
        picture("restaurants-amount")
        compose.onNodeWithContentDescription("Log").performClick()
        compose.waitUntil(10_000) { entries().size == 1 }
        waitFor("Remove this menu")

        compose.onNodeWithText("Remove this menu").performScrollTo().performClick()
        waitFor("Remove Example Grill?")
        compose.onNodeWithText("Remove").performClick()
        waitFor("This menu was removed.")
        assertEquals(listOf("Made-Up Burger"), runBlocking { store.read { all(RESTAURANT_MENU) } }.map { it.data.name })
        assertEquals(310_000L, entries().single().energyCal)
    }

    @Test
    fun foodForAnotherDayIsPlannedInsteadOfLogged() {
        val tomorrow = TODAY.plusDays(1)
        addMenus()
        show(OpenMenu("menu-examplegrill", Slot(day = tomorrow, hour = 12)))
        waitFor("Grilled chicken bowl")
        compose.onNodeWithContentDescription("Add Grilled chicken bowl").performScrollTo().performClick()
        waitFor("Planned Grilled chicken bowl")
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Take back Grilled chicken bowl")).fetchSemanticsNodes().isNotEmpty() }
        val (planned, eaten) = runBlocking { store.read { between(PLANNED_FOOD, tomorrow, tomorrow) to between(FOOD_ENTRY, TODAY, tomorrow) } }
        assertEquals(listOf("Grilled chicken bowl"), planned.map { it.data.name })
        assertEquals(0, eaten.size)
    }

    @Test
    fun aLongMenuIsShownInParts() {
        addMenus()
        runBlocking {
            store.edit {
                val menu = get(RESTAURANT_MENU, "menu-examplegrill")!!.data
                val drinks = (1..120).map { menu.items.first().copy(id = "drink-$it", section = "Drinks", name = "Drink number $it") }
                set(RESTAURANT_MENU, "menu-examplegrill", menu.copy(items = drinks))
            }
        }
        show(OpenMenu("menu-examplegrill"))
        waitFor("Drink number 50")
        compose.onNodeWithText("Drink number 51").assertDoesNotExist()
        compose.onNodeWithText("Show more (70 left)").performScrollTo().performClick()
        waitFor("Drink number 100")
        compose.onNodeWithText("Show more (20 left)").performScrollTo().performClick()
        waitFor("Drink number 120")
        compose.onNodeWithText("Show more", substring = true).assertDoesNotExist()
    }

    @Test
    fun hidingRestaurantsHidesThemInSearchToo() {
        addMenus()
        show(AddFood())
        waitFor("Quick add")
        compose.onNodeWithText("Food, brand or barcode number").performTextInput("steak bowl")
        waitFor("Example Grill")
        picture("restaurants-in-search")
        visibility.setShown(Restaurants.id, false)
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Example Grill", substring = true)).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("Clear").performClick()
        waitFor("Quick add")
        compose.onNodeWithText("Restaurants").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "+night")
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        addMenus()
        show(OpenMenu("menu-examplegrill"))
        waitFor("Grilled chicken bowl")
        picture("restaurants-menu-large-text")
    }
}
