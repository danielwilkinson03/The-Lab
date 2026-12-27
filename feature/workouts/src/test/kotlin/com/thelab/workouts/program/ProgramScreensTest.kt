package com.thelab.workouts.program

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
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
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.Navigator
import com.thelab.core.data.ACTIVE_PROGRAM
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Goal
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Preferences
import com.thelab.core.data.Program
import com.thelab.core.data.Progression
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.Targets
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.activeProgram
import com.thelab.core.data.follow
import com.thelab.core.data.nutrientsFor
import com.thelab.core.data.programs
import com.thelab.core.data.saveProgram
import com.thelab.core.data.startPhase
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.ProgramInfo
import com.thelab.workouts.Programs
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import com.thelab.workouts.library.LibraryExercise
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** Taps through the real screens, opened the way the app does. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class ProgramScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.now()
    private var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome))
    private val restoration = StateRestorationTester(compose)

    @Before
    fun useKilograms() {
        runBlocking { store.edit { set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY)) } }
    }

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
        restoration.setContent {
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

    /** For what stays in view at the bottom, which can't be scrolled to. */
    private fun tapBottom(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text).onLast().performClick()
        compose.waitForIdle()
    }

    private fun keys(vararg keys: String) = keys.forEach { compose.onNodeWithContentDescription(it).performClick() }

    /** The page's title can show a moment before its form does. */
    private fun rename(name: String) {
        val box = hasText("Name") and hasSetTextAction()
        compose.waitUntil(10_000) { compose.onAllNodes(box).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(box).performTextReplacement(name)
    }

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun back() {
        compose.onNodeWithContentDescription("Back").performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun addExercise(search: String, name: String) {
        waitFor("Exercise, muscle or equipment")
        compose.onNode(hasContentDescription("Search exercises")).performTextReplacement(search)
        waitFor(name)
        compose.onAllNodesWithText(name).onLast().performScrollTo().performClick()
        waitFor("Added: $name")
    }

    private fun saved() = runBlocking { store.read { programs(today) } }.map { it.data }

    private val bench = Exercise("Barbell bench press", Muscle.CHEST, listOf(Muscle.FRONT_DELTS, Muscle.TRICEPS), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    private val row = Exercise("Seated cable row", Muscle.UPPER_BACK, listOf(Muscle.LATS), Equipment.CABLE, Tracking.WEIGHT_REPS)
    private val squat = Exercise("Barbell squat", Muscle.QUADS, listOf(Muscle.GLUTES), Equipment.BARBELL, Tracking.WEIGHT_REPS)

    private fun example(order: Program.Order = Program.Order.NEXT_IN_LINE) = Program(
        today, "example-program", "Upper lower", order,
        listOf(
            Routine(
                "routine-upper", "Upper",
                listOf(
                    PlannedExercise("planned-bench", "std-barbell-bench-press", bench, listOf(PlannedSet(repsMin = 5, repsMax = 5, rirTenths = 10)) + List(3) { PlannedSet(repsMin = 8, repsMax = 12, rirTenths = 20) }, superset = 1, restS = 180),
                    PlannedExercise("planned-row", "std-seated-cable-row", row, listOf(PlannedSet(repsMin = 10, repsMax = 15), PlannedSet(SetType.DROP)), superset = 1, note = "Slow on the way back"),
                ),
                weekdays = if (order == Program.Order.WEEKDAYS) listOf(today.dayOfWeek) else emptyList(),
            ),
            Routine("routine-lower", "Lower", listOf(PlannedExercise("planned-squat", "std-barbell-squat", squat, List(3) { PlannedSet(repsMin = 5, percentTenths = 825) }))),
        ),
    )

    private fun log(program: Program, follow: Boolean = true) = runBlocking {
        store.edit {
            saveProgram(program, today)
            if (follow) follow(program.programId, today)
        }
    }

    @Test
    fun aProgramCanBeWrittenFromNothing() {
        show()
        // Until the card knows that there are no programs, it opens the list of them.
        waitFor("Write it the way you train")
        tap("Your program")
        waitFor("New program")
        picture("program-new")
        rename("Winter block")
        tap("Add a workout")
        waitFor("Workout A")
        rename("Push")
        tapBottom("Add exercises")
        addExercise("bench press", "Barbell bench press")
        addExercise("lat raise", "Dumbbell lateral raise")
        picture("program-add-exercises")
        tapBottom("Done")
        waitFor("3 × 8–12")
        tap("Barbell bench press")
        tap("3 × 8–12")
        waitFor("Each set")
        tap("Sets")
        keys("4", "Next", "6", "Next", "1", "0", "Next", "2")
        waitFor("4 × 6–10 · 2 in reserve")
        picture("program-sets-typing")
        keys("Done")
        tap("Follow with a drop set")
        waitFor("Then a drop set")
        picture("program-sets")
        back()
        waitFor("4 × 6–10 · 2 in reserve + drop set")
        tap("In turns with Dumbbell lateral raise")
        tap("Rest between sets")
        keys("9", "0")
        picture("program-exercise")
        back()
        waitFor("Superset with Dumbbell lateral raise")
        picture("program-workout")
        back()
        // Android can close the app at any time, and gives back what was kept.
        restoration.emulateSavedInstanceStateRestore()
        waitFor("Push")
        picture("program-one-workout")
        tapBottom("Save")
        waitFor("Next: Push")
        picture("program-card")

        val program = saved().single()
        assertEquals("Winter block", program.name)
        val exercises = program.routines.single().exercises
        assertEquals(listOf("std-barbell-bench-press" to 1, "std-dumbbell-lateral-raise" to 1), exercises.map { it.exerciseId to it.superset })
        assertEquals(List(4) { listOf(PlannedSet(repsMin = 6, repsMax = 10, rirTenths = 20), PlannedSet(SetType.DROP)) }.flatten(), exercises.first().sets)
        assertEquals(90L, exercises.first().restS)
        assertEquals("the first one is followed right away", program.programId, runBlocking { store.read { all(ACTIVE_PROGRAM) } }.single().data.programId)
    }

    @Test
    fun percentagesAndTopSetsFit() {
        log(example())
        show(EditProgram("example-program"))
        tap("Upper")
        tap("Barbell bench press")
        tap("1 × 5 · 1 in reserve")
        waitFor("Each set")
        tap("At least")
        tap("% of max")
        tap("Of your max")
        keys("8", "5")
        waitFor("1 × 5 or more · 85% · 1 in reserve")
        picture("program-sets-percent")
        // The form's own back arrow also keeps the number that is being typed.
        back()
        tap("Add different sets")
        waitFor("Each set")
        tap("Weight")
        back()
        waitFor("4 × 8–12 · 2 in reserve")
        back()
        back()
        tapBottom("Save")
        compose.waitUntil(10_000) { screens.size == 1 }
        val sets = saved().single().routines.first().exercises.first().sets
        assertEquals(PlannedSet(repsMin = 5, percentTenths = 850, rirTenths = 10), sets.first())
        assertEquals(5, sets.size)
    }

    @Test
    fun anExerciseCanHaveItsOwnRuleInAProgram() {
        log(example())
        show(EditProgram("example-program"))
        tap("Upper")
        tap("Barbell bench press")
        tap("Use a different rule here")
        // Quick taps: each one goes on from the one before.
        tap("Weight each time")
        tap("1.25 kg")
        waitFor("add weight as soon as")
        picture("program-rule")
        back()
        back()
        tapBottom("Save")
        compose.waitUntil(10_000) { screens.size == 1 }
        val exercise = saved().single().routines.first().exercises.first()
        assertEquals(Progression(Progression.Method.WEIGHT, stepG = 1_250), exercise.progression)
        assertEquals(null, exercise.swapped(LibraryExercise("example-row", squat, LibraryExercise.Origin.APP)).progression)
    }

    @Test
    fun changingAProgramLeavesPastWorkoutsAlone() {
        val program = example()
        log(program)
        val at = today.atTime(LocalTime.NOON).atOffset(ZoneOffset.UTC)
        val planned = program.routines.first().exercises.first()
        val done = Workout(
            today.minusDays(1), at.minusDays(1), at.minusDays(1).plusHours(1), "Upper", program.programId, "routine-upper", null, null,
            listOf(WorkoutExercise("exercise-1", planned.id, planned.exerciseId, bench, null, null, null, listOf(WorkoutSet("set-00001", SetType.WORKING, planned.sets.first(), at.minusDays(1), 100_000, 5, null, null, null)))),
        )
        val id = runBlocking { store.edit { add(WORKOUT, done) } }
        val before = runBlocking { store.read { get(WORKOUT, id) } }
        show()
        waitFor("Next: Lower")
        tap("Upper lower")
        tapBottom("Change it")
        tap("Upper")
        tap("Remove this workout")
        waitFor("Undo: bring back Upper")
        tapBottom("Save")
        waitFor("You're following this one.")
        assertEquals(listOf("Lower"), saved().single().routines.map { it.name })
        assertEquals("what the plan was is still there", 2, runBlocking { store.read { all(PROGRAM) } }.size)
        assertEquals(before, runBlocking { store.read { get(WORKOUT, id) } })
    }

    @Test
    fun whatWasTakenOutComesBackWithUndo() {
        log(example())
        show(EditProgram("example-program"))
        tap("Upper")
        tap("Seated cable row")
        tap("Remove from this workout")
        tap("Undo: bring back Seated cable row")
        waitFor("Superset with Barbell bench press")
        tap("Change the order")
        compose.onNodeWithContentDescription("Move Seated cable row up").performScrollTo().performClick()
        waitFor("Superset with")
        picture("program-reorder")
        back()
        tap("Upper")
        tap("Remove this workout")
        tap("Undo: bring back Upper")
        tapBottom("Save")
        compose.waitUntil(10_000) { screens.size == 1 }
        assertEquals(listOf("planned-row", "planned-bench"), saved().single().routines.first().exercises.map { it.id })
    }

    @Test
    fun fixedDaysCanTakeTurnsByWeek() {
        log(example())
        show(EditProgram("example-program"))
        tap("Fixed days")
        tap("Lower")
        tap("Fri")
        tap("Mon")
        back()
        waitFor("Mon, Fri")
        tap("Add a second week")
        waitFor("This week is")
        tap("Week 2")
        picture("program-weeks")
        tapBottom("Save")
        compose.waitUntil(10_000) { screens.size == 1 }
        val program = saved().single()
        assertEquals(Program.Order.WEEKDAYS to 2, program.order to program.cycleWeeks)
        assertEquals(listOf(1, 1, 2, 2), program.routines.map { it.week })
        assertEquals(listOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), program.routines[3].weekdays)
        screens = screens + ProgramInfo("example-program")
        waitFor("This is week 2.")
        picture("program-info-weeks")
    }

    @Test
    fun leavingAsksFirstOnlyWhenSomethingChanged() {
        log(example())
        show(EditProgram("example-program"))
        waitFor("Change program")
        back()
        compose.waitUntil(10_000) { screens.size == 1 }
        screens = screens + EditProgram("example-program")
        waitFor("Change program")
        rename("Other")
        back()
        waitFor("Leave without saving?")
        compose.onNodeWithText("Leave").performClick()
        compose.waitUntil(10_000) { screens.size == 1 }
        assertEquals("Upper lower", saved().single().name)
    }

    @Test
    fun aChangeMadeElsewhereIsNotOverwrittenByMistake() {
        log(example())
        show(EditProgram("example-program"))
        waitFor("Change program")
        rename("Mine")
        runBlocking { store.edit { changePlanned("example-program", "planned-squat", today) { it.copy(restS = 200) } } }
        tapBottom("Save")
        waitFor("changed somewhere else")
        assertEquals("Upper lower", saved().single().name)
        tapBottom("Save")
        compose.waitUntil(10_000) { screens.size == 1 }
        assertEquals("Mine", saved().single().name)
    }

    /** A button that keeps an old copy of the form would save a program without the latest changes. */
    @Test
    fun saveAlwaysTakesTheLastChange() {
        log(example())
        show(EditProgram("example-program"))
        waitFor("Change program")
        rename("First")
        rename("Second")
        tap("Change the order")
        compose.onNodeWithContentDescription("Move Lower up").performScrollTo().performClick()
        rename("Third")
        tap("Fixed days")
        tapBottom("Save")
        compose.waitUntil(10_000) { screens.size == 1 }
        val program = saved().single()
        assertEquals("Third" to Program.Order.WEEKDAYS, program.name to program.order)
        assertEquals(listOf("Lower", "Upper"), program.routines.map { it.name })
    }

    @Test
    fun aNameIsNeeded() {
        log(example())
        show(EditProgram())
        waitFor("New program")
        tapBottom("Save")
        waitFor("Give the program a name first.")
    }

    @Test
    fun switchingPuttingAwayAndCopying() {
        log(example())
        log(example().copy(programId = "example-cut", name = "Summer cut"), follow = false)
        show(Programs)
        waitFor("You're following this one")
        picture("programs")
        tap("Summer cut")
        tapBottom("Follow this program")
        waitFor("You're following this one.")
        picture("program-info")
        tap("Put it away")
        waitFor("Workouts you did with it stay in your history.")
        back()
        waitFor("Put away")
        tap("Summer cut")
        tapBottom("Bring it back")
        waitFor("You're following this one.")
        tap("Make a copy")
        waitFor("Summer cut copy")
        tapBottom("Save")
        compose.waitUntil(10_000) { saved().size == 3 }
        val (original, copy) = saved().filter { "cut" in it.name }.sortedBy { it.name.length }
        assertEquals(original.routines.map { it.name }, copy.routines.map { it.name })
        assertEquals("following stays as it was", "example-cut", runBlocking { store.read { all(ACTIVE_PROGRAM) } }.last().data.programId)
    }

    @Test
    @Config(qualifiers = "+night")
    fun dark() {
        log(example())
        show(ProgramInfo("example-program"))
        waitFor("No max for Barbell squat")
        picture("program-info-dark")
    }

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        log(example())
        show(EditProgram("example-program"))
        tap("Upper")
        waitFor("Superset with")
        tap("Barbell bench press")
        tap("3 × 8–12 · 2 in reserve")
        waitFor("Each set")
        picture("program-sets-large-text")
    }

    @Test
    fun aSwitchPlannedWithABlockIsExplainedAndStaysPlanned() {
        val june = LocalDate.of(today.year + 1, 6, 1)
        runBlocking {
            store.edit {
                for (name in listOf("bulk", "cut", "other")) saveProgram(Program(today, "example-$name", "Example $name", Program.Order.NEXT_IN_LINE, emptyList()), today)
                follow("example-bulk", today)
                startPhase(Goal(june, Goal.Phase.CUT, -400, null), Targets(june, nutrientsFor(2_100_000, 160, 70), null, null), today, "example-cut")
            }
        }
        show(ProgramInfo("example-bulk"))
        waitFor("On Jun 1, ${june.year}, when your cut starts, you'll switch to Example cut.")
        compose.onNode(isRoot()).saveScreenshot("program-planned-switch")
        compose.runOnIdle { screens = listOf(WorkoutsHome, ProgramInfo("example-cut")) }
        waitFor("when your cut starts, you'll follow this one.")
        compose.runOnIdle { screens = listOf(WorkoutsHome, ProgramInfo("example-other")) }
        waitFor("Follow this program")
        compose.onNodeWithText("Follow this program").performClick()
        waitFor("You're following this one.")
        assertEquals("example-other", runBlocking { store.read { activeProgram(today) } }!!.data.programId)
        assertEquals("example-cut", runBlocking { store.read { activeProgram(june) } }!!.data.programId)
    }

    @Test
    fun claudeCanBeAskedToBuildOne() {
        val request = askForProgram(example(), WeightUnit.LB)
        assertTrue(request, "suggest it with the connector of The Lab" in request)
        assertFalse("notes stay on the phone", "note" in request.lowercase())
        assertTrue("I don't follow a program now." in askForProgram(null, WeightUnit.LB))
        log(example())
        show(Programs)
        tap("Build one with Claude")
        waitFor("nothing changes until you approve it")
        waitFor("Build a training program with me.")
        picture("programs-build-with-claude")
    }

    @Test
    fun theFirstProgramCanBeBuiltWithClaude() {
        show(EditProgram())
        waitFor("Build it with Claude")
        picture("program-first")
    }

    @Test
    fun cardioIsPlannedInMinutesAndMiles() {
        show()
        waitFor("Write it the way you train")
        tap("Your program")
        waitFor("New program")
        tap("Add a workout")
        waitFor("Workout A")
        tapBottom("Add exercises")
        addExercise("treadmill run", "Treadmill run")
        tapBottom("Done")
        waitFor("Treadmill run")
        tap("Treadmill run")
        tap("1 set")
        tap("Time")
        keys("2", "0")
        tap("Incline")
        keys("1")
        waitFor("20:00 · 1% incline")
        picture("program-cardio")
        back()
        back()
        back()
        tapBottom("Save")
        waitFor("Next: Workout A")
        assertEquals(listOf(PlannedSet(seconds = 1_200, inclineTenths = 10)), saved().single().routines.single().exercises.single().sets)
    }
}
