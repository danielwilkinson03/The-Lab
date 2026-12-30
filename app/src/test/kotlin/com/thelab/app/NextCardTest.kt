package com.thelab.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.NextStep
import com.thelab.core.data.ACTIVE_PROGRAM
import com.thelab.core.data.ActiveProgram
import com.thelab.core.data.Editor
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.HABIT_CHECK
import com.thelab.core.data.HABIT_COUNT
import com.thelab.core.data.Habit
import com.thelab.core.data.HabitGoal
import com.thelab.core.data.LabStore
import com.thelab.core.data.LifePause
import com.thelab.core.data.Muscle
import com.thelab.core.data.NUTRITION_DAY
import com.thelab.core.data.Nutrients
import com.thelab.core.data.NutritionDay
import com.thelab.core.data.PLANNED_FOOD
import com.thelab.core.data.PLANNED_WORKOUT
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.PlannedWorkout
import com.thelab.core.data.Program
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeighIn
import com.thelab.core.data.saveHabit
import com.thelab.core.data.setHabitReminder
import com.thelab.core.data.startLifePause
import com.thelab.core.ui.LabTheme
import com.thelab.food.FoodFeature
import com.thelab.food.log.LocalNow
import com.thelab.food.plan.PLAN_PART
import com.thelab.habits.HabitsFeature
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.weight.WeightFeature
import com.thelab.workouts.WorkoutsFeature
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The suggestion at the top of Today, with every real feature on made-up data, at a chosen time of today. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class NextCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.now()

    private fun edit(block: Editor.() -> Unit) = runBlocking { store.edit(block) }

    private fun at(day: LocalDate, clock: String) = day.atTime(LocalTime.parse(clock)).atZone(ZoneId.systemDefault()).toOffsetDateTime()

    private fun food(name: String, day: LocalDate, clock: String) =
        FoodEntry(day, at(day, clock), name, null, "made_up", 1.0, "1 bowl", null, Nutrients(260_000, 14_000, 38_000, 6_000, null))

    /** Two weeks of weighing in at 7:05, then oats and milk. */
    private fun Editor.mornings() = (1L..14L).map(today::minusDays).forEach { day ->
        add(WEIGH_IN, WeighIn(day, at(day, "07:05"), 80_000))
        for (name in listOf("Made-up oats", "Made-up milk")) add(FOOD_ENTRY, food(name, day, "07:30"))
    }

    private fun Editor.program(vararg days: DayOfWeek) {
        val row = Exercise("Cable row", Muscle.UPPER_BACK, emptyList(), Equipment.CABLE, Tracking.WEIGHT_REPS)
        val planned = PlannedExercise("plan-0001", "made-up-row", row, List(3) { PlannedSet(SetType.WORKING, 8, 12, null, null, null, null, null) }, null, 60, null)
        val order = if (days.isEmpty()) Program.Order.NEXT_IN_LINE else Program.Order.WEEKDAYS
        addVersion(PROGRAM, Program(today.minusDays(30), "program-0001", "Made-up split", order, listOf(Routine("routine-0001", "Upper A", listOf(planned), days.toList(), null, null)), 1, null, false))
        addVersion(ACTIVE_PROGRAM, ActiveProgram(today.minusDays(30), "program-0001"))
    }

    private fun show(clock: String, visibility: FeatureVisibility = FeatureVisibility()) {
        val now = today.atTime(LocalTime.parse(clock)).atZone(ZoneId.systemDefault())
        compose.setContent {
            CompositionLocalProvider(LocalNow provides { now }, LocalFeatureVisibility provides visibility) {
                LabTheme { LabShell(listOf(FoodFeature, WeightFeature, WorkoutsFeature, HabitsFeature)) }
            }
        }
    }

    private fun isShown(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String) = compose.waitUntil(10_000) { isShown(text) }

    private fun waitUntilSaved(check: () -> Boolean) = compose.waitUntil(10_000) { check() }

    private fun button(text: String) = compose.onNode(hasText(text) and hasClickAction() and !isSelectable())

    /** Only once the app takes taps again after showing another suggestion. */
    private fun tap(text: String) {
        compose.mainClock.advanceTimeBy(600)
        button(text).performClick()
    }

    private fun foods() = runBlocking { store.read { all(FOOD_ENTRY).count { it.data.day == today } } }

    private fun step(id: String, fit: Double, clock: String) = NextStep(id, id, emptyList(), "", fit, LocalTime.parse(clock)) {}

    @Test
    fun theEarliestOfTheLikelyStepsComesFirst() {
        val weighIn = step("weigh-in", 0.7, "07:00")
        val breakfast = step("breakfast", 1.0, "07:30")
        val lateHabit = step("habit", 0.25, "06:00")
        assertEquals("weigh-in", listOf(lateHabit, breakfast, weighIn).next()?.id)
        assertEquals("habit", listOf(lateHabit).next()?.id)
        assertEquals("workout", listOf(breakfast, step("workout", NextStep.UNDER_WAY, "23:00")).next()?.id)
        assertNull(listOf(step("rare", 0.1, "07:00")).next())
        assertNull(emptyList<NextStep>().next())
    }

    private fun morning(suffix: String) {
        edit {
            mornings()
            program()
            saveHabit(Habit(today.minusDays(9), "stretch-1", "Stretch", DayOfWeek.entries.toList(), null))
        }
        show("07:10")
        waitFor("Usually around 7:00 AM")
        compose.onNode(isRoot()).saveScreenshot("next-weigh-in-$suffix")
        tap("Not now")
        waitFor("Your usual breakfast")
        compose.onNode(isRoot()).saveScreenshot("next-breakfast-$suffix")
    }

    @Test
    fun inTheMorningItIsWeighingInAndThenBreakfast() {
        morning("light")
        tap("Log it")
        waitFor("Added 2 foods")
        waitUntilSaved { foods() == 2 }
        compose.waitUntil(10_000) { !isShown("Your usual breakfast") }
        compose.onNode(isRoot()).saveScreenshot("next-breakfast-logged")
        compose.onNode(hasText("Undo")).performClick()
        waitUntilSaved { foods() == 0 }
        waitFor("Your usual breakfast")
    }

    @Test
    @Config(qualifiers = "+night")
    fun itFitsTheDarkLook() = morning("dark")

    @Test
    fun onHoldTheProgramAndHabitsAreNotBroughtUp() {
        edit {
            program()
            saveHabit(Habit(today.minusDays(9), "stretch-1", "Stretch", DayOfWeek.entries.toList(), null))
        }
        show("18:00")
        waitFor("Start Upper A")
        edit { startLifePause(LifePause.Reason.SICK, today) }
        waitFor("On hold while you're sick")
        compose.waitUntil(10_000) { !isShown("Start Upper A") && !isShown("Check off") }
    }

    @Test
    fun weighingInOpensTheNumberPad() {
        edit { mornings() }
        show("07:10")
        waitFor("Usually around 7:00 AM")
        tap("Log weight")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Log weight") and isHeading()).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun aPlannedMealTakesThePlaceOfTheUsualOneAndIsLoggedOnce() {
        edit {
            mornings()
            add(WEIGH_IN, WeighIn(today, at(today, "07:05"), 80_000))
            add(PLANNED_FOOD, food("Made-up pancakes", today, "08:00"))
        }
        show("07:40")
        waitFor("Your plan for 8 AM")
        compose.mainClock.advanceTimeBy(600)
        val log = button("Log it").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnUiThread { repeat(2) { log() } }
        waitFor("Logged Made-up pancakes")
        waitUntilSaved { runBlocking { store.read { all(PLANNED_FOOD) } }.isEmpty() }
        assertEquals(1, foods())
        assertEquals(false, isShown("Your usual breakfast"))
    }

    @Test
    fun nothingToEatIsSuggestedOnAFastOrWithoutThePlan() {
        edit {
            add(PLANNED_FOOD, food("Made-up pancakes", today, "08:00"))
            saveHabit(Habit(today.minusDays(9), "stretch-1", "Stretch", DayOfWeek.entries.toList(), null))
            setHabitReminder("stretch-1", LocalTime.of(7, 45))
        }
        val visibility = FeatureVisibility(setOf(PLAN_PART.id))
        show("08:00", visibility)
        waitFor("Check off")
        assertEquals(false, isShown("Your plan for 8 AM"))
        compose.runOnUiThread { visibility.setShown(PLAN_PART.id, true) }
        tap("Not now")
        waitFor("Your plan for 8 AM")
        edit { set(NUTRITION_DAY, NutritionDay(today, NutritionDay.Status.FASTED)) }
        compose.waitUntil(10_000) { !isShown("Your plan for 8 AM") }
    }

    @Test
    fun aWorkoutStartsWithOneTapAndGoesFirstWhileItIsGoingOn() {
        edit {
            mornings()
            program(*DayOfWeek.entries.toTypedArray())
        }
        show("16:45")
        waitFor("Start Upper A")
        compose.onNode(isRoot()).saveScreenshot("next-workout")
        tap("Start Upper A")
        waitUntilSaved { runBlocking { store.read { all(WORKOUT) } }.size == 1 }
        compose.waitUntil(10_000) { !isShown("Start Upper A") }
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(hasText("Today") and isSelectable()).performClick()
        waitFor("Continue workout")
        waitFor("0 of 3 sets done")
    }

    @Test
    fun aWorkoutPlannedForTodayIsOfferedAllDayAndOneInLineOnlyAroundItsTime() {
        edit { program(today.dayOfWeek) }
        show("10:00")
        waitFor("Start Upper A")
    }

    @Test
    fun aWorkoutPlannedForThisDayGoesBeforeTheProgram() {
        val curl = Exercise("Cable curl", Muscle.BICEPS, emptyList(), Equipment.CABLE, Tracking.WEIGHT_REPS)
        edit {
            program(today.dayOfWeek)
            add(PLANNED_WORKOUT, PlannedWorkout(today, "Made-up arms", null, null, listOf(PlannedExercise("plan-0002", "made-up-curl", curl, List(2) { PlannedSet() }))))
        }
        show("10:00")
        waitFor("Start Made-up arms")
        assertEquals(false, isShown("Start Upper A"))
        tap("Start Made-up arms")
        waitUntilSaved { runBlocking { store.read { all(WORKOUT) } }.singleOrNull()?.data?.name == "Made-up arms" }
    }

    @Test
    fun aWorkoutInLineIsNotOfferedInTheMorning() {
        edit { program() }
        show("10:00")
        waitFor("Next: Upper A")
        compose.waitForIdle()
        assertEquals(false, isShown("Start Upper A"))
        assertEquals(false, isShown("Not now"))
    }

    @Test
    fun habitsAreCheckedOffOneByOneAndCanBeUndone() {
        edit {
            saveHabit(Habit(today.minusDays(9), "stretch-1", "Stretch", DayOfWeek.entries.toList(), null))
            saveHabit(Habit(today.minusDays(9), "water-001", "Water", DayOfWeek.entries.toList(), null, goal = HabitGoal(8, "glasses", 1)))
            setHabitReminder("stretch-1", LocalTime.of(19, 30))
        }
        show("20:00")
        waitFor("Check off")
        compose.mainClock.advanceTimeBy(600)
        // A double tap lands on whatever comes next, which must not count.
        button("Check off").performClick()
        compose.mainClock.autoAdvance = false
        for (look in 1..500) {
            if (isShown("Add 1")) break
            Thread.sleep(10) // The save takes real time, and the screen's clock stands still meanwhile.
            compose.mainClock.advanceTimeByFrame()
        }
        button("Add 1").performClick()
        compose.mainClock.autoAdvance = true
        waitFor("Checked off Stretch")
        compose.onNode(isRoot()).saveScreenshot("next-habit")
        assertEquals(1 to 0, runBlocking { store.read { all(HABIT_CHECK).size to all(HABIT_COUNT).size } })
        tap("Add 1")
        waitFor("Added 1 to Water")
        waitUntilSaved { runBlocking { store.read { all(HABIT_COUNT) } }.singleOrNull()?.data?.amount == 1 }
        compose.onNode(hasText("Undo")).performClick()
        waitUntilSaved { runBlocking { store.read { all(HABIT_COUNT) } }.isEmpty() }
    }

    @Test
    fun itCanBeTurnedOffAndFollowsHiddenTabs() {
        edit {
            mornings()
            program(*DayOfWeek.entries.toTypedArray())
        }
        val visibility = FeatureVisibility(setOf(WeightFeature.id, FoodFeature.id))
        show("07:10", visibility)
        waitFor("Start Upper A")
        compose.runOnUiThread { visibility.setShown(NEXT_PART.id, false) }
        compose.waitForIdle()
        assertEquals(false, isShown("Start Upper A"))
    }
}
