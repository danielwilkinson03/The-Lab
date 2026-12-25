package com.thelab.workouts.session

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
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.Navigator
import com.thelab.core.data.AutoMode
import com.thelab.core.data.Equipment
import com.thelab.core.data.GYM
import com.thelab.core.data.LabStore
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.setMode
import com.thelab.core.data.workoutInProgress
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import com.thelab.workouts.gym.GymInfo
import com.thelab.workouts.gym.GymSize
import com.thelab.workouts.gym.NameGym
import com.thelab.workouts.gym.USUALLY_THERE
import com.thelab.workouts.gym.usualEquipment
import com.thelab.workouts.library.ExerciseLibrary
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

/** Picks another gym in a workout, through the real screens. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class GymSwapScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val library = ExerciseLibrary.of(app)
    private var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome))
    private val names = listOf("barbell-bench-press", "seated-cable-row", "dumbbell-lateral-raise", "triceps-pushdown")

    private fun exercise(name: String) = library.original("std-$name")!!

    /** A program for the usual gym, and a hotel where some of it was done before. */
    private fun prepare(mode: AutoMode? = null) = runBlocking {
        val at = now().minusDays(20)
        store.edit {
            followProgram(LocalDate.now().minusDays(30), PUSH.copy(exercises = names.map { PlannedExercise("plan-$it-00", "std-$it", exercise(it), List(3) { EIGHT_TO_TWELVE }) }))
            val home = add(GYM, usualEquipment("Example gym", WeightUnit.KG))
            val hotel = add(GYM, usualEquipment("Hotel", WeightUnit.KG, GymSize.DUMBBELLS))
            fun did(gym: String, daysLater: Long, vararg done: Pair<String, Long>) = add(
                WORKOUT,
                aWorkout(
                    *done.map { (name, weightG) -> anExercise(name, exercise(name), *Array(3) { aSet("$name$daysLater$it", weightG, 10, at.plusDays(daysLater), plan = EIGHT_TO_TWELVE) }).copy(exerciseId = "std-$name") }.toTypedArray(),
                    at = at.plusDays(daysLater), endedAt = at.plusDays(daysLater).plusHours(1),
                ).copy(gymId = gym),
            )
            did(hotel, 0, "dumbbell-bench-press" to 20_000, "dumbbell-row" to 17_500)
            did(home, 10, "barbell-bench-press" to 80_000, "seated-cable-row" to 60_000, "dumbbell-lateral-raise" to 10_000, "triceps-pushdown" to 25_000)
            mode?.let { setMode(GYM_SWAPS, it) }
        }
    }

    private fun show() {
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
                Surface(color = MaterialTheme.colorScheme.background) {
                    holder.SaveableStateProvider(screens.size) { entries(screens.last()).Content() }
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
    private fun current(): Workout = runBlocking { store.read { workoutInProgress() } }!!.data
    private fun now(workout: Workout) = workout.exercises.map { it.exerciseId.removePrefix("std-") }
    private fun gym(name: String) = runBlocking { store.read { all(GYM) } }.single { it.data.name == name }

    private fun goToTheHotel() {
        show()
        tap("Start Upper A")
        waitFor("Gym: Example gym")
        assertEquals(names, now(current()))
        tap("Gym: Example gym", scroll = true)
        tap("Hotel")
    }

    private fun lookAround(suffix: String) {
        prepare()
        goToTheHotel()
        waitFor("3 exercises swapped for Hotel")
        assertEquals(listOf("dumbbell-bench-press", "dumbbell-row", "dumbbell-lateral-raise"), now(current()).take(3))
        assertEquals("ready to log", listOf(20_000L, 20_000L, 20_000L), current().exercises[0].sets.map { it.weightG })
        assertFalse("nothing left to offer", shows("Better for"))
        picture("gym-swapped-$suffix")
        compose.onNode(hasText("Gym: Hotel")).performScrollTo()
        picture("gym-swapped-top-$suffix")
    }

    @Test
    fun light() = lookAround("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = lookAround("dark")

    @Test
    fun undoGoesBackAndTheFinishPageAsksNothing() {
        prepare()
        goToTheHotel()
        waitFor("3 exercises swapped for Hotel")
        tap("Undo")
        waitFor("Gym: Example gym")
        assertEquals(names, now(current()))
        tap("Gym: Example gym", scroll = true)
        tap("Hotel")
        waitFor("3 exercises swapped for Hotel")
        tap("Log 20 kg × 11")
        waitFor("1 of 12 sets done")
        tap("Finish workout", scroll = true)
        waitFor("1 set in")
        assertFalse("the program stays the same", shows("instead of") || shows("Add "))
        picture("gym-swapped-finish")
    }

    private fun ask(suffix: String) {
        prepare(AutoMode.ASK)
        goToTheHotel()
        waitFor("Better for Hotel")
        assertEquals(names, now(current()))
        compose.onNode(hasText("Better for Hotel")).performScrollTo()
        picture("gym-swap-ask-$suffix")
    }

    @Test
    fun asksFirstWhenTheOwnerWantsThat() {
        ask("light")
        tap("Swap all 3", scroll = true)
        waitFor("3 exercises swapped for Hotel")
        compose.waitUntil(10_000) { !shows("Better for") }
        assertEquals("dumbbell-bench-press", now(current())[0])
    }

    @Test
    fun keepingAllAsItIsEndsTheOffer() {
        RuntimeEnvironment.setFontScale(1.5f)
        ask("large-text")
        tap("Keep as is", scroll = true)
        compose.waitUntil(10_000) { !shows("Better for") }
        assertEquals(names, now(current()))
    }

    @Test
    fun oneMachineCanBeMissing() {
        prepare()
        show()
        tap("Start Upper A")
        waitFor("Gym: Example gym")
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Change Seated cable row")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasContentDescription("Change Seated cable row")).performScrollTo().performClick()
        waitFor("Not at this gym")
        picture("gym-not-here-menu")
        tap("Not at this gym")
        waitFor("instead of Seated cable row")
        val gym = gym("Example gym")
        assertEquals(listOf("std-seated-cable-row"), gym.data.missingExercises)
        compose.runOnIdle { screens = listOf(WorkoutsHome, GymInfo(gym.id)) }
        waitFor("No Seated cable row")
        compose.onNode(hasText("Work out plates here")).performScrollTo()
        picture("gym-also-has")
        tap("Cables", scroll = true)
        compose.waitUntil(10_000) { gym("Example gym").data.lacks == listOf(Equipment.CABLE) }
        tap("Cables", scroll = true)
        tap("No Seated cable row", scroll = true)
        compose.waitUntil(10_000) { gym("Example gym").data.let { it.missingExercises.isEmpty() && it.lacks.isEmpty() } }
    }

    @Test
    fun aHotelGymTakesTwoTapsAndAName() {
        screens = listOf(WorkoutsHome, NameGym())
        show()
        waitFor("What it has")
        compose.onNode(hasSetTextAction()).performTextInput("Hotel")
        tap("Dumbbells only")
        picture("gym-new-dumbbells")
        tap("Save")
        waitFor("Also has")
        val gym = gym("Hotel").data
        assertEquals(USUALLY_THERE, gym.lacks)
        assertTrue(gym.bars.isEmpty() && gym.plates.isEmpty() && gym.dumbbellsG.isNotEmpty())
    }
}
