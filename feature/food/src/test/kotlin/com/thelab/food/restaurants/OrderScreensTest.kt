package com.thelab.food.restaurants

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PLANNED_FOOD
import com.thelab.core.data.RESTAURANT_MENU
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.ui.LabTheme
import com.thelab.food.AddFood
import com.thelab.food.FoodFeature
import com.thelab.food.log.LocalNow
import com.thelab.food.log.Slot
import com.thelab.food.log.TODAY
import com.thelab.food.log.at
import com.thelab.food.log.bar
import com.thelab.food.log.chicken
import com.thelab.food.log.eggs
import com.thelab.food.log.milk
import com.thelab.food.log.oats
import com.thelab.food.log.rice
import com.thelab.food.log.time
import com.thelab.food.today.dayFood
import com.thelab.food.today.left
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** "What should I order?" on the real saved data with made-up menus. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class OrderScreensTest {
    @get:Rule
    val compose = createComposeRule()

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

    private fun show(first: NavKey) {
        Screens.stack.apply { clear(); add(first) }
        val provider = entryProvider<NavKey> { with(FoodFeature) { screens(Screens) } }
        compose.setContent {
            CompositionLocalProvider(
                LocalNow provides { time("18:30") }, LocalFeatureVisibility provides visibility,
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

    /** At 6:30 PM on a made-up day with 943 kcal and 53.5 g of protein left. */
    private fun aDay(targets: Boolean = true) = runBlocking {
        store.edit {
            saveMenus(readMenuFile(MADE_UP_MENUS.byteInputStream()))
            listOf(oats(0, "07:30"), milk(0, "07:30"), chicken(0, "12:30"), rice(0, "12:30"), eggs(0, "15:00"), bar(0, "15:00")).forEach { add(FOOD_ENTRY, it) }
            if (targets) addVersion(TARGETS, Targets(TODAY.minusDays(60), Nutrients(2_400_000, 175_000, 280_000, 75_000, null), null, null))
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aTypedNameLeadsToAnOrderThatOneTapLogs() {
        aDay()
        show(AddFood())
        waitFor("What to order")
        picture("order-add-food")
        compose.onNodeWithText("What to order").performClick()
        waitFor("Example Grill")
        waitFor("Made-Up Burger")
        picture("order-where")
        compose.onNodeWithText("Where are you eating?").performTextInput("exampel gril")
        compose.waitUntil(10_000) { !shows("Made-Up Burger") }
        compose.onNode(hasSetTextAction()).performImeAction()
        waitFor("Left today")
        waitFor("Log now")
        picture("order-ideas")
        val before = entries().size
        val expected = runBlocking { store.read { dayFood(TODAY) to get(RESTAURANT_MENU, "menu-examplegrill")!! } }
            .let { (day, menu) -> day.orders(menu, Slot().at(time("18:30")), OrderBy.FIT, Share.ALL) }.ideas.first()
        compose.onAllNodesWithText("Log now").onFirst().performScrollTo().performClick()
        compose.waitUntil(10_000) { entries().size > before }
        val logged = entries().drop(before)
        assertEquals(expected.foods.map { it.name to it.nutrients }.toSet(), logged.map { it.name to it.nutrients }.toSet())
        assertEquals(setOf("Example Grill" to time("18:30").toOffsetDateTime()), logged.map { it.brand to it.at }.toSet())
        assertEquals(expected.after.left(), runBlocking { store.read { dayFood(TODAY) } }.left())
        // Back where it was asked, not on a page of orders for a day that has changed.
        compose.waitUntil(10_000) {
            shadowOf(RuntimeEnvironment.getApplication().mainLooper).idle()
            Screens.stack.last() is WhatToOrder
        }
    }

    @Test
    fun theOrderCanBeSortedAndFoodLeftOut() {
        aDay()
        show(OpenMenu("menu-examplegrill"))
        waitFor("What should I order?")
        picture("order-from-menu")
        compose.onNodeWithText("What should I order?").performClick()
        waitFor("Log now")
        compose.onNodeWithText("Lightest").performClick()
        compose.waitUntil(10_000) { !shows("How much of it is for this meal?") }
        picture("order-lightest")
        compose.onNodeWithText("Most protein").performClick()
        waitFor("How much of it is for this meal?")
        compose.onAllNodes(hasContentDescription("Leave out Chicken")).onFirst().performScrollTo().performClick()
        waitFor("Bring back what I left out")
        assertEquals(0, compose.onAllNodes(hasContentDescription("Leave out Chicken")).fetchSemanticsNodes().size)
        compose.onNodeWithText("See the whole menu").performScrollTo().performClick()
        waitFor("Search this menu")
    }

    @Test
    fun aPlaceThatIsNotSavedIsAskedToClaude() {
        aDay()
        show(WhatToOrder())
        waitFor("Example Grill")
        compose.onNodeWithText("Where are you eating?").performTextInput("Noodle Test")
        waitFor("“Noodle Test” isn't saved on this phone")
        waitFor("Ask Claude about Noodle Test")
        picture("order-not-saved")
        compose.onNodeWithText("Ask Claude about Noodle Test").performClick()
        waitFor("I'm eating at the restaurant named “Noodle Test”.")
        waitFor("Calories: 943 kcal left")
        picture("order-ask-claude")
        assertNull("nothing leaves before the tap", shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
    }

    @Test
    fun aMenuCanBePhotographed() {
        aDay()
        show(WhatToOrder())
        waitFor("Photo of a menu")
        compose.onNodeWithText("Photo of a menu").performScrollTo().performClick()
        waitFor("Take or choose a photo of the menu.")
        picture("order-photo")
    }

    @Test
    fun anotherDayIsPlannedInsteadOfLogged() {
        val tomorrow = TODAY.plusDays(1)
        aDay()
        show(OrderFrom("menu-examplegrill", Slot(day = tomorrow, hour = 12)))
        waitFor("Plan for 12 PM")
        waitFor("Left tomorrow")
        assertFalse(shows("Log now"))
        compose.onAllNodesWithText("Plan for 12 PM").onFirst().performScrollTo().performClick()
        compose.waitUntil(10_000) { runBlocking { store.read { between(PLANNED_FOOD, tomorrow, tomorrow) } }.isNotEmpty() }
        assertEquals(0, runBlocking { store.read { between(FOOD_ENTRY, tomorrow, tomorrow) } }.size)
    }

    @Test
    fun withoutTargetsTheOrdersCanStillBeCompared() {
        aDay(targets = false)
        show(OrderFrom("menu-examplegrill"))
        waitFor("Log now")
        assertTrue(shows("Eaten today"))
        assertFalse(shows("Best fit") || shows("How much of it"))
        picture("order-no-targets")
    }

    @Test
    fun theButtonsCanBeHidden() {
        aDay()
        visibility.setShown(ORDER_PART.id, false)
        show(OpenMenu("menu-examplegrill"))
        waitFor("Grilled chicken bowl")
        assertFalse(shows("What should I order?"))
        compose.runOnIdle { Screens.stack.apply { clear(); add(AddFood()) } }
        waitFor("Quick add")
        assertFalse(shows("What to order"))
    }

    @Test
    @Config(qualifiers = "+night")
    fun dark() {
        aDay()
        show(OrderFrom("menu-examplegrill"))
        waitFor("Log now")
        picture("order-ideas-dark")
    }

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        aDay()
        show(OrderFrom("menu-examplegrill"))
        waitFor("Log now")
        picture("order-ideas-large-text")
    }

    @Test
    fun theTextForAPhotoAsksWhatToSwapAndSaysWhatIsLeft() {
        val text = orderText(null, Slot().at(time("18:30")), null)
        assertTrue(text, text.startsWith("This is the menu where I'm eating."))
        assertTrue(text, "what to swap or leave off" in text && "Don't log anything yet." in text)
        assertTrue(text, text.endsWith("Eating: Sat, Apr 5, 2031 at 6:30 PM (UTC-05:00)"))
    }
}
