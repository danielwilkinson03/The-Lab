package com.thelab.workouts.adjust

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.thelab.core.data.AutoMode
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.Routine
import com.thelab.core.data.SetGoal
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.saveSetGoals
import com.thelab.core.data.setGoals
import com.thelab.core.data.setMode
import com.thelab.core.data.weekStart
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.ProgramInfo
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import com.thelab.workouts.history.WeeklySets
import com.thelab.workouts.program.EditProgram
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.ROW
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.anExercise
import com.thelab.workouts.session.followProgram
import com.thelab.workouts.session.now
import com.thelab.workouts.session.planned
import com.thelab.workouts.setgoals.SET_GOALS_PART
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class AdjustSetsScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.now()
    private var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome))
    private val squat = Exercise("Squat", Muscle.QUADS, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    private val fullBody = Routine(
        "routine-full", "Full body",
        listOf("bench" to BENCH, "row" to ROW, "squat" to squat).map { (id, exercise) -> planned(id, exercise, List(5) { EIGHT_TO_TWELVE }) },
    )

    /** Three weeks in which rows go up, squats go down and the bench stands still. */
    private fun weeks() = runBlocking {
        val back = listOf(Muscle.LATS, Muscle.UPPER_BACK, Muscle.TRAPS, Muscle.LOWER_BACK)
        store.edit {
            followProgram(today.minusDays(60), fullBody)
            saveSetGoals(listOf(SetGoal(back, 5), SetGoal(listOf(Muscle.CHEST), 5), SetGoal(listOf(Muscle.QUADS), 5)), null, today.minusDays(60))
            for (n in 0..2) {
                // The middle of the week, so that it is always last week, on whichever day this runs.
                val at = now().with(today.weekStart(WeekStart.MONDAY).minusDays(5L + 7 * (2 - n)))
                fun lift(id: String, exercise: Exercise, reps: Long) =
                    anExercise(id, exercise, *Array(5) { aSet("$id$it", 60_000, reps, at, plan = EIGHT_TO_TWELVE).copy(rirTenths = 20) }, planId = "plan-$id-00")
                add(WORKOUT, aWorkout(lift("bench", BENCH, 9), lift("row", ROW, 9L + n), lift("squat", squat, 11L - n), at = at, endedAt = at.plusHours(1), routineId = "routine-full"))
            }
        }
    }

    private fun show(visibility: FeatureVisibility = FeatureVisibility()) {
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
            CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
                LabTheme { Surface(color = MaterialTheme.colorScheme.background) { entries(screens.last()).Content() } }
            }
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(text: String) = compose.waitUntil(10_000) { shows(text) }
    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)
    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodes(hasText(text)).onLast().performScrollTo().performClick()
    }
    private fun goTo(screen: NavKey) = compose.runOnIdle { screens = listOf(WorkoutsHome, screen) }
    private fun goals() = runBlocking { store.read { setGoals(today) } }!!.goals.map { it.sets }

    private fun lookAround(suffix: String) {
        weeks()
        show()
        waitFor("Sets for this week")
        waitFor("6 sets, up 1")
        waitFor("4 sets, down 1")
        assertFalse("only what changes is on the card", shows("no change"))
        picture("adjust-sets-card-$suffix")
        tap("Sets for this week")
        waitFor("5 sets, no change")
        waitFor("One set more of Cable row in Full body.")
        picture("adjust-sets-page-$suffix")
        compose.onAllNodes(hasText("Use")).onLast().performClick()
        waitFor("This week is settled")
        assertEquals(listOf(6, 5, 4), goals())
        picture("adjust-sets-done-$suffix")
        goTo(ProgramInfo("program-1"))
        waitFor("1 set more a week for now, by the app")
        picture("adjust-sets-program-$suffix")
        goTo(EditProgram("program-1"))
        waitFor("Sets a week for each muscle")
        waitFor("6 of 6 sets")
        goTo(AdjustSetsInfo)
        tap("Undo")
        waitFor("Undone.")
        assertEquals(listOf(5, 5, 5), goals())
    }

    @Test
    fun light() = lookAround("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = lookAround("dark")

    @Test
    fun oneTapOnTheCardAndUndo() {
        weeks()
        show()
        tap("Use")
        waitFor("Your sets changed")
        picture("adjust-sets-changed")
        tap("Undo")
        compose.waitUntil(10_000) { !shows("Your sets changed") }
        assertFalse("not asked again this week", shows("Sets for this week"))
    }

    @Test
    fun notThisWeekKeepsQuiet() {
        weeks()
        show()
        tap("Sets for this week")
        waitFor("Not this week")
        compose.onAllNodes(hasText("Not this week")).onLast().performClick()
        waitFor("This week is settled")
        compose.runOnIdle { screens = listOf(WorkoutsHome) }
        waitFor("Example program")
        assertFalse(shows("Sets for this week"))
        assertEquals(listOf(5, 5, 5), goals())
    }

    @Test
    fun withDoItTheChangeIsAlreadyThere() {
        weeks()
        runBlocking { store.edit { setMode(ADJUST_SETS, AutoMode.DO_IT) } }
        show()
        waitFor("Your sets changed")
        assertEquals(listOf(6, 5, 4), goals())
    }

    @Test
    fun offOrHiddenItSaysNothing() {
        weeks()
        runBlocking { store.edit { setMode(ADJUST_SETS, AutoMode.OFF) } }
        show()
        waitFor("Example program")
        assertFalse(shows("Sets for this week"))
        goTo(AdjustSetsInfo)
        waitFor("This is off.")
    }

    @Test
    fun hiddenWithTheGoalsItChangesNothingByItself() {
        weeks()
        runBlocking { store.edit { setMode(ADJUST_SETS, AutoMode.DO_IT) } }
        show(FeatureVisibility(setOf(SET_GOALS_PART.id)))
        waitFor("Example program")
        compose.waitForIdle()
        assertFalse(shows("sets changed"))
        assertEquals(listOf(5, 5, 5), goals())
    }

    @Test
    fun theWeeklySetsPageLeadsThere() {
        weeks()
        show()
        goTo(WeeklySets)
        tap("Sets that adjust themselves")
        waitFor("How it works")
    }
}
