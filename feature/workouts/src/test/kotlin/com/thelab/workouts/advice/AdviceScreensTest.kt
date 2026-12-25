package com.thelab.workouts.advice

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.Navigator
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Muscle
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.newId
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.LabStore
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.Progression
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.library.changeSettings
import com.thelab.workouts.session.filled
import com.thelab.workouts.session.now
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class AdviceScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private var screens by mutableStateOf(listOf<NavKey>())

    private fun show(unit: WeightUnit = WeightUnit.LB, settings: ExerciseSettings = ExerciseSettings(note = "Made-up note")) {
        runBlocking {
            store.edit {
                set(PREFERENCES, Preferences(unit, WeekStart.MONDAY))
                set(EXERCISE_SETTINGS, "std-deadlift", settings)
            }
        }
        screens = listOf(ExerciseInfo("std-deadlift"))
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                screens = screens + screen
            }

            override fun back() {
                screens = screens.dropLast(1)
            }
        }
        val entries = entryProvider<NavKey> { with(WorkoutsFeature) { screens(navigator) } }
        compose.setContent {
            LabTheme { Surface(color = MaterialTheme.colorScheme.background) { entries(screens.last()).Content() } }
        }
    }

    private fun settings() = runBlocking { store.read { get(EXERCISE_SETTINGS, "std-deadlift") } }?.data

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text).onFirst().performScrollTo().performClick()
    }

    private fun waitUntilSaved(expected: ExerciseSettings) {
        runCatching { compose.waitUntil(10_000) { settings() == expected } }
        assertEquals(expected, settings())
    }

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun lookAround(suffix: String) {
        show()
        waitFor("Adds 5 lb once every set has the most reps")
        picture("next-weight-card-$suffix")
        tap("Change the rule or your max")
        waitFor("When to add weight")
        picture("next-weight-rule-$suffix")
        compose.onNodeWithText("How much to take off").performScrollTo()
        picture("next-weight-rule-end-$suffix")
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
    fun aRuleIsSavedAsItIsTappedAndKeepsTheNote() {
        show(WeightUnit.KG)
        tap("Change the rule or your max")
        tap("Weight each time")
        waitUntilSaved(ExerciseSettings("Made-up note", progression = Progression(Progression.Method.WEIGHT)))
        tap("1.25 kg")
        waitUntilSaved(ExerciseSettings("Made-up note", progression = Progression(Progression.Method.WEIGHT, stepG = 1_250)))
        tap("Never")
        waitUntilSaved(ExerciseSettings("Made-up note", progression = Progression(Progression.Method.WEIGHT, stepG = 1_250, badWorkouts = null)))
        tap("Reps, then weight")
        tap("Usual")
        compose.onAllNodesWithText("3").onLast().performScrollTo().performClick()
        waitUntilSaved(ExerciseSettings("Made-up note"))
    }

    @Test
    fun theMaxCanBeTypedAndTakenAway() {
        show(WeightUnit.KG)
        tap("Change the rule or your max")
        tap("For programs that use a percentage")
        for (key in listOf("1", "4", "2", "Decimal point", "5")) compose.onNodeWithContentDescription(key).performClick()
        picture("next-weight-max")
        compose.onNodeWithContentDescription("Save").performClick()
        waitUntilSaved(ExerciseSettings("Made-up note", maxG = 142_500))
        waitFor("142.5")
        tap("For programs that use a percentage")
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onNodeWithContentDescription("Save").performClick()
        waitUntilSaved(ExerciseSettings("Made-up note"))
    }

    @Test
    fun theWorkoutSaysWhyUntilTheWeightIsChanged() {
        show(WeightUnit.KG)
        val plan = PlannedSet(repsMin = 8, repsMax = 12)
        val deadlift = Exercise("Deadlift", Muscle.GLUTES, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
        val at = now()
        fun sets(done: Boolean) = List(3) { WorkoutSet(newId(), SetType.WORKING, plan, at.minusDays(3).takeIf { done }, 120_000L.takeIf { done }, 12L.takeIf { done }, null, null, null) }
        fun workout(done: Boolean) = Workout(
            at.toLocalDate().minusDays(if (done) 3 else 0), at.minusDays(if (done) 3 else 0), at.minusDays(2).takeIf { done }, "Made-up day", null, null, null, null,
            listOf(WorkoutExercise(newId(), null, "std-deadlift", deadlift, null, null, null, sets(done))),
        )
        val id = runBlocking {
            store.edit {
                add(WORKOUT, workout(done = true))
                val now = workout(done = false)
                add(WORKOUT, now.copy(exercises = now.exercises.map { filled(it, now) }))
            }
        }
        screens = screens + DoWorkout(id)
        waitFor("You did 12 reps on every set, so this is 2.5 kg heavier.")
        waitFor("Log 122.5 kg × 11")
        picture("next-weight-in-workout")
        runBlocking {
            store.edit {
                val now = get(WORKOUT, id)!!.data
                change(WORKOUT, id, now.copy(exercises = now.exercises.map { lift -> lift.copy(sets = lift.sets.map { it.copy(weightG = 100_000) }) }))
            }
        }
        waitFor("Log 100 kg × 11")
        assertEquals(0, compose.onAllNodes(hasText("so this is", substring = true)).fetchSemanticsNodes().size)
    }

    @Test
    fun aMaxAddedDuringTheWorkoutCanBeUsedRightAway() {
        show(WeightUnit.KG)
        val plan = PlannedSet(repsMin = 5, percentTenths = 850)
        val deadlift = Exercise("Deadlift", Muscle.GLUTES, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
        val sets = List(2) { WorkoutSet(newId(), SetType.WORKING, plan, null, null, 5, null, null, null) } +
            WorkoutSet(newId(), SetType.REST_PAUSE, null, null, null, 2, null, null, null) +
            WorkoutSet(newId(), SetType.WORKING, null, null, 60_000, 12, null, null, null)
        val workout = Workout(
            now().toLocalDate(), now(), null, "Made-up day", null, null, null, null,
            listOf(WorkoutExercise(newId(), null, "std-deadlift", deadlift, null, null, null, sets)),
        )
        val id = runBlocking { store.edit { add(WORKOUT, workout) } }
        screens = screens + DoWorkout(id)
        waitFor("Add your max on this exercise's page.")
        runBlocking { store.edit { changeSettings("std-deadlift") { copy(maxG = 142_500) } } }
        waitFor("85% of your max of 142.5 kg")
        picture("next-weight-new-max")
        tap("Use 120 kg")
        waitFor("Log 120 kg × 5")
        val after = runBlocking { store.read { get(WORKOUT, id) } }!!.data.exercises.single().sets
        assertEquals(listOf(120_000L to 5L, 120_000L to 5L, 120_000L to 2L), after.dropLast(1).map { it.weightG to it.reps })
        assertEquals("a set of the owner's own stays", 60_000L to 12L, after.last().let { it.weightG to it.reps })
    }

    @Test
    fun aTypedMaxIsNotLostByMistake() {
        show(WeightUnit.KG)
        tap("Change the rule or your max")
        tap("For programs that use a percentage")
        compose.onNodeWithContentDescription("9").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Leave without saving?")
        compose.onNodeWithText("Keep editing").performClick()
        compose.onNodeWithContentDescription("Save").performClick()
        waitUntilSaved(ExerciseSettings("Made-up note", maxG = 9_000))
    }

    @Test
    fun turningItOffKeepsTheRule() {
        val rule = Progression(goodWorkouts = 2)
        show(settings = ExerciseSettings(progression = rule))
        waitFor("2 workouts in a row")
        tap("Suggest weight and reps")
        waitUntilSaved(ExerciseSettings(suggest = false, progression = rule))
        waitFor("Sets start from what you did last time.")
        picture("next-weight-off")
    }
}
