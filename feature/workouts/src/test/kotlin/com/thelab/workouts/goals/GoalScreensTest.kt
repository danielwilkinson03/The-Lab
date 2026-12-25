package com.thelab.workouts.goals

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.LabStore
import com.thelab.core.data.LiftGoal
import com.thelab.core.data.Muscle
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.newId
import com.thelab.core.data.toGrams
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.WorkoutHistory
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset

private const val BENCH = "std-barbell-bench-press"

/** Taps through the real screens with made-up workouts. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class GoalScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.now()
    private val unit = WeightUnit.LB
    private val bench = Exercise("Barbell bench press", Muscle.CHEST, listOf(Muscle.FRONT_DELTS, Muscle.TRICEPS), Equipment.BARBELL, Tracking.WEIGHT_REPS)

    private fun workout(on: LocalDate, load: String, reps: Long): Workout {
        val at = on.atTime(18, 0).atOffset(ZoneOffset.UTC)
        val set = WorkoutSet(newId(), SetType.WORKING, null, at, unit.toGrams(BigDecimal(load)), reps, null, null, null)
        return Workout(on, at, at.plusMinutes(50), "Push A", null, null, null, null, listOf(WorkoutExercise(newId(), null, BENCH, bench, null, null, null, listOf(set))))
    }

    /** Eleven made-up weeks up to today, from about 191 lb to 208 lb, not in a perfectly straight line. */
    private fun saveWorkouts(goal: String? = null) = runBlocking {
        store.edit {
            set(PREFERENCES, Preferences(unit, WeekStart.MONDAY))
            for ((week, load) in listOf("170", "172.5", "170", "175", "175", "177.5", "180", "177.5", "182.5", "182.5", "185").reversed().withIndex()) {
                add(WORKOUT, workout(today.minusWeeks(week.toLong()), load, 5))
            }
            if (goal != null) set(EXERCISE_SETTINGS, BENCH, ExerciseSettings(note = "Made-up note", goal = LiftGoal(unit.toGrams(BigDecimal(goal)), today.minusDays(20))))
        }
    }

    private fun show(vararg opened: NavKey, visibility: FeatureVisibility = FeatureVisibility()) {
        // Numbered, so that a screen that is opened again starts fresh, like in the app.
        var opens = opened.size
        var screens by mutableStateOf(opened.toList().withIndex().toList())
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                screens = screens + IndexedValue(opens++, screen)
            }

            override fun back() {
                screens = screens.dropLast(1)
            }
        }
        val entries = entryProvider<NavKey> { with(WorkoutsFeature) { screens(navigator) } }
        compose.setContent {
            val holder = rememberSaveableStateHolder()
            CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
                LabTheme {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        holder.SaveableStateProvider(screens.last().index) { entries(screens.last().value).Content() }
                    }
                }
            }
        }
    }

    private fun count(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    private fun waitFor(text: String) = compose.waitUntil(10_000) { count(text) > 0 }

    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text).onFirst().performScrollTo().performClick()
    }

    private fun type(keys: String) {
        for (key in keys) compose.onNodeWithContentDescription("$key").performClick()
        compose.onNodeWithContentDescription("Save").performClick()
    }

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun goal() = runBlocking { store.read { get(EXERCISE_SETTINGS, BENCH)?.data } }

    private fun lookAround(suffix: String) {
        saveWorkouts("225")
        show(StrengthGoals)
        waitFor("Barbell bench press: 225 lb")
        waitFor("208.1 lb")
        waitFor("About ")
        picture("goals-$suffix")
        tap("Barbell bench press: 225 lb")
        waitFor("Goal: 225 lb")
        compose.onNodeWithText("Goal: 225 lb").performScrollTo()
        picture("goal-exercise-$suffix")
        compose.onNodeWithContentDescription("with your goal of 225 lb", substring = true).performScrollTo().performTouchInput { click(centerRight) }
        waitFor("Today: 208.1 lb, from 185 lb × 5")
        picture("goal-chart-$suffix")
        tap("Change goal")
        waitFor("Weight to lift once")
        picture("goal-form-$suffix")
    }

    @Test
    fun light() = lookAround("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = lookAround("dark")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        lookAround("large-text")
    }

    @Test
    fun aGoalCanBeAddedFromTheHistory() {
        saveWorkouts()
        show(WorkoutHistory)
        tap("Strength goals")
        waitFor("Pick a lift and the weight you want to lift once")
        compose.onNodeWithText("Add a goal").performClick()
        waitFor("Goal for which exercise?")
        compose.onNodeWithText("Exercise, muscle or equipment").performTextInput("barbell bench press")
        waitFor("Barbell bench press")
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Barbell bench press").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Barbell bench press").onFirst().performScrollTo().performClick()
        waitFor("Heaviest so far")
        type("225")
        waitFor("Barbell bench press: 225 lb")
        assertEquals(LiftGoal(unit.toGrams(BigDecimal("225")), today), goal()?.goal)
    }

    @Test
    fun changingAndRemovingAGoalKeepsTheOtherSettings() {
        saveWorkouts("225")
        val before = goal()!!
        show(ExerciseInfo(BENCH))
        tap("Change goal")
        waitFor("Weight to lift once")
        type("225")
        waitFor("Goal: 225 lb")
        assertEquals("the same goal is still from the same day", before, goal())
        tap("Change goal")
        waitFor("Weight to lift once")
        type("185")
        waitFor("Goal: 185 lb")
        assertEquals(before.copy(goal = LiftGoal(unit.toGrams(BigDecimal("185")), today)), goal())
        waitFor("You lifted 185 lb × 5, today.")
        tap("Set a new goal")
        waitFor("You've lifted this before, today.")
        tap("Remove this goal")
        waitFor("Set a goal")
        assertEquals(before.copy(goal = null), goal())
    }

    @Test
    fun anEmptyOrImpossibleGoalIsNotSaved() {
        runBlocking { store.edit { set(PREFERENCES, Preferences(unit, WeekStart.MONDAY)) } }
        show(EditGoal(BENCH))
        waitFor("Weight to lift once")
        type("")
        waitFor("Type the weight you want to lift first.")
        type("9999")
        waitFor("That is more than the app can save.")
        assertEquals(null, goal())
    }

    @Test
    fun anExerciseWithoutWeightHasNoGoal() {
        show(EditGoal("std-plank"))
        waitFor("Plank isn't tracked that way.")
    }

    @Test
    fun aGoalWithoutHistorySaysWhatIsMissing() {
        runBlocking { store.edit { set(EXERCISE_SETTINGS, BENCH, ExerciseSettings(goal = LiftGoal(100_000, today))) } }
        show(ExerciseInfo(BENCH))
        waitFor("Too early to say")
        waitFor("in 4 different weeks. So far: 0.")
    }

    @Test
    fun hiddenGoalsAreGoneButStaySaved() {
        saveWorkouts("225")
        val before = goal()
        for (part in listOf(GOALS_PART, ESTIMATED_MAX_PART)) assertEquals(1, WorkoutsFeature.parts.count { it.id == part.id })
        show(ExerciseInfo(BENCH), visibility = FeatureVisibility(setOf(GOALS_PART.id)))
        waitFor("Estimated max over time")
        assertEquals(0, count("Goal: "))
        assertEquals(0, compose.onAllNodesWithContentDescription("with your goal", substring = true).fetchSemanticsNodes().size)
        assertEquals(before, goal())
    }

    @Test
    fun goalsNeedTheEstimatedMax() {
        saveWorkouts("225")
        show(WorkoutHistory, visibility = FeatureVisibility(setOf(ESTIMATED_MAX_PART.id)))
        waitFor("Records")
        assertEquals(0, count("Strength goals"))
    }

    @Test
    fun askClaudeSharesWhatIsOnThePage() {
        saveWorkouts("225")
        show(StrengthGoals)
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Ask Claude").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Ask Claude").performClick()
        waitFor("- Estimated max now: 208.1 lb, from 185 lb × 5")
        waitFor("- At this pace: About ")
    }
}
