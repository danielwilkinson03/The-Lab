package com.thelab.workouts.easier

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.EXERCISE
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.workoutInProgress
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.PUSH
import com.thelab.workouts.session.followProgram
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.anExercise
import com.thelab.workouts.session.now
import com.thelab.workouts.session.planned
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class EasierScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome))
    private val visibility = FeatureVisibility.load(RuntimeEnvironment.getApplication())

    private val curl = Exercise("Dumbbell curl", Muscle.BICEPS, listOf(Muscle.FOREARMS), Equipment.DUMBBELL, Tracking.WEIGHT_REPS)
    private val routine = PUSH.copy(exercises = listOf(BENCH, curl).mapIndexed { i, exercise -> planned("$i-exercise", exercise, List(4) { EIGHT_TO_TWELVE }) })

    /** Two full workouts, and one last time that was made easier. */
    private fun show() {
        runBlocking {
            store.edit {
                set(EXERCISE, "made-up-bench-press", BENCH)
                followProgram(LocalDate.now().minusDays(30), routine)
                for ((daysAgo, kilos) in listOf(9L to 57_500L, 6L to 60_000L, 3L to 55_000L)) {
                    val at = now().minusDays(daysAgo)
                    val sets = List(4) { aSet("p$daysAgo$it", kilos, 12, at.plusMinutes(3L * it), plan = EIGHT_TO_TWELVE) }
                    add(WORKOUT, aWorkout(anExercise("past$daysAgo", BENCH, *sets.toTypedArray(), planId = routine.exercises[0].id), at = at, endedAt = at.plusMinutes(18)).copy(easier = daysAgo == 3L))
                }
            }
        }
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                screens = screens + screen
            }

            override fun back() {
                screens = screens.dropLast(1)
            }

            override fun close(screen: NavKey) {
                if (screens.last() == screen) back()
            }
        }
        val entries = entryProvider<NavKey> { with(WorkoutsFeature) { screens(navigator) } }
        compose.setContent {
            val holder = rememberSaveableStateHolder()
            LabTheme {
                CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        holder.SaveableStateProvider(screens.size) { entries(screens.last()).Content() }
                    }
                }
            }
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(text: String) = compose.waitUntil(10_000) { shows(text) }
    private fun tap(text: String, scroll: Boolean = false) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText(text)).onLast().let { if (scroll) it.performScrollTo() else it }.performClick()
    }

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)
    private fun current(): Workout? = runBlocking { store.read { workoutInProgress() } }?.data

    private fun startEasier(suffix: String) {
        show()
        waitFor("Not feeling it")
        picture("easier-start-card-$suffix")
        tap("Not feeling it")
        waitFor("Easier today: 55 kg instead of 62.5 kg.")
        picture("easier-workout-$suffix")
    }

    @Test
    fun light() = startEasier("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = startEasier("dark")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        startEasier("large-text")
    }

    @Test
    fun oneTapStartsAnEasierWorkoutAndTheProgramStays() {
        startEasier("start")
        val workout = current()!!
        assertTrue(workout.easier)
        assertEquals(listOf(3, 3), workout.exercises.map { it.sets.size })
        assertTrue("there is a way back until a set is done", shows("Back to full"))
        tap("Log 55 kg × 11")
        waitFor("1 of 6 sets done")
        compose.waitUntil(10_000) { !shows("Back to full") }
        assertTrue(shows("Easier today"))
        tap("Finish workout", scroll = true)
        waitFor(EASIER_HINT)
        assertFalse("fewer sets aren't offered to keep", shows("Keep for next time?"))
        picture("easier-finish")
        tap("Finish")
        waitFor("done today")
        assertEquals(listOf(routine), runBlocking { store.read { all(PROGRAM) } }.single().data.routines)
        assertTrue(runBlocking { store.read { all(WORKOUT) } }.last().data.easier)
    }

    @Test
    fun goingBackStartsTheWholeWorkout() {
        startEasier("back")
        tap("Back to full")
        compose.waitUntil(10_000) { current()?.easier == false }
        val workout = current()!!
        assertEquals(listOf(4, 4), workout.exercises.map { it.sets.size })
        assertEquals(List(4) { 62_500L }, workout.exercises[0].sets.map { it.weightG })
    }

    @Test
    fun theRestCanBeMadeEasierDuringAWorkoutWithUndo() {
        show()
        tap("Start Upper A")
        tap("Log 62.5 kg × 11")
        waitFor("1 of 8 sets done")
        val before = current()!!
        tap("Not feeling it", scroll = true)
        waitFor("Made the rest easier")
        waitFor("Easier today")
        val easier = current()!!
        assertEquals(before.exercises[0].sets[0], easier.exercises[0].sets[0])
        assertEquals(listOf(62_500L, 55_000L, 55_000L), easier.exercises[0].sets.map { it.weightG })
        picture("easier-during")
        tap("Undo")
        compose.waitUntil(10_000) { current() == before }
        waitFor("Rough day?")
    }

    @Test
    fun itCanBeHidden() {
        visibility.setShown(NOT_FEELING_IT_PART.id, false)
        show()
        waitFor("Short on time")
        assertFalse(shows("Not feeling it"))
        tap("Start Upper A")
        waitFor("min to go")
        assertFalse(shows("Rough day?"))
    }

    @Test
    fun theChartShowsEasierDaysOffTheLine() {
        show()
        waitFor("Not feeling it")
        screens = screens + ExerciseInfo("made-up-bench-press")
        waitFor("Days you made easier are off the line.")
        compose.onNode(hasText("Days you made easier", substring = true)).performScrollTo()
        picture("easier-chart")
    }
}
