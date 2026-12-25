package com.thelab.workouts.setgoals

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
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
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Preferences
import com.thelab.core.data.Program
import com.thelab.core.data.Routine
import com.thelab.core.data.SET_GOALS
import com.thelab.core.data.SetGoal
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.newId
import com.thelab.core.data.saveProgram
import com.thelab.core.data.saveSetGoals
import com.thelab.core.data.setGoals
import com.thelab.core.data.weekStart
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import com.thelab.workouts.history.WeeklySets
import com.thelab.workouts.program.EditProgram
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/** Sets goals in the real screens, and compares made-up workouts and a made-up program with them. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class SetGoalsScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.now()
    private val monday = today.weekStart(WeekStart.MONDAY)
    private val back = listOf(Muscle.LATS, Muscle.UPPER_BACK, Muscle.TRAPS, Muscle.LOWER_BACK)

    /** Each with a number of its own, because a page that is opened again starts fresh, like in the app. */
    private var screens by mutableStateOf(listOf<Pair<Int, NavKey>>())
    private var opened = 0
    private val restoration = StateRestorationTester(compose)

    private fun goTo(vararg keys: NavKey) {
        screens = (listOf(WorkoutsHome) + keys).map { opened++ to it }
    }

    private fun show(vararg opened: NavKey, visibility: FeatureVisibility = FeatureVisibility()) {
        goTo(*opened)
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                screens = screens + (this@SetGoalsScreensTest.opened++ to screen)
            }

            override fun back() {
                screens = screens.dropLast(1)
            }
        }
        val entries = entryProvider<NavKey> { with(WorkoutsFeature) { screens(navigator) } }
        restoration.setContent {
            val holder = rememberSaveableStateHolder()
            CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
                LabTheme {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        holder.SaveableStateProvider(screens.last().first) { entries(screens.last().second).Content() }
                    }
                }
            }
        }
    }

    private fun count(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    private fun waitFor(text: String) = compose.waitUntil(10_000) { count(text) > 0 }

    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text).onLast().performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun press(text: String) = compose.onNodeWithText(text).performClick()

    private fun keys(vararg keys: String) = keys.forEach { compose.onNodeWithContentDescription(it).performClick() }

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun exercise(muscle: Muscle, vararg others: Muscle) = Exercise("Example ${muscle.name.lowercase()}", muscle, others.toList(), Equipment.CABLE, Tracking.WEIGHT_REPS)

    private fun workout(day: LocalDate, vararg sets: Pair<Exercise, Int>): Workout {
        val at = day.atTime(18, 0).atOffset(ZoneOffset.UTC)
        return Workout(
            day, at, at.plusHours(1), "Example", null, null, null, null,
            sets.map { (exercise, count) ->
                WorkoutExercise(newId(), null, "example-lift", exercise, null, null, null, List(count) { WorkoutSet(newId(), SetType.WORKING, null, at, 50_000, 10, null, null, null) })
            },
        )
    }

    private fun fill() = runBlocking {
        store.edit {
            set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.MONDAY))
            saveSetGoals(listOf(SetGoal(listOf(Muscle.CHEST), 10), SetGoal(back, 16), SetGoal(listOf(Muscle.SIDE_DELTS), 12)), null, monday.minusDays(7))
            add(WORKOUT, workout(monday.minusDays(5), exercise(Muscle.CHEST) to 10, exercise(Muscle.LATS) to 9))
            add(WORKOUT, workout(monday, exercise(Muscle.CHEST, Muscle.TRICEPS) to 12, exercise(Muscle.LATS, Muscle.BICEPS) to 8, exercise(Muscle.UPPER_BACK, Muscle.SIDE_DELTS) to 6, exercise(Muscle.SIDE_DELTS) to 6, exercise(Muscle.TRICEPS) to 4))
            val plan = { id: String, muscle: Muscle, count: Int -> PlannedExercise("planned-$id", "example-$id", exercise(muscle), List(count) { PlannedSet(repsMin = 8, repsMax = 12) }) }
            saveProgram(
                Program(
                    today, "example-program", "Upper lower", Program.Order.NEXT_IN_LINE,
                    listOf(
                        Routine("routine-upper", "Upper", listOf(plan("press", Muscle.CHEST, 6), plan("row", Muscle.UPPER_BACK, 8), plan("raise", Muscle.SIDE_DELTS, 3))),
                        Routine("routine-lower", "Lower", listOf(plan("squat", Muscle.QUADS, 5))),
                    ),
                ),
                today,
            )
        }
    }

    private fun saved() = runBlocking { store.read { setGoals(today) } }

    private fun lookAround(suffix: String) {
        fill()
        show(WeeklySets)
        waitFor("14 of 16 sets")
        waitFor("2 to go · Lats 8, Upper back 6 · 9 the week before")
        waitFor("6 to go · 6 more as a helper · 0 the week before")
        waitFor("2 over · 10 the week before")
        waitFor("Without a goal")
        picture("set-goals-week-$suffix")
        press("Week before")
        waitFor("Goal reached")
        waitFor("7 short")
        press("Week after")

        tap("Change your goals")
        waitFor("Whole back")
        picture("set-goals-form-$suffix")
        tap("Side delts")
        keys("1", "4")
        picture("set-goals-typing-$suffix")
        press("Save")
        waitFor("6 of 14 sets")

        goTo(EditProgram("example-program"))
        waitFor("Sets a week for each muscle")
        waitFor("Without a goal: Quads 5")
        waitFor("4 short")
        compose.onAllNodesWithText("Change your goals").onFirst().performScrollTo()
        picture("set-goals-program-$suffix")
        tap("Change your goals")
        waitFor("Each workout once")
        tap("4")
        press("Save")
        waitFor("Counted as 4 workouts a week")
        waitFor("12 of 10 sets")
        waitFor("Goal reached")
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
    fun theFirstGoalsCanBeSetAndTakenAwayAgain() {
        show(WeeklySets)
        tap("Set weekly goals")
        waitFor("Whole back")
        tap("Chest")
        keys("1", "0", "Next", "1", "6")
        // Android can close the app at any time, and gives back what was typed.
        restoration.emulateSavedInstanceStateRestore()
        waitFor("Whole back")
        press("Save")
        waitFor("0 of 16 sets")
        assertEquals(listOf(SetGoal(listOf(Muscle.CHEST), 10), SetGoal(back, 16)), saved()!!.goals)
        tap("Change your goals")
        waitFor("Whole back")
        tap("Chest")
        keys("0")
        press("Save")
        waitFor("0 of 16 sets")
        compose.waitUntil(10_000) { saved()!!.goals.size == 1 }
        assertEquals("every change is a version of its own", 2, runBlocking { store.read { all(SET_GOALS) } }.size)
    }

    @Test
    fun leavingAsksFirstAndSavesNothing() {
        show(WeeklySets)
        tap("Set weekly goals")
        waitFor("Whole back")
        tap("Chest")
        keys("8")
        compose.onNodeWithContentDescription("Back").performScrollTo().performClick()
        waitFor("Leave without saving?")
        press("Leave")
        waitFor("Set weekly goals")
        assertEquals(null, saved())
    }

    @Test
    fun hiddenGoalsAreGoneEverywhereButStaySaved() {
        fill()
        show(WeeklySets, visibility = FeatureVisibility(setOf(SET_GOALS_PART.id)))
        waitFor("12 sets")
        assertEquals(0, count(" of 16 sets"))
        assertEquals(0, count("your goals"))
        goTo(EditProgram("example-program"))
        waitFor("Different weeks (optional)")
        assertEquals(0, count("Sets a week for each muscle"))
        assertEquals(3, saved()!!.goals.size)
    }

    @Test
    fun askClaudeSharesTheGoalsOnThePage() {
        fill()
        show(WeeklySets)
        waitFor("14 of 16 sets")
        compose.onNodeWithContentDescription("Ask Claude").performClick()
        waitFor("- Back: 14 of 16 sets, 2 to go · Lats 8, Upper back 6 · 9 the week before")
        waitFor("- Triceps: 4 sets, 12 more as a helper")
    }
}
