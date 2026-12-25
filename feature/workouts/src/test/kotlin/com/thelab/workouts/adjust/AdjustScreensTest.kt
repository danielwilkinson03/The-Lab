package com.thelab.workouts.adjust

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.Navigator
import com.thelab.core.data.AutoMode
import com.thelab.core.data.LabStore
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.PastChange
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.setMode
import com.thelab.core.data.undoAutomatic
import com.thelab.core.data.workoutInProgress
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.PUSH
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.anExercise
import com.thelab.workouts.session.followProgram
import com.thelab.workouts.session.now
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
import java.time.LocalDate

/** Logs sets that are well off the plan, and looks at what happens to the sets left. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class AdjustScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome))
    private val today = LocalDate.now()

    /** Starts the made-up program, with three sets of 8 to 12 at 80 kg first. */
    private fun start(mode: AutoMode? = null) {
        runBlocking {
            val at = now().minusDays(3)
            store.edit {
                followProgram(today.minusDays(30))
                mode?.let { setMode(SETS_LEFT, it) }
                val bench = anExercise("bench", BENCH, *Array(3) { aSet("b$it", 80_000, 9, at, plan = EIGHT_TO_TWELVE) }, planId = "plan-bench-00")
                add(WORKOUT, aWorkout(bench, at = at, endedAt = at.plusHours(1)))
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
                Surface(color = MaterialTheme.colorScheme.background) { holder.SaveableStateProvider(screens.size) { entries(screens.last()).Content() } }
            }
        }
        tap("Start Upper A")
        waitFor("Log 80 kg × 10")
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(text: String) = compose.waitUntil(10_000) { shows(text) }

    private fun tap(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText(text)).onLast().performClick()
    }

    private fun press(vararg buttons: String) = buttons.forEach { button ->
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription(button)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasContentDescription(button)).onFirst().performClick()
    }

    /** Types the reps of a set of the bench press and logs it. */
    private fun log(set: Int, planned: Int, vararg keys: String) = press("Reps of set $set: $planned reps", *keys, "Log")

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)
    private fun current(): Workout = runBlocking { store.read { workoutInProgress() } }!!.data
    private fun weights() = current().exercises[0].sets.map { it.weightG!! / 1000.0 }
    private fun waitForWeights(vararg weights: Double) = try {
        compose.waitUntil(10_000) { weights() == weights.toList() }
    } catch (_: Throwable) {
        assertEquals(weights.toList(), weights())
    }

    private fun changes(): List<PastChange> = runBlocking { store.read { automaticChanges(today, 10, SETS_LEFT) } }

    private fun lookAround(suffix: String) {
        start()
        log(1, 10, "6")
        waitFor("Now 72.5 kg instead of 80 kg")
        picture("adjusted-$suffix")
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
    fun theSetsLeftChangeByThemselvesAndTheProgramStays() {
        start()
        val program = runBlocking { store.read { all(PROGRAM) } }
        log(1, 10, "6")
        waitForWeights(80.0, 72.5, 72.5)
        waitFor("You did 6 reps, and your plan is 8 to 12.")
        assertEquals("Bench press: 72.5 kg instead of 80 kg for the sets left", changes().single().data.title)
        assertTrue(changes().single().data.byItself)
        assertEquals(program, runBlocking { store.read { all(PROGRAM) } })
        // The next one goes as planned, so there is nothing left to say.
        waitFor("Log 72.5 kg × 8")
        tap("Log 72.5 kg × 8")
        waitFor("2 of 7 sets done")
        waitForWeights(80.0, 72.5, 72.5)
        assertFalse(shows("instead of 80 kg"))
    }

    @Test
    fun undoTakesBackTheSetAndWhatItChanged() {
        start()
        log(1, 10, "6")
        waitForWeights(80.0, 72.5, 72.5)
        tap("Undo")
        waitForWeights(80.0, 80.0, 80.0)
        assertTrue(current().exercises[0].sets.none { it.doneAt != null })
        assertNotNull("listed as undone", changes().single().data.undoneAt)
        // Another try is judged again.
        waitFor("Log 80 kg × 10")
        log(1, 10, "6")
        waitForWeights(80.0, 72.5, 72.5)
    }

    @Test
    fun keepingTheWeightLastsForTheWholeExercise() {
        start()
        log(1, 10, "6")
        waitFor("Now 72.5 kg instead of 80 kg")
        tap("Keep 80 kg")
        waitForWeights(80.0, 80.0, 80.0)
        assertNotNull(changes().single().data.undoneAt)
        waitFor("Kept 80 kg")
        assertEquals("the set stays logged", 6L, current().exercises[0].sets[0].reps)
        tap("Undo")
        waitForWeights(80.0, 72.5, 72.5)
        tap("Keep 80 kg")
        waitForWeights(80.0, 80.0, 80.0)
        log(2, 10, "5")
        waitFor("2 of 7 sets done")
        waitForWeights(80.0, 80.0, 80.0)
    }

    @Test
    fun repsInReserveTypedAfterwardsCount() {
        start()
        log(1, 10, "6")
        waitForWeights(80.0, 72.5, 72.5)
        // With four left, 6 reps is like the 8 with two left that were planned.
        tap("4")
        waitForWeights(80.0, 80.0, 80.0)
        assertFalse(shows("instead of"))
        assertNotNull(changes().single().data.undoneAt)
    }

    @Test
    fun repsInReserveAsPlannedChangeNothing() {
        start()
        log(1, 10, "6")
        waitForWeights(80.0, 72.5, 72.5)
        tap("2")
        compose.waitUntil(10_000) { current().exercises[0].sets[0].rirTenths == 20L }
        waitForWeights(80.0, 72.5, 72.5)
        assertEquals(1, changes().size)
        waitFor("Now 72.5 kg instead of 80 kg")
        tap("Keep 80 kg")
        waitForWeights(80.0, 80.0, 80.0)
    }

    @Test
    fun takingBackTheSetTakesBackTheChange() {
        start()
        log(1, 10, "6")
        waitForWeights(80.0, 72.5, 72.5)
        log(2, 8, "4")
        waitForWeights(80.0, 72.5, 60.0)
        press("Take back set 2 of Bench press")
        waitForWeights(80.0, 72.5, 72.5)
        assertEquals("only the second change is undone", listOf(true, false), changes().map { it.data.undoneAt != null })
        press("Take back set 1 of Bench press")
        waitForWeights(80.0, 80.0, 80.0)
    }

    @Test
    fun whatWasUndoneOnTheListIsNotDoneAgain() {
        start()
        log(1, 10, "6")
        waitForWeights(80.0, 72.5, 72.5)
        val change = changes().single().id
        assertTrue(runBlocking { store.edit { undoAutomatic(change, now()) } })
        waitForWeights(80.0, 80.0, 80.0)
        log(2, 10, "5")
        waitFor("2 of 7 sets done")
        waitForWeights(80.0, 80.0, 80.0)
    }

    @Test
    fun asksFirstWhenTheOwnerWantsThat() {
        start(AutoMode.ASK)
        log(1, 10, "1", "5")
        waitFor("Go on with 87.5 kg")
        waitForWeights(80.0, 80.0, 80.0)
        picture("adjust-asks")
        tap("Go on with 87.5 kg")
        waitForWeights(80.0, 87.5, 87.5)
        assertFalse(changes().single().data.byItself)
        waitFor("Now 87.5 kg instead of 80 kg")
        tap("Undo")
        waitForWeights(80.0, 80.0, 80.0)
        waitFor("Go on with 87.5 kg")
        tap("Keep 80 kg")
        compose.waitUntil(10_000) { !shows("Go on with 87.5 kg") }
        waitForWeights(80.0, 80.0, 80.0)
    }

    @Test
    fun offLeavesEverythingAlone() {
        start(AutoMode.OFF)
        log(1, 10, "6")
        waitFor("1 of 7 sets done")
        waitForWeights(80.0, 80.0, 80.0)
        assertFalse(shows("72.5 kg"))
        assertEquals(PUSH.exercises.size, current().exercises.size)
        assertTrue(changes().isEmpty())
    }
}
