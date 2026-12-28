package com.thelab.workouts.missed

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.ACTIVE_PROGRAM
import com.thelab.core.data.ActiveProgram
import com.thelab.core.data.AutoMode
import com.thelab.core.data.LabStore
import com.thelab.core.data.PLANNED_WORKOUT
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.Preferences
import com.thelab.core.data.Program
import com.thelab.core.data.Routine
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.setMode
import com.thelab.core.data.weekStart
import com.thelab.core.data.workoutInProgress
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.WorkoutsHomeScreen
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.PULL_UP
import com.thelab.workouts.session.ROW
import com.thelab.workouts.session.WorkoutTodayCard
import com.thelab.workouts.session.planned
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate

/** The day of the test decides which weekdays there are, so the week starts on the day before today. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class MissedCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.now()
    private val navigator = object : Navigator {
        override fun open(screen: NavKey) = Unit
        override fun back() = Unit
    }

    /** Yesterday's workout was missed. A week can only start on three weekdays, so on most days it has to have started earlier. */
    private fun missed(mode: AutoMode? = null) = runBlocking {
        val startsOn = WeekStart.entries.maxBy { today.toEpochDay() - today.weekStart(it).toEpochDay() }
        store.edit {
            set(PREFERENCES, Preferences(WeightUnit.KG, startsOn))
            val upper = Routine("routine-upper", "Upper A", listOf(planned("bench", BENCH, List(3) { EIGHT_TO_TWELVE }), planned("row", ROW, List(3) { EIGHT_TO_TWELVE })), listOf(today.minusDays(1).dayOfWeek))
            val every = DayOfWeek.entries - today.minusDays(1).dayOfWeek
            val pull = Routine("routine-pulls", "Pull-ups", listOf(planned("pulls", PULL_UP, List(3) { EIGHT_TO_TWELVE })), every)
            addVersion(PROGRAM, Program(today.minusDays(1), "program-1", "Example program", Program.Order.WEEKDAYS, listOf(upper, pull)))
            addVersion(ACTIVE_PROGRAM, ActiveProgram(today.minusDays(1), "program-1"))
            // Leaves only today to make up for it. With more days left, the sets would be spread over them.
            addVersion(ACTIVE_PROGRAM, ActiveProgram(today.plusDays(1), null))
            if (mode != null) setMode(MISSED_WORKOUTS, mode)
        }
    }

    private fun show(onToday: Boolean = false) = compose.setContent {
        LabTheme { Surface(color = MaterialTheme.colorScheme.background) { if (onToday) WorkoutTodayCard(navigator) else WorkoutsHomeScreen(navigator) } }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(text: String) = compose.waitUntil(10_000) { shows(text) }
    private fun tap(text: String) {
        waitFor(text)
        compose.onNode(hasText(text)).performScrollTo().performClick()
    }
    private fun moved() = runBlocking { store.read { all(PLANNED_WORKOUT) } }

    private fun askAndUndo(suffix: String) {
        missed()
        show()
        waitFor("Make up for Upper A")
        waitFor("Pull-ups today, with 3 sets of Bench press and 3 sets of Cable row")
        waitFor("Start Pull-ups")
        compose.onNode(isRoot()).saveScreenshot("missed-ask-$suffix")
        assertEquals("nothing happens before yes", 0, moved().size)
        tap("Rearrange my week")
        waitFor("Your week was rearranged")
        waitFor("Bench press, Cable row")
        compose.onNode(isRoot()).saveScreenshot("missed-done-$suffix")
        assertEquals(1, moved().size)
        tap("Undo")
        compose.waitUntil(10_000) { !shows("Your week was rearranged") }
        assertEquals(0, moved().size)
        assertFalse(shows("Make up for"))
    }

    @Test
    fun light() = askAndUndo("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = askAndUndo("dark")

    @Test
    fun leavingItIsRemembered() {
        missed()
        show()
        tap("Leave it as it is")
        compose.waitUntil(10_000) { !shows("Make up for") }
        assertEquals(today, Declined.of(RuntimeEnvironment.getApplication()).day.value)
        assertEquals(0, moved().size)
    }

    @Test
    fun byItselfItIsDoneOnceAndCanBeStarted() {
        missed(AutoMode.DO_IT)
        show()
        waitFor("Your week was rearranged")
        assertFalse(shows("Rearrange my week"))
        assertEquals(1, moved().size)
        tap("Start Pull-ups")
        compose.waitUntil(10_000) { runBlocking { store.read { workoutInProgress() } } != null }
        val workout = runBlocking { store.read { workoutInProgress() } }!!.data
        assertEquals(moved().single().id, workout.plannedId)
        assertEquals(listOf("Pull-up", "Bench press", "Cable row"), workout.exercises.map { it.exercise.name })
    }

    @Test
    fun offSaysNothing() {
        missed(AutoMode.OFF)
        show()
        waitFor("Start Pull-ups")
        assertFalse(shows("Make up for"))
    }

    @Test
    fun todaySaysSo() {
        missed()
        show(onToday = true)
        waitFor("Upper A can still fit into your week. Tap to see how.")
        compose.onNode(isRoot()).saveScreenshot("missed-today")
    }
}
