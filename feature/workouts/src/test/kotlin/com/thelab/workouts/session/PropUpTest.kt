package com.thelab.workouts.session

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import android.view.View
import com.thelab.core.Background
import com.thelab.core.Navigator
import com.thelab.core.data.Exercise
import com.thelab.core.data.GYM
import com.thelab.core.data.LabStore
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.doneSets
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import com.thelab.workouts.gym.usualEquipment
import com.thelab.workouts.timer.LocalRestClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

/** A made-up workout, done with taps on the screen that stands by the rack. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class PropUpTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private var screens by mutableStateOf(listOf<NavKey>())
    private var clock by mutableStateOf(Instant.now())
    private lateinit var view: View
    private lateinit var id: String

    @After
    fun stopTimer() = Background.stop(app)

    private fun bench(name: String = "Bench press", vararg reps: Long? = arrayOf(8, 8, 6)) =
        anExercise("bench", BENCH.copy(name = name), *reps.mapIndexed { i, it -> aSet("b$i", 102_058, it) }.toTypedArray())

    private fun show(vararg exercises: com.thelab.core.data.WorkoutExercise, from: (String) -> NavKey = ::PropUp) {
        runBlocking {
            store.edit {
                set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.MONDAY))
                val gym = add(GYM, usualEquipment("Example gym", WeightUnit.LB))
                id = add(WORKOUT, aWorkout(*exercises, at = now().minusMinutes(5)).copy(gymId = gym))
            }
        }
        screens = listOf(WorkoutsHome, DoWorkout(id), from(id)).distinct()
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
            view = LocalView.current
            LabTheme {
                CompositionLocalProvider(LocalRestClock provides { clock }) {
                    LabHued(LabHue.ORANGE) { Surface(color = MaterialTheme.colorScheme.background) { entries(screens.last()).Content() } }
                }
            }
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(text: String) {
        compose.waitUntil(10_000) { shows(text) }
        // A tap right after the screen changed counts for nothing.
        compose.mainClock.advanceTimeBy(DOUBLE_TAP + 100)
        compose.waitForIdle()
    }

    /** The middle of the screen, which is all one button. */
    private fun tapAnywhere() {
        compose.onNode(hasClickAction() and hasText("Tap anywhere", substring = true)).performClick()
        compose.waitForIdle()
    }

    private fun tap(text: String) = compose.onNode(hasText(text) and hasClickAction()).performClick()
    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)
    private fun done() = runBlocking { store.read { get(WORKOUT, id) } }!!.data.doneSets.size

    private fun lookAround(suffix: String) {
        show(bench())
        waitFor("225 lb")
        waitFor("2 × 45 per side")
        picture("prop-up-$suffix")
        tapAnywhere()
        waitFor("Next: 225 lb × 8")
        clock = clock.plusSeconds(20)
        waitFor("1:4")
        picture("prop-up-rest-$suffix")
        assertEquals(1, done())
    }

    @Test
    @Config(qualifiers = "+night")
    fun dark() = lookAround("dark")

    @Test
    fun light() = lookAround("light")

    @Test
    @Config(qualifiers = "w952dp-h427dp-land-night-xxhdpi")
    fun onItsSide() = lookAround("on-its-side")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        lookAround("large-text")
    }

    @Test
    fun tapsAloneTakeAWorkoutToItsEnd() {
        show(bench())
        for (set in 1..3) {
            waitFor("Set $set of 3")
            waitFor("Tap anywhere when it's done")
            tapAnywhere()
            compose.waitUntil(10_000) { done() == set }
            if (set == 3) break
            waitFor("Resting")
            tapAnywhere()
        }
        waitFor("All sets are done")
        picture("prop-up-done")
        tapAnywhere()
        assertEquals(listOf(WorkoutsHome, DoWorkout(id), FinishWorkout(id)), screens)
    }

    @Test
    fun anAccidentalTapCanBeUndone() {
        show(bench())
        waitFor("Tap anywhere when it's done")
        tapAnywhere()
        waitFor("Resting")
        tapAnywhere()
        waitFor("Rest ended early")
        waitFor("Set 2 of 3")
        // First the rest comes back, then the set is open again.
        tap("Undo")
        waitFor("Resting")
        // Much later than Undo stays on other pages.
        compose.mainClock.advanceTimeBy(60_000)
        waitFor("Logged 225 lb × 8")
        tap("Undo")
        waitFor("Set 1 of 3")
        assertFalse(shows("Resting"))
        assertEquals(0, done())
    }

    @Test
    fun aDoubleTapDoesOneThing() {
        show(bench())
        waitFor("Tap anywhere when it's done")
        val screen = compose.onNode(hasClickAction() and hasText("Tap anywhere", substring = true))
        compose.mainClock.autoAdvance = false
        screen.performClick()
        // Real time, and on a busy computer each of these frames takes seconds to draw.
        compose.waitUntil(60_000) { compose.mainClock.advanceTimeByFrame(); shows("Resting") }
        screen.performClick()
        repeat(5) { compose.mainClock.advanceTimeByFrame() }
        compose.mainClock.autoAdvance = true
        waitFor("Resting")
        assertEquals(1, done())
    }

    @Test
    fun theRestEndsByItself() {
        show(bench())
        waitFor("Tap anywhere when it's done")
        tapAnywhere()
        waitFor("Resting")
        clock = clock.plusSeconds(200)
        waitFor("Set 2 of 3")
        assertFalse(shows("Resting"))
        assertFalse(shows("Rest ended early"))
    }

    @Test
    fun theScreenStaysOnButNotForAForgottenWorkout() {
        show(bench())
        waitFor("225 lb")
        assertTrue(view.keepScreenOn)
        compose.mainClock.advanceTimeBy(61 * 60_000L)
        compose.waitForIdle()
        assertFalse(view.keepScreenOn)
    }

    @Test
    fun aSetWithoutItsNumbersGoesBackToTypeThem() {
        show(bench(reps = arrayOf(null)))
        waitFor("Tap anywhere to type the numbers")
        tapAnywhere()
        assertEquals(DoWorkout(id), screens.last())
        assertEquals(0, done())
    }

    @Test
    fun aLongNameAndNoPlatesFitToo() {
        val run = Exercise("Made-up incline walk with a very long name", RUN.mainMuscle, emptyList(), RUN.equipment, RUN.tracking, cardio = true)
        show(anExercise("run", run, aSet("r1").copy(seconds = 1_800, distanceCm = 482_803, inclineTenths = 20)))
        waitFor("30:00")
        picture("prop-up-cardio")
    }

    @Test
    fun theWorkoutOpensItAndBackReturns() {
        show(bench(), from = ::DoWorkout)
        waitFor("Prop up the phone")
        picture("workout-with-prop-up")
        tap("Prop up the phone")
        waitFor("Tap anywhere when it's done")
        compose.onNode(hasContentDescription("Back")).assertIsDisplayed().performClick()
        waitFor("Prop up the phone")
    }

    @Test
    fun aDeletedWorkoutClosesIt() {
        show(bench())
        waitFor("Tap anywhere when it's done")
        runBlocking { store.edit { delete(WORKOUT, id) } }
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            screens.last() == DoWorkout(id)
        }
    }
}
