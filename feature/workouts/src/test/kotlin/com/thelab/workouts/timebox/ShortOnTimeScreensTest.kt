package com.thelab.workouts.timebox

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
import com.thelab.core.Navigator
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
import com.thelab.workouts.timer.LocalRestClock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class ShortOnTimeScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome))
    private var clock = Instant.now()

    private val curl = Exercise("Dumbbell curl", Muscle.BICEPS, listOf(Muscle.FOREARMS), Equipment.DUMBBELL, Tracking.WEIGHT_REPS)
    private val pushdown = Exercise("Triceps pushdown", Muscle.TRICEPS, emptyList(), Equipment.CABLE, Tracking.WEIGHT_REPS)
    private val raise = Exercise("Lateral raise", Muscle.SIDE_DELTS, listOf(Muscle.TRAPS), Equipment.DUMBBELL, Tracking.WEIGHT_REPS)
    private val routine = PUSH.copy(exercises = listOf(BENCH, curl, pushdown, raise).mapIndexed { i, exercise -> planned("$i-exercise", exercise, List(4) { EIGHT_TO_TWELVE }) })

    /** [past] workouts of the whole bench press, each of 18 minutes. */
    private fun show(past: Int = 0) {
        runBlocking {
            store.edit {
                followProgram(LocalDate.now().minusDays(30), routine)
                repeat(past) { n ->
                    val at = now().minusDays(n + 2L)
                    val sets = List(6) { aSet("p$n$it", 60_000, 10, at.plusMinutes(3L * it)) }
                    add(WORKOUT, aWorkout(anExercise("past$n", BENCH, *sets.toTypedArray()), at = at, endedAt = at.plusMinutes(18)))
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
                CompositionLocalProvider(LocalRestClock provides { clock }) {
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

    private fun startShort(suffix: String) {
        show(past = 3)
        waitFor("Short on time")
        picture("short-start-card-$suffix")
        tap("Short on time")
        waitFor("going by your last 3 workouts")
        tap("30 min")
        waitFor("Take turns")
        picture("short-on-time-$suffix")
        tap("Start Upper A")
        waitFor("and you have 30 min")
        picture("short-workout-$suffix")
    }

    @Test
    fun light() = startShort("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = startShort("dark")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        startShort("large-text")
    }

    @Test
    fun aShortWorkoutLeavesTheProgramAlone() {
        startShort("start")
        val workout = current()!!
        assertTrue(workout.exercises.sumOf { it.sets.size } < 16 || workout.exercises.any { it.superset != null })
        assertEquals("the main lift keeps its sets", 4, workout.exercises[0].sets.size)
        runBlocking { store.edit { change(WORKOUT, workoutInProgress()!!.id, workoutInProgress()!!.data.let { w -> w.copy(exercises = w.exercises.map { e -> e.copy(sets = e.sets.map { it.copy(weightG = 50_000, reps = 10, doneAt = now()) }) }) }) } }
        val sets = workout.exercises.sumOf { it.sets.size }
        waitFor("$sets of $sets sets done")
        tap("Finish workout")
        waitFor("sets in")
        assertFalse("what only saved time isn't offered to keep", shows("Keep for next time?"))
        tap("Finish")
        waitFor("done today")
        val programs = runBlocking { store.read { all(PROGRAM) } }
        assertEquals(listOf(routine), programs.single().data.routines)
    }

    @Test
    fun aShortcutCanBeTurnedDown() {
        show()
        tap("Short on time")
        waitFor("a rough guess until")
        tap("30 min")
        waitFor("Take turns: Dumbbell curl and Triceps pushdown")
        tap("Take turns: Dumbbell curl and Triceps pushdown", scroll = true)
        tap("Start Upper A")
        waitFor("and you have 30 min")
        val (curls, pushdowns) = listOf(curl, pushdown).map { one -> current()!!.exercises.firstOrNull { it.exercise.name == one.name }?.superset }
        assertTrue(curls == null || curls != pushdowns)
    }

    @Test
    fun fallingBehindOffersToCatchUpWithOneTapAndUndo() {
        show()
        tap("Start Upper A")
        waitFor("min to go")
        val planned = current()!!
        tap("Short on time")
        tap("50 min")
        tap("Keep an eye on the time")
        waitFor("and you have 50 min")
        assertFalse(shows("Catch up"))
        clock = clock.plusSeconds(25 * 60)
        compose.mainClock.advanceTimeBy(6_000)
        waitFor("Catch up")
        picture("short-behind")
        tap("Catch up")
        waitFor("Shortened to")
        compose.waitUntil(10_000) { current() != planned }
        assertNotNull(current())
        picture("short-caught-up")
        tap("Undo")
        compose.waitUntil(10_000) { current() == planned }
        tap("Keep everything")
        waitFor("Short on time")
        assertFalse(shows("Catch up"))
        assertEquals(planned, current())
    }
}
