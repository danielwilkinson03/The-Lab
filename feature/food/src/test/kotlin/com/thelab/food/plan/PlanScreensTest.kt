package com.thelab.food.plan

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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
import com.thelab.core.data.TARGET_SHIFT
import com.thelab.core.data.TargetShift
import com.thelab.core.data.Targets
import com.thelab.core.ui.LabTheme
import com.thelab.food.FoodFeature
import com.thelab.food.FoodHome
import com.thelab.food.LogFood
import com.thelab.food.WeekPlan
import com.thelab.food.library.FoodLibrary
import com.thelab.food.log.LocalNow
import com.thelab.food.log.Slot
import com.thelab.food.log.TODAY
import com.thelab.food.log.askAbout
import com.thelab.food.log.bar
import com.thelab.food.log.chicken
import com.thelab.food.log.dayLog
import com.thelab.food.log.milk
import com.thelab.food.log.oats
import com.thelab.food.log.rice
import com.thelab.food.log.time
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Uses the real screens and the real saved data, at a made-up time. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class PlanScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private var now = time("11:05")
    private val tomorrow = TODAY.plusDays(1)

    private object Screens : Navigator {
        val stack = mutableStateListOf<NavKey>(FoodHome)
        override fun open(screen: NavKey) {
            stack += screen
        }
        override fun back() {
            stack.removeAt(stack.lastIndex)
        }
    }

    private fun show(eaten: List<FoodEntry> = emptyList(), planned: List<FoodEntry> = emptyList(), start: NavKey = FoodHome, visibility: FeatureVisibility = FeatureVisibility()) {
        runBlocking {
            store.edit {
                eaten.forEach { add(FOOD_ENTRY, it) }
                planned.forEach { add(PLANNED_FOOD, it) }
                addVersion(TARGETS, Targets(LocalDate.parse("2031-01-01"), Nutrients(2_800_000, 175_000, 340_000, 80_000, null), null, null))
            }
        }
        Screens.stack.apply { clear(); add(start) }
        val provider = entryProvider<NavKey> { with(FoodFeature) { screens(Screens) } }
        compose.setContent {
            CompositionLocalProvider(LocalNow provides { now }, LocalFeatureVisibility provides visibility) {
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

    private fun eaten(day: LocalDate = TODAY) = runBlocking { store.read { between(FOOD_ENTRY, day, day) } }.map { it.data }
    private fun planned(day: LocalDate = TODAY) = runBlocking { store.read { between(PLANNED_FOOD, day, day) } }.map { it.data }
    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(10_000, condition)
    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)
    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
    private fun tapIcon(description: String) = compose.onNodeWithContentDescription(description).performScrollTo().performClick()

    private val history = (1L..6L).flatMap { listOf(oats(it, "07:50"), milk(it, "07:52"), chicken(it, "12:30"), rice(it, "12:31"), bar(it, "16:10")) }
    private val lunch = listOf(chicken(0, "12:00"), rice(0, "12:00"))

    @Test
    fun oneTapLogsAPlannedMealAndUndoPutsItBack() {
        show(history + oats(0, "07:50"), lunch + bar(0, "19:00"))
        waitFor("After the rest of your plan")
        // Only what was eaten counts: 227 of 2,800.
        waitFor("227 / 2,800 kcal")
        waitFor("1,741 kcal left")
        picture("plan-today")
        tap("Log all now")
        waitUntil { eaten().size == 3 }
        assertEquals(listOf(now.toOffsetDateTime(), now.toOffsetDateTime()), eaten().drop(1).map { it.at })
        assertEquals(listOf("Protein bar"), planned().map { it.name })
        waitFor("849 / 2,800 kcal")
        waitFor("Logged 2 foods")
        picture("plan-today-logged")

        compose.onNodeWithText("Undo").performClick()
        waitUntil { planned().size == 3 }
        assertEquals(1, eaten().size)
        assertEquals((lunch + bar(0, "19:00")).toSet(), planned().toSet())
    }

    @Test
    fun aRecipeChangedJustOnceCanBePlannedWithoutCountingAsEaten() {
        fun part(name: String, calories: Long) = Ingredient(name, null, "custom", 1.0, "1 pack", Ingredient.Measure.SERVINGS, 1.0, 1.0, Nutrients(calories, 0, 0, 0, 0))
        val id = runBlocking { store.edit { add(RECIPE, Recipe("Noodle soup", listOf(part("Stock", 100_000), part("Cheese", 300_000)), null, 1.0)) } }
        show(start = LogFood("recipe-$id", Slot(tomorrow, 12)))
        waitFor("Change it just this once")
        tap("Change it just this once")
        waitFor("Your saved recipe stays the same.")
        tapIcon("Leave out Cheese")
        compose.onNodeWithText("Use this time").performClick()
        waitFor("Noodle soup (no Cheese)")
        compose.onNodeWithContentDescription("Plan").performClick()
        waitUntil { planned(tomorrow).size == 1 }
        assertEquals(listOf<Any?>("Noodle soup (no Cheese)", 100_000L, null), planned(tomorrow).single().let { listOf(it.name, it.energyCal, it.foodId) })
        assertEquals(0, eaten(tomorrow).size + eaten().size)
    }

    @Test
    fun oneFoodOfAMealCanBeLoggedAndAForgottenMealKeepsItsTime() {
        now = time("15:00")
        show(planned = lunch)
        waitFor("Log all at 12 PM")
        tapIcon("Log White rice, cooked")
        waitUntil { eaten().size == 1 }
        assertEquals(rice(0, "12:00"), eaten().single())
        waitFor("Log at 12 PM")
        tap("Log at 12 PM")
        waitUntil { eaten().size == 2 && planned().isEmpty() }
        compose.waitForIdle()
        compose.onNodeWithText("After the rest of your plan").assertDoesNotExist()
    }

    @Test
    fun tomorrowIsPlannedFromUsualMeals() {
        show(history)
        waitFor("Plan ahead")
        compose.onNodeWithContentDescription("Day after").performClick()
        waitFor("Your usual meals")
        waitFor("Nothing planned yet.")
        picture("plan-tomorrow-empty")
        tapIcon("Add your usual 12 PM meal")
        waitUntil { planned(tomorrow).size == 2 }
        assertEquals(listOf(chicken(-1, "12:30"), rice(-1, "12:31")), planned(tomorrow))
        waitFor("622 / 2,800 kcal")
        waitFor("2,178 kcal left")
        picture("plan-tomorrow")
        assertEquals("nothing is logged for a day ahead", emptyList<FoodEntry>(), eaten(tomorrow))
        compose.onNodeWithText("Log all now").assertDoesNotExist()
    }

    @Test
    fun foodAddedToADayAheadIsPlannedAndCanBeChangedAndRemoved() {
        show(history)
        compose.onNodeWithContentDescription("Day after").performClick()
        waitFor("Your usual meals")
        compose.onNodeWithText("Plan food").performClick()
        waitFor("Plan for")
        compose.onNodeWithContentDescription("Time: 7 AM").assertExists()
        waitFor("Usual foods")
        picture("plan-add")
        compose.onNodeWithText("Protein bar").performScrollTo().performClick()
        waitFor("How much?")
        compose.onNodeWithContentDescription("2").performClick()
        compose.onNodeWithContentDescription("Plan").performClick()
        waitUntil { planned(tomorrow).size == 1 }
        assertEquals(420_000L to 7, planned(tomorrow).single().let { it.energyCal to it.at.hour })
        waitFor("Usual foods")
        compose.onNodeWithText("Done").performClick()
        waitFor("7 AM, planned")

        tap("Protein bar")
        waitFor("Remove from plan")
        picture("plan-change")
        compose.onNodeWithContentDescription("Day: Tomorrow").performClick()
        compose.onNodeWithText("Mon, Apr 7").performClick()
        compose.onNodeWithContentDescription("Save").performClick()
        waitUntil { planned(TODAY.plusDays(2)).size == 1 }
        waitFor("Nothing planned yet.")
        compose.onNodeWithContentDescription("Day after").performScrollTo().performClick()
        waitFor("7 AM, planned")
        tapIcon("Remove 7 AM from the plan")
        waitUntil { planned(TODAY.plusDays(2)).isEmpty() }
        assertEquals("nothing was ever logged", history.size, runBlocking { store.read { all(FOOD_ENTRY) } }.size)
    }

    /** 175 g of protein is the target, and 62.6 g is planned already. */
    @Test
    fun fillingADayAheadCountsWhatIsPlanned() {
        show(planned = listOf(chicken(-1, "12:00"), rice(-1, "12:00")))
        val food = runBlocking { FoodLibrary.of(RuntimeEnvironment.getApplication()).search("chicken breast").first { it.name == "Chicken breast, skinless, roasted" } }
        compose.runOnUiThread { Screens.open(LogFood(food.id, Slot(tomorrow, 18, plan = true))) }
        waitFor("Fill what's left tomorrow")
        compose.onNodeWithText("Protein · ", substring = true).performScrollTo().performClick()
        waitFor("Protein: 112.4 g left.")
    }

    @Test
    fun laterTodayIsPlannedNotLogged() {
        show()
        waitFor("Plan ahead")
        tap("Later today")
        waitFor("Plan for")
        compose.onNodeWithContentDescription("Time: 12 PM").assertExists()
        compose.onNodeWithText("Quick add").performClick()
        waitFor("Name (optional)")
        "500".forEach { compose.onNodeWithContentDescription("$it").performClick() }
        compose.onNodeWithContentDescription("Plan").performClick()
        waitUntil { planned().size == 1 }
        assertEquals(emptyList<FoodEntry>(), eaten())
        assertEquals(12, planned().single().at.hour)
    }

    @Test
    fun choosingTomorrowWhileLoggingPlansIt() {
        show(history)
        compose.onNodeWithText("Add food").performClick()
        waitFor("Log to")
        compose.onNodeWithContentDescription("Day: Today").performClick()
        compose.onNodeWithText("Tomorrow").performClick()
        waitFor("Plan for")
        waitFor("Usual foods")
        tapIcon("Add Rolled oats")
        waitUntil { planned(tomorrow).size == 1 }
        assertEquals(emptyList<FoodEntry>(), eaten(tomorrow))
    }

    private fun saveWeek(suffix: String) {
        show(history, listOf(chicken(-1, "19:00"), rice(-1, "19:00")), start = WeekPlan)
        waitFor("Fill 6 empty days with your usual meals")
        tap("Fill 6 empty days with your usual meals")
        waitUntil { planned(TODAY.plusDays(7)).size == 5 }
        assertEquals("a day with a plan is left alone", 2, planned(tomorrow).size)
        waitFor("Planned your usual meals for 6 days")
        waitFor("1,558 kcal left")
        picture("plan-week-$suffix")
    }

    @Test
    fun aWholeWeekIsFilledAndUndoneInOneTap() {
        saveWeek("light")
        compose.onNodeWithText("Undo").performClick()
        waitUntil { planned(TODAY.plusDays(7)).isEmpty() }
        assertEquals(2, planned(tomorrow).size)
        tap("Tomorrow")
        waitFor("7 PM, planned")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Next 7 days")
    }

    @Test
    @Config(qualifiers = "+night")
    fun weekInTheDark() = saveWeek("dark")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        show(history + oats(0, "07:50"), lunch)
        waitFor("After the rest of your plan")
        tap("Log all now")
        waitUntil { eaten().size == 3 }
        compose.onNodeWithText("Undo").performClick()
        waitUntil { planned().size == 2 }
        waitFor("Log all now")
        picture("plan-today-large-text")
    }

    @Test
    fun aPlannedMealIsCopiedToSeveralDays() {
        show(planned = lunch)
        waitFor("12 PM, planned")
        tapIcon("Copy the plan for 12 PM to other days")
        waitFor("Copy to which days?")
        compose.onNodeWithText("Tomorrow").performClick()
        compose.onNodeWithText("Tue, Apr 8").performClick()
        compose.onNode(isDialog()).saveScreenshot("plan-copy")
        compose.onNodeWithText("Copy").performClick()
        waitUntil { planned(TODAY.plusDays(3)).size == 2 }
        assertEquals(setOf(chicken(-1, "12:00"), rice(-1, "12:00")), planned(tomorrow).toSet())
        assertEquals(2, planned().size)
        waitFor("Copied 2 foods to 2 days")
    }

    @Test
    fun aChangedRecipeChangesThePlanToo() {
        fun soup(calories: Long) = Recipe(
            "Made-up soup", listOf(Ingredient("Made-up stock", null, "custom", 1.0, "1 pot", Ingredient.Measure.SERVINGS, 1.0, 1.0, Nutrients(calories, 0, 0, 0, 0))), null, 2.0,
        )
        val id = runBlocking { store.edit { add(RECIPE, soup(400_000)) } }
        val dinner = oats(0, "11:00").copy(name = "Made-up soup", brand = null, source = "recipe", amount = 1.0, unit = "1 serving", weightMg = null, energyCal = 200_000, foodId = "recipe-$id")
        show(planned = listOf(dinner))
        waitFor("2,600 kcal left")
        runBlocking { store.edit { change(RECIPE, id, soup(600_000)) } }
        waitFor("2,500 kcal left")
        tap("Log now")
        waitUntil { eaten().size == 1 }
        assertEquals(300_000L, eaten().single().energyCal)
    }

    @Test
    fun aPlanThatWasNotFollowedStaysOutOfTheLog() {
        show(planned = listOf(rice(1, "19:00")))
        compose.onNodeWithContentDescription("Day before").performClick()
        waitFor("7 PM, planned but not logged")
        waitFor("Nothing logged yet.")
        picture("plan-yesterday")
        tap("Log at 7 PM")
        waitUntil { eaten(TODAY.minusDays(1)).size == 1 }
        assertEquals(rice(1, "19:00"), eaten(TODAY.minusDays(1)).single())
    }

    @Test
    fun aHiddenPlanIsGoneFromTheScreensAndKept() {
        show(listOf(oats(0, "07:50")), lunch, visibility = FeatureVisibility(setOf(PLAN_PART.id)))
        waitFor("227 / 2,800 kcal")
        compose.waitForIdle()
        for (text in listOf("Plan ahead", "12 PM, planned", "After the rest of your plan")) compose.onNodeWithText(text).assertDoesNotExist()
        compose.onNodeWithContentDescription("Day after").performClick()
        compose.onNodeWithText("Add food").assertExists()
        assertEquals(lunch.toSet(), planned().toSet())
    }

    @Test
    fun claudeIsToldWhatIsOnlyPlanned() {
        show(listOf(oats(0, "07:50")), lunch)
        val text = askAbout(runBlocking { store.read { dayLog(TODAY) } }, TODAY, targetsShown = true)
        assertEquals(true, "Calories: 227 / 2,800 kcal" in text.substringBefore("Planned, not eaten:"))
        assertEquals(true, "Calories: 849 / 2,800 kcal" in text.substringAfter("With the plan / daily target:"))
        val plan = askAboutPlan(runBlocking { store.read { planDays(TODAY, tomorrow) } }, targetsShown = true)
        assertEquals(true, "None of the planned food has been eaten yet." in plan && plan.endsWith("Sun, Apr 6, 2031\nNothing planned yet."))
    }

    @Test
    fun aDayAheadCanSaveForABigDayAndSaysSo() {
        runBlocking { store.edit { set(TARGET_SHIFT, TargetShift(tomorrow, 700_000)); set(TARGET_SHIFT, TargetShift(TODAY, -150_000)) } }
        show()
        waitFor("150 kcal less than usual, for a big day")
        waitFor("/ 2,650 kcal")
        compose.onNodeWithContentDescription("Day after").performClick()
        waitFor("Big day: 700 kcal more than usual")
        waitFor("/ 3,500 kcal")
        picture("plan-big-day")
        compose.onNodeWithContentDescription("Day after").performClick()
        waitFor("Save calories for this day")
        tap("Save calories for this day")
        // The page itself goes by the real clock, so TargetsTest looks at the rest of it.
        waitFor("Save for a big day")
    }
}
