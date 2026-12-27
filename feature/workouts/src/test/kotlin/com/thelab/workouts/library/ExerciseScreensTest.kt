package com.thelab.workouts.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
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
import androidx.compose.ui.test.performTextInput
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.Navigator
import com.thelab.core.data.EXERCISE
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.Tracking
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Taps through the real screens, opened the way the app does. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class ExerciseScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome))

    private fun show(vararg opened: NavKey) {
        screens = listOf(WorkoutsHome) + opened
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
            val holder = rememberSaveableStateHolder()
            LabTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    holder.SaveableStateProvider(screens.size) { entries(screens.last()).Content() }
                }
            }
        }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text).onFirst().performScrollTo().performClick()
    }

    private fun tapLowest(text: String) = compose.onAllNodesWithText(text).onLast().performScrollTo().performClick()

    private fun typeIn(box: String, text: String) = compose.onNode(hasContentDescription(box)).performTextInput(text)

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun lookAround(suffix: String) {
        show()
        picture("workouts-home-$suffix")
        tap("Exercises")
        waitFor("Common exercises first")
        picture("exercises-$suffix")
        typeIn("Search exercises", "lat raise")
        waitFor("Dumbbell lateral raise")
        picture("exercises-search-$suffix")
        tap("Dumbbell lateral raise")
        waitFor("Side delts · also front delts, traps")
        picture("exercise-$suffix")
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
    fun anExerciseThatIsMissingCanBeMadeAndIsThenFound() {
        show()
        tap("Exercises")
        waitFor("Common exercises first")
        typeIn("Search exercises", "Garage press")
        tap("Make your own exercise")
        waitFor("New exercise")
        compose.onNodeWithText("Save").performClick()
        waitFor("Pick the main muscle first.")
        tap("Other equipment")
        tap("Chest")
        tapLowest("Triceps")
        picture("exercise-new")
        compose.onNodeWithText("Save").performClick()
        waitFor("Chest · other equipment · yours")
        picture("exercises-own")
        val saved = runBlocking { store.read { all(EXERCISE) } }.single()
        assertEquals(Exercise("Garage press", Muscle.CHEST, listOf(Muscle.TRICEPS), Equipment.OTHER, Tracking.WEIGHT_REPS), saved.data)

        compose.onAllNodesWithText("Garage press").onLast().performClick()
        tap("Delete this exercise")
        waitFor("Exercise deleted")
        picture("exercise-deleted")
        tap("Undo")
        waitFor("Delete this exercise")
        assertEquals(saved.data, runBlocking { store.read { get(EXERCISE, saved.id) } }?.data)
    }

    @Test
    fun aNameCannotBeUsedTwice() {
        show()
        tap("Exercises")
        waitFor("Common exercises first")
        typeIn("Search exercises", "deadlift")
        tap("Make your own exercise")
        waitFor("New exercise")
        compose.onNodeWithText("Save").performClick()
        waitFor("There is already an exercise with that name.")
    }

    @Test
    fun anExerciseOfTheAppCanBeChangedAndPutBack() {
        show(ExerciseInfo("std-deadlift"))
        tap("Change this exercise")
        waitFor("Change exercise")
        tap("Lower back")
        compose.onNodeWithText("Save").performClick()
        waitFor("Go back to the original")
        waitFor("Lower back · also")
        tap("Go back to the original")
        waitFor("Glutes · also")
        tap("Undo: bring back your version")
        waitFor("Lower back · also")
        val saved = runBlocking { store.read { all(EXERCISE) } }.single()
        assertEquals("std-deadlift" to Muscle.LOWER_BACK, saved.id to saved.data.mainMuscle)
        assertEquals("a newer version can't be undone by mistake", 0, compose.onAllNodesWithText("Undo", substring = true).fetchSemanticsNodes().size)
        assertEquals("a muscle is never listed twice", false, Muscle.LOWER_BACK in saved.data.otherMuscles)
    }

    @Test
    fun savingWithoutAChangeKeepsTheAppsVersion() {
        show(ExerciseInfo("std-deadlift"))
        tap("Change this exercise")
        waitFor("Change exercise")
        compose.onNodeWithText("Save").performClick()
        waitFor("Glutes · also")
        assertEquals(emptyList<Any>(), runBlocking { store.read { all(EXERCISE) } })
    }

    @Test
    fun puttingOneBackNeverMakesTwoWithTheSameName() {
        val lift = Exercise("Conventional pull", Muscle.GLUTES, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
        runBlocking {
            store.edit {
                set(EXERCISE, "std-deadlift", lift)
                set(EXERCISE, "made-up-own-1", lift.copy(name = "Deadlift"))
            }
        }
        show(ExerciseInfo("std-deadlift"))
        tap("Go back to the original")
        waitFor("Another exercise is called “Deadlift” now.")
        assertEquals(2, runBlocking { store.read { all(EXERCISE) } }.size)
    }

    @Test
    fun aNoteIsKept() {
        show(ExerciseInfo("std-leg-press"))
        waitFor("Such as: seat on 4")
        compose.onNodeWithText("Such as: seat on 4", substring = true).performTextInput("Seat on 6")
        tap("Save note")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Save note")).fetchSemanticsNodes().isEmpty() }
        assertEquals("Seat on 6", runBlocking { store.read { get(EXERCISE_SETTINGS, "std-leg-press") } }?.data?.note)
        compose.onNodeWithText("Seat on 6").assertIsDisplayed()
    }

    @Test
    fun theClearButtonAndFiltersWork() {
        show()
        tap("Exercises")
        waitFor("Common exercises first")
        typeIn("Search exercises", "zzz")
        waitFor("No exercise matches")
        compose.onNodeWithContentDescription("Clear").performClick()
        tap("Back")
        tap("Cable")
        waitFor("Seated cable row")
        picture("exercises-filtered")
        tap("Back")
        tap("Cable")
        waitFor("Common exercises first")
    }

    @Test
    fun anOwnCardioExerciseCanBeMade() {
        show()
        tap("Exercises")
        waitFor("Common exercises first")
        tap("Cardio")
        waitFor("Treadmill run")
        typeIn("Search exercises", "Example class")
        tap("Make your own exercise")
        waitFor("New exercise")
        tap("Bodyweight")
        tap("Quads")
        picture("exercise-new-cardio")
        compose.onNodeWithText("Save").performClick()
        waitFor("Cardio · bodyweight · yours")
        val saved = runBlocking { store.read { all(EXERCISE) } }.single().data
        assertEquals(Exercise("Example class", Muscle.QUADS, emptyList(), Equipment.BODYWEIGHT, Tracking.DISTANCE_TIME, cardio = true), saved)
    }
}
