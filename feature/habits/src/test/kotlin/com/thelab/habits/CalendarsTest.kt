package com.thelab.habits

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.*
import com.thelab.core.foodOn
import com.thelab.core.pastWorkout
import com.thelab.core.ui.LabTheme
import com.thelab.core.weighInOn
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
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId

/** Uses the calendars on made-up days. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class CalendarsTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.now()
    private var screen by mutableStateOf<NavKey>(HabitsHome)
    private val links = mutableListOf<String>()
    private lateinit var lastWorkout: String

    private val navigator = object : Navigator {
        override fun open(screen: NavKey) {
            this@CalendarsTest.screen = screen
        }

        override fun openLink(link: String) {
            links += link
        }

        override fun back() = open(HabitsHome)
    }

    private fun edit(block: Editor.() -> Unit) = runBlocking { store.edit(block) }

    private fun LocalDate.at(hour: Int): OffsetDateTime = atTime(LocalTime.of(hour, 0)).atZone(ZoneId.systemDefault()).toOffsetDateTime()

    private fun fill() = edit {
        set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.MONDAY))
        for (n in 0L..400L) {
            val day = today.minusDays(n)
            if (n % 23 != 12L) add(FOOD_ENTRY, FoodEntry(day, day.at(8), "Example oats", null, "quick_add", null, null, null, Nutrients.UNKNOWN.copy(energyCal = 400_000)))
            if (n % 17 == 6L) set(NUTRITION_DAY, NutritionDay(day, NutritionDay.Status.PARTIAL))
            if (n % 5 != 3L) add(WEIGH_IN, WeighIn(day, day.at(7), 80_000))
            if (n % 7 in listOf(1L, 3L, 5L)) {
                val press = Exercise("Example press", Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
                val set = WorkoutSet("set-0001", SetType.WORKING, null, day.at(18), 80_000, 8, null, null, null)
                val record = add(WORKOUT, Workout(day, day.at(18), day.at(19), "Push day", null, null, null, null, listOf(WorkoutExercise("exercise-1", null, "example-press", press, null, null, null, listOf(set)))))
                if (n == 1L) lastWorkout = record
            }
        }
        val everyDay = DayOfWeek.entries.toList()
        saveHabit(Habit(today.minusDays(90), "habit-stretch", "Stretch", everyDay, null, null, false))
        saveHabit(Habit(today.minusDays(40), "habit-water", "Water", everyDay, null, null, false, HabitGoal(8, "glasses")))
        saveHabit(Habit(today.minusDays(40), "habit-weigh", "Weigh in", everyDay, null, AutoTick.WEIGH_IN, false))
        for (n in 1L..90L) if (n % 9 != 4L) setHabitDone("habit-stretch", today.minusDays(n), true)
        for (n in 1L..40L) setHabitAmount("habit-water", today.minusDays(n), if (n % 6 == 2L) 4 else 8)
    }

    private fun show(visibility: FeatureVisibility = FeatureVisibility()) = compose.setContent {
        CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
            LabTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    when (val now = screen) {
                        is Calendars -> CalendarsScreen(now, navigator)
                        is HabitInfo -> HabitInfoScreen(now, navigator)
                        else -> HabitsScreen(navigator)
                    }
                }
            }
        }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForDay(day: LocalDate, state: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription(day.text(today)) and hasStateDescription(state)).fetchSemanticsNodes().isNotEmpty() }

    private fun tapDay(day: LocalDate) = compose.onNodeWithContentDescription(day.text(today)).performScrollTo().performClick()

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun pictures(suffix: String) {
        fill()
        show()
        waitFor("Weigh-ins")
        compose.onNodeWithText("Calendars").performScrollTo()
        picture("calendars-card-$suffix")
        compose.onNodeWithText("Food").performClick()
        waitFor("Tap a day to see")
        picture("calendars-food-$suffix")
        compose.onNodeWithText("Year").performClick()
        waitFor("Tap a month")
        picture("calendars-year-$suffix")
        compose.onNodeWithContentDescription("Year before").performClick()
        waitFor("${today.year - 1}")
        picture("calendars-year-before-$suffix")
        compose.onNodeWithText("Workouts").performClick()
        waitFor("Tap a workout")
        picture("calendars-workouts-$suffix")
        compose.onNodeWithText("Water").performScrollTo().performClick()
        waitFor("Tap a day to type")
        picture("calendars-water-$suffix")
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
    fun aDayOpensWhereItWasLogged() {
        fill()
        screen = Calendars()
        show()
        waitFor("Tap a day to see")
        waitForDay(today.minusDays(6), "Partly logged")
        tapDay(today.minusDays(1))
        compose.onNodeWithText("Weigh-ins").performClick()
        waitForDay(today.minusDays(3), "No weigh-in")
        tapDay(today.minusDays(3))
        compose.onNodeWithText("Workouts").performClick()
        waitForDay(today.minusDays(1), "Worked out")
        tapDay(today.minusDays(1))
        compose.onNode(hasContentDescription(today.minusDays(2).text(today)) and hasClickAction()).assertDoesNotExist()
        assertEquals(listOf(foodOn(today.minusDays(1)), weighInOn(today.minusDays(3)), pastWorkout(lastWorkout)), links)
    }

    @Test
    fun habitsAreTickedAndCountedInTheirCalendar() {
        fill()
        screen = Calendars()
        show()
        waitFor("Stretch")
        compose.onNodeWithText("Weigh in").assertDoesNotExist()
        compose.onNodeWithText("Stretch").performScrollTo().performClick()
        waitForDay(today.minusDays(4), "Missed")
        tapDay(today.minusDays(4))
        waitForDay(today.minusDays(4), "Done")
        compose.onNodeWithText("Water").performScrollTo().performClick()
        waitForDay(today.minusDays(2), "Missed, 4 of 8 glasses")
        tapDay(today.minusDays(2))
        compose.onNodeWithContentDescription("8").performClick()
        compose.onNodeWithText("Save").performClick()
        waitForDay(today.minusDays(2), "Done, 8 of 8 glasses")
    }

    @Test
    fun monthsAndYearsCanBeLookedBackOn() {
        fill()
        screen = Calendars("FOOD")
        show()
        waitFor(YearMonth.from(today).name())
        compose.onNodeWithContentDescription("Month after").assertDoesNotExist()
        val before = YearMonth.from(today).minusMonths(1)
        compose.onNodeWithContentDescription("Month before").performClick()
        waitFor(before.name())
        compose.onNodeWithContentDescription("Month after").performClick()
        waitFor(YearMonth.from(today).name())
        compose.onNodeWithText("Year").performClick()
        compose.onNodeWithContentDescription("Year before").performClick()
        waitFor("Tap a month")
        compose.onNodeWithText("Dec").performScrollTo().performClick()
        waitFor("December ${today.year - 1}")
        waitFor(" of 31 days")
    }

    @Test
    fun hiddenTabsHaveNoCalendar() {
        fill()
        show(FeatureVisibility(setOf("weight")))
        waitFor("Calendars")
        compose.onNodeWithText("Weigh-ins").assertDoesNotExist()
        compose.onNodeWithText("Workouts").performScrollTo()
        compose.onNodeWithText("Food").performClick()
        waitFor("Tap a day to see")
        compose.onNodeWithText("Weigh-ins").assertDoesNotExist()
        // Its habit no longer repeats anything here.
        compose.onNodeWithText("Weigh in").assertExists()
    }

    @Test
    fun theCardCanBeHidden() {
        fill()
        show(FeatureVisibility(setOf("habits.calendars")))
        waitFor("Stretch")
        compose.waitForIdle()
        compose.onNodeWithText("Calendars").assertDoesNotExist()
    }

    @Test
    fun claudeGetsTheNumbersOnThePage() {
        fill()
        val calendar = runBlocking { store.read { foodCalendar(today) } }
        val text = askAbout("Food", calendar, everyDay = true)!!
        val month = YearMonth.from(today)
        assertTrue(text, "- ${month.name()}: ${calendar.countText(month.atDay(1), today, everyDay = true)}" in text.lines())
        assertEquals(12, text.lines().count { " of " in it && it.startsWith("- ") })
    }
}
