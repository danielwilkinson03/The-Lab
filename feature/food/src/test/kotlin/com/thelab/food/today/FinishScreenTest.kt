package com.thelab.food.today

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Ingredient
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PLANNED_FOOD
import com.thelab.core.data.RECIPE
import com.thelab.core.data.Recipe
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.ui.LabTheme
import com.thelab.food.FinishDay
import com.thelab.food.FoodFeature
import com.thelab.food.FoodHome
import com.thelab.food.log.FoodHomeScreen
import com.thelab.food.log.LocalNow
import com.thelab.food.log.TODAY
import com.thelab.food.log.bar
import com.thelab.food.log.chicken
import com.thelab.food.log.eggs
import com.thelab.food.log.milk
import com.thelab.food.log.oats
import com.thelab.food.log.rice
import com.thelab.food.log.time
import com.thelab.food.log.toast
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** "Finish my day" on the real saved data, at 5:40 PM on a made-up day. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class FinishScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app: Application = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val now = time("17:40")
    private val opened = mutableListOf<NavKey>()
    private var closed = 0

    private val navigator = object : Navigator {
        override fun open(screen: NavKey) {
            opened += screen
        }
        override fun back() {
            closed++
        }
    }

    private fun save(vararg entries: FoodEntry, targets: Boolean = true) = runBlocking {
        store.edit {
            entries.forEach { add(FOOD_ENTRY, it) }
            if (targets) addVersion(TARGETS, Targets(TODAY.minusDays(60), Nutrients(2_500_000, 175_000, 280_000, 75_000, null), null, null))
        }
    }

    private fun aWeek() = save(
        chicken(1, "18:30"), rice(1, "18:30"), chicken(3, "18:40"), rice(3, "18:40"), bar(2, "21:00"), bar(4, "20:45"), eggs(5, "19:00"), toast(5, "19:00"),
        oats(1, "07:30"), milk(1, "07:30"), oats(0, "07:30"), milk(0, "07:30"), chicken(0, "12:30"), rice(0, "12:30"), eggs(0, "15:00"), bar(0, "15:00"),
    )

    private fun addChili() = runBlocking {
        val beans = Ingredient("Example beans", null, "usda_lab", 800.0, "g", Ingredient.Measure.GRAMS, 1.0, 100.0, Nutrients(230_000, 20_000, 24_000, 6_000, 6_000))
        store.edit { add(RECIPE, Recipe("Example chili", listOf(beans), 1_200_000, 4.0)) }
    }

    private fun show(visibility: FeatureVisibility = FeatureVisibility(), content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalNow provides { now }, LocalFeatureVisibility provides visibility) {
            LabTheme { Surface(color = MaterialTheme.colorScheme.background) { content() } }
        }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntilClosed() = compose.waitUntil(10_000) {
        shadowOf(app.mainLooper).idle()
        closed == 1
    }

    private fun saved() = runBlocking { store.read { between(FOOD_ENTRY, TODAY, TODAY).map { it.data } to between(PLANNED_FOOD, TODAY, TODAY).map { it.data } } }

    private fun pictures(suffix: String) {
        aWeek()
        addChili()
        show { FinishDayScreen(FinishDay(), navigator) }
        waitFor("Log now")
        compose.onNode(isRoot()).saveScreenshot("finish-day-$suffix")
    }

    @Test
    fun light() = pictures("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = pictures("dark")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        pictures("large-text")
    }

    @Test
    fun oneTapLogsTheWholeIdeaNow() {
        aWeek()
        show { FinishDayScreen(FinishDay(), navigator) }
        waitFor("Log now")
        val before = saved().first.size
        val ideas = runBlocking { store.read { dayFood(TODAY) to pantry(now) } }.let { (day, pantry) -> day.ideas(pantry, now) }
        compose.onAllNodesWithText("Log now").onFirst().performScrollTo().performClick()
        waitUntilClosed()
        val added = saved().first.drop(before)
        assertEquals(ideas.first().foods.map { it.name to it.nutrients }.toSet(), added.map { it.name to it.nutrients }.toSet())
        assertTrue(added.all { it.at == now.toOffsetDateTime() && it.day == TODAY })
        assertEquals(ideas.first().after.left(), runBlocking { store.read { dayFood(TODAY) } }.left())
    }

    @Test
    fun planningItDoesNotCountAsEatenAndTakesUpWhatWasLeft() {
        aWeek()
        show { FinishDayScreen(FinishDay(), navigator) }
        waitFor("Plan for 6 PM")
        val eaten = saved().first
        compose.onAllNodesWithText("Plan for 6 PM").onFirst().performScrollTo().performClick()
        waitUntilClosed()
        waitFor("Left after your plan")
        assertEquals(eaten, saved().first)
        assertTrue(saved().second.isNotEmpty() && saved().second.all { it.at.hour == 18 })
    }

    @Test
    fun aFoodCanBeLeftOutAndBroughtBack() {
        aWeek()
        show { FinishDayScreen(FinishDay(), navigator) }
        waitFor("White rice")
        compose.onAllNodes(hasContentDescription("Leave out White rice, cooked")).onFirst().performScrollTo().performClick()
        waitFor("Bring back")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("after this", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText("White rice", substring = true)).fetchSemanticsNodes().let { assertEquals(0, it.size) }
        compose.onNodeWithText("Bring back what I left out").performScrollTo().performClick()
        waitFor("White rice")
    }

    @Test
    fun withoutFoodsItSaysWhy() {
        save()
        show { FinishDayScreen(FinishDay(), navigator) }
        waitFor("None of your foods fits")
        waitFor("Nothing is logged yet")
    }

    @Test
    fun opensFromTodayOnTopOfTheLog() {
        aWeek()
        show { FoodFeature.TodayCard(navigator) }
        waitFor("Finish my day")
        compose.onNode(isRoot()).saveScreenshot("finish-day-button-today")
        compose.onNodeWithText("Finish my day").performClick()
        assertEquals(FoodHome, opened.first())
        val page = opened.last()
        assertTrue(page is FinishDay)
        // The app closes when it's asked for a page that the feature doesn't list.
        entryProvider<NavKey> { with(FoodFeature) { screens(navigator) } }(page)
    }

    @Test
    fun opensFromTheFoodLog() {
        aWeek()
        show { FoodHomeScreen(navigator) }
        waitFor("Finish my day")
        compose.onNode(isRoot()).saveScreenshot("finish-day-button-food")
    }

    @Test
    fun isNotOfferedWhenHiddenOrWithoutTargets() {
        aWeek()
        FeatureVisibility.load(app).setShown(FINISH_PART.id, false)
        show(FeatureVisibility.load(app)) { FoodFeature.TodayCard(navigator) }
        waitFor("kcal left")
        compose.onAllNodesWithText("Finish my day").fetchSemanticsNodes().let { assertEquals(0, it.size) }
    }
}
