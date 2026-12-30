package com.thelab.workouts.session

import androidx.compose.ui.test.hasClickAction
import com.thelab.workouts.cardio.PickCardio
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
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.Navigator
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.GYM
import com.thelab.core.data.Gym
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.LabStore
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.doneSets
import com.thelab.core.data.programs
import com.thelab.core.data.workoutInProgress
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.workouts.gym.usualEquipment
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.ProgramInfo
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import com.thelab.core.data.PLANNED_WORKOUT
import com.thelab.core.data.PlannedWorkout
import com.thelab.core.data.oneTimeWorkouts
import com.thelab.core.data.routinesFor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Taps through a whole workout, opened the way the app does. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class WorkoutScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome))
    private val today = LocalDate.now()

    /** The made-up program, done once three days ago. */
    private fun history() = runBlocking {
        val at = now().minusDays(3)
        store.edit {
            followProgram(today.minusDays(30))
            // These tests start from last time's numbers. AdviceScreensTest has the suggestions.
            set(EXERCISE_SETTINGS, "made-up-bench-press", ExerciseSettings(note = "Thumbs on the rings", suggest = false))
            for (id in listOf("made-up-cable-row", "made-up-pull-up")) set(EXERCISE_SETTINGS, id, ExerciseSettings(suggest = false))
            val bench = anExercise("bench", BENCH, aSet("b1", 80_000, 10, at), aSet("b2", 80_000, 9, at), aSet("b3", 80_000, 8, at), planId = "plan-bench-00")
            val row = anExercise("row", ROW, aSet("r1", 60_000, 12, at), aSet("r2", 60_000, 11, at), planId = "plan-row-00")
            val pull = anExercise("pull", PULL_UP, aSet("p1", null, 8, at), aSet("p2", null, 6, at), planId = "plan-pull-00")
            add(WORKOUT, aWorkout(bench, row, pull, at = at, endedAt = at.plusHours(1), routineId = "routine-push").copy(name = "Upper A"))
            add(WORKOUT, aWorkout(anExercise("squat", PLANK, aSet("s1").copy(seconds = 60, doneAt = at)), at = at.plusDays(1), endedAt = at.plusDays(1).plusHours(1), routineId = "routine-legs"))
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

    private fun tap(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText(text)).onLast().performClick()
    }

    private fun scrollAndTap(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText(text)).onLast().performScrollTo().performClick()
    }

    private fun press(vararg buttons: String) = buttons.forEach { button ->
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription(button)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasContentDescription(button)).onFirst().performClick()
    }

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)
    private fun workouts() = runBlocking { store.read { all(WORKOUT) } }.map { it.data }
    private fun current(): Workout = runBlocking { store.read { workoutInProgress() } }!!.data
    private fun done() = current().doneSets.map { (_, set) -> set.weightG to set.reps }

    /** The way in from holding the app's icon. */
    private fun startFromTheIcon() {
        screens = listOf(WorkoutsHome, WorkoutsFeature.screenAt("the-lab:workouts/start")!!)
        show()
    }

    @Test
    fun theIconStartsWhatIsNextAndThenGoesOnWithIt() {
        history()
        startFromTheIcon()
        waitFor("Log 80 kg × 10")
        assertEquals("Upper A", current().name)
        assertEquals(2, screens.size)
        screens = listOf(WorkoutsHome, WorkoutsFeature.screenAt("the-lab:workouts/start")!!)
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            screens.last() is DoWorkout
        }
        assertEquals(3, workouts().size)
    }

    @Test
    fun theIconStartsAWorkoutPlannedForTodayBeforeTheProgram() {
        history()
        planOnce(once("Hotel", today, "routine-push"))
        startFromTheIcon()
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            screens.last() is DoWorkout
        }
        assertEquals("Hotel", current().name)
        assertEquals(3, workouts().size)
    }

    @Test
    fun theIconAsksFirstWhenAWorkoutWasAlreadyDoneToday() {
        history()
        val at = now()
        val done = aWorkout(anExercise("squat", PLANK, aSet("s2").copy(seconds = 60, doneAt = at)), at = at, endedAt = at, routineId = "routine-push")
        runBlocking { store.edit { add(WORKOUT, done) } }
        startFromTheIcon()
        waitFor("Start without a plan")
        assertEquals(3, workouts().size)
        tap("Start without a plan")
        waitFor("Add exercise")
        assertEquals(4, workouts().size)
        assertEquals(2, screens.size)
    }

    private fun lookAround(suffix: String) {
        history()
        show()
        waitFor("Start Upper A")
        picture("workout-start-$suffix")
        tap("Start Upper A")
        waitFor("Log 80 kg × 10")
        picture("workout-$suffix")
        tap("Log 80 kg × 10")
        waitFor("Log 80 kg × 9")
        picture("workout-logged-$suffix")
        press("Weight of set 2: 80 kg")
        waitFor("Bench press, set 2")
        picture("workout-typing-$suffix")
        press("Reps of set 2: 9 reps")
        picture("workout-typing-reps-$suffix")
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

    /** The goal for this screen: a planned set takes one tap, and closing the app loses nothing. */
    @Test
    fun everyPlannedSetTakesOneTapAndIsSavedAtOnce() {
        history()
        show()
        tap("Start Upper A")
        for ((i, set) in listOf("80 kg × 10", "80 kg × 9", "80 kg × 8", "60 kg × 12", "8 reps", "60 kg × 11", "6 reps").withIndex()) {
            tap("Log $set")
            // On screen too, or the next tap could still fall inside the pause below.
            waitFor("${i + 1} of 7 sets done")
            compose.mainClock.advanceTimeBy(1_000) // The button ignores a double tap.
            compose.mainClock.advanceTimeBy(700)
        }
        assertEquals(listOf(80_000L to 10L, 80_000L to 9L, 80_000L to 8L, 60_000L to 12L, 60_000L to 11L, null to 8L, null to 6L), done())

        // What is left when Android closes the app: only what was saved.
        screens = listOf(WorkoutsHome)
        waitFor("7 of 7 sets done")
        tap("Continue workout")
        tap("Finish workout")
        waitFor("7 sets in")
        picture("workout-finish")
        tap("Finish")
        waitFor("Upper A done today: 7 sets")
        picture("workout-done-today")
        assertNotNull(workouts().last().endedAt)
        waitFor("Start Lower A")
    }

    @Test
    fun aDoubleTapLogsOneSet() {
        history()
        show()
        tap("Start Upper A")
        tap("Log 80 kg × 10")
        compose.mainClock.autoAdvance = false
        compose.waitUntil(10_000) { compose.mainClock.advanceTimeByFrame(); shows("Log 80 kg × 9") }
        tap("Log 80 kg × 9")
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(1, done().size)
    }

    @Test
    fun numbersCanBeTypedAndCarryOver() {
        history()
        show()
        tap("Start Upper A")
        press("Weight of set 1: 80 kg", "8", "2", "Decimal point", "5")
        press("Log")
        waitFor("Log 82.5 kg × 9")
        assertEquals(listOf(82_500L to 10L), done())
        tap("Undo")
        waitFor("Log 80 kg × 10")
        assertEquals(emptyList<Any>(), done())
        assertEquals(listOf(80_000L, 80_000L, 80_000L), current().exercises[0].sets.map { it.weightG })
    }

    @Test
    fun aNewWeightReachesTheNextSetWithoutClosingTheNumberPad() {
        history()
        show()
        tap("Start Upper A")
        press("Weight of set 1: 80 kg", "8", "5", "Reps of set 2: 9 reps")
        waitFor("Bench press, set 2")
        compose.waitUntil(10_000) { current().exercises[0].sets.map { it.weightG } == listOf(85_000L, 85_000L, 85_000L) }
        press("Weight of set 2: 85 kg", "Log")
        compose.waitUntil(10_000) { done().size == 1 }
        assertEquals(listOf(85_000L to 9L), done())
    }

    @Test
    fun theTickCountsWhatWasJustTyped() {
        history()
        show()
        tap("Start Upper A")
        press("Weight of set 1: 80 kg", "8", "5", "Log set 1 of Bench press")
        compose.waitUntil(10_000) { done().size == 1 }
        assertEquals(listOf(85_000L to 10L), done())
        waitFor("Log 85 kg × 9")
    }

    @Test
    fun openingTheMenuKeepsWhatWasTyped() {
        history()
        show()
        tap("Start Upper A")
        press("Weight of set 1: 80 kg", "8", "5", "Change Bench press")
        compose.waitUntil(10_000) { current().exercises[0].sets[0].weightG == 85_000L }
        waitFor("Swap for another exercise")
        waitFor("Log 85 kg × 10")
    }

    @Test
    fun lookingAtADemoKeepsWhatWasTyped() {
        val at = now().minusMinutes(5)
        val bench = anExercise("bench", BENCH, aSet("b1").copy(weightG = 80_000, reps = 10)).copy(exerciseId = "std-barbell-bench-press")
        runBlocking {
            store.edit {
                set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY))
                add(WORKOUT, aWorkout(bench, at = at))
            }
        }
        show()
        compose.runOnIdle { screens = screens + DoWorkout(runBlocking { store.read { workoutInProgress() } }!!.id) }
        waitFor("Show me how")
        press("Weight of set 1: 80 kg", "8", "5", "Show me how to do Bench press")
        waitFor("How to do it")
        assertEquals(85_000L, current().exercises[0].sets[0].weightG)
        press("Back")
        waitFor("Log 85 kg × 10")
        picture("workout-show-me-how")
    }

    @Test
    fun aNoteTypedOnTheFinishPageSurvivesGoingBack() {
        history()
        show()
        tap("Start Upper A")
        tap("Log 80 kg × 10")
        compose.waitUntil(10_000) { done().size == 1 }
        scrollAndTap("Finish workout")
        waitFor("Note (optional)")
        compose.onNode(hasText("Note (optional)")).performTextInput("Good day")
        press("Back")
        compose.waitUntil(10_000) { current().note == "Good day" }
        waitFor("1 of 7 sets done")
    }

    @Test
    fun aMistakeCanBeTakenBackOnItsOwnRow() {
        history()
        show()
        tap("Start Upper A")
        press("Log set 2 of Bench press")
        compose.waitUntil(10_000) { done().size == 1 }
        press("Take back set 2 of Bench press")
        compose.waitUntil(10_000) { done().isEmpty() }
    }

    @Test
    fun aWorkoutWithoutAPlanStartsFromNothing() {
        show()
        tap("Start a workout")
        scrollAndTap("Add exercise")
        waitFor("Common exercises first")
        compose.onNode(hasContentDescription("Search exercises")).performTextInput("lat raise")
        waitFor("Dumbbell lateral raise")
        tap("Dumbbell lateral raise")
        tap("Type the numbers")
        press("1", "0", "Log")
        // Reps are still missing, so it asks for those instead.
        press("1", "5", "Log")
        compose.waitUntil(10_000) { done().size == 1 }
        assertEquals(15L, done().single().second)
        waitFor("Finish workout")
        picture("workout-unplanned")
        tap("Add set")
        compose.waitUntil(10_000) { current().exercises.single().sets.size == 2 }
        assertEquals("one more like the last", 15L, current().exercises.single().sets.last().reps)
    }

    @Test
    fun everythingCanBeChangedForTodayOrFromNowOn() {
        history()
        show()
        tap("Start Upper A")
        waitFor("Log 80 kg × 10")
        press("Change Bench press")
        waitFor("Swap for another exercise")
        picture("workout-menu")
        tap("Swap for another exercise")
        waitFor("Swap exercise")
        compose.onNode(hasContentDescription("Search exercises")).performTextInput("dumbbell bench")
        tap("Dumbbell bench press")
        waitFor("Swapped for Dumbbell bench press")
        press("Change Cable row")
        tap("Take out of the superset")
        waitFor("no longer in a superset")
        press("Change Pull-up")
        tap("Remove from this workout")
        waitFor("Removed Pull-up")
        compose.waitUntil(10_000) { current().exercises.size == 2 }
        compose.onNode(hasContentDescription("Log set 1 of Cable row")).performScrollTo().performClick()
        compose.waitUntil(10_000) { done().size == 1 }
        scrollAndTap("Finish workout")
        waitFor("Keep for next time?")
        scrollAndTap("Dumbbell bench press instead of Bench press")
        picture("workout-keep-changes")
        tap("Finish")
        waitFor("Upper A done today: 1 set")

        val program = runBlocking { store.read { programs(today) } }.single().data
        assertEquals(listOf("Dumbbell bench press", "Cable row", "Pull-up"), program.routines[0].exercises.map { it.exercise.name })
        assertEquals("the plan stays the same", List(3) { EIGHT_TO_TWELVE }, program.routines[0].exercises[0].sets)
        assertEquals("past workouts too", "Bench press", workouts().first().exercises[0].exercise.name)
    }

    @Test
    fun whenSomethingIsTakenOneTapFindsAnotherWay() {
        val at = now().minusDays(2)
        runBlocking {
            store.edit {
                followProgram(today.minusDays(30))
                add(GYM, usualEquipment("Example gym", WeightUnit.KG))
                val sets = arrayOf(aSet("d1", 30_000, 10, at), aSet("d2", 30_000, 10, at))
                add(WORKOUT, aWorkout(anExercise("d", BENCH, *sets).copy(exerciseId = "std-dumbbell-bench-press"), at = at, endedAt = at.plusHours(1)))
            }
        }
        show()
        tap("Start Upper A")
        waitFor("Bench press, set 1")
        picture("workout-taken-button")
        press("Bench press is taken")
        waitFor("Cable row first. Bench press comes after.")
        assertEquals(listOf("Cable row", "Pull-up", "Bench press"), current().exercises.map { it.exercise.name })
        tap("Undo")
        compose.waitUntil(10_000) { current().exercises[0].exercise.name == "Bench press" }

        compose.mainClock.advanceTimeBy(1_000)
        press("Bench press is taken")
        waitFor("Dumbbell bench press instead of Bench press")
        val swapped = current().exercises[0]
        assertEquals("plan-bench-00", swapped.planId)
        assertEquals("ready to log", listOf(true, true, true), swapped.sets.map { it.weightG != null && it.reps != null })
        picture("workout-taken-swapped")

        press("Change Dumbbell bench press")
        tap("Swap for another exercise")
        waitFor("Instead of Dumbbell bench press")
        picture("workout-swap-list")
    }

    @Test
    fun theSwapListStartsWithWhatWasDoneBefore() {
        val at = now().minusDays(2)
        runBlocking {
            store.edit {
                followProgram(today.minusDays(30))
                add(WORKOUT, aWorkout(anExercise("d", ROW, aSet("d1", 30_000, 10, at)).copy(exerciseId = "std-seal-row"), at = at, endedAt = at.plusHours(1)))
            }
        }
        show()
        tap("Start Upper A")
        waitFor("Bench press, set 1")
        press("Change Cable row")
        tap("Swap for another exercise")
        waitFor("Instead of Cable row")
        waitFor("done once lately")
    }

    @Test
    fun anyWorkoutOfTheProgramCanBeStartedFromItsPage() {
        history()
        val routine = runBlocking { store.read { programs(today) } }.first().data.routines.last()
        screens = screens + ProgramInfo("program-1")
        show()
        scrollAndTap("Start ${routine.name}")
        waitFor("No sets yet")
        assertEquals(routine.id, current().routineId)

        // One at a time: the page has no start button while a workout is going on.
        compose.runOnIdle { screens = screens.dropLast(1) }
        waitFor("You're following this one")
        assertEquals(false, shows("Start ${routine.name}"))
    }

    @Test
    fun theGymShowsPlatesWarmUpsAndOnlyWeightsItHas() {
        history()
        val plates = listOf(20_000L, 10_000L, 5_000L).map { Gym.Plate(it, null) }
        val (home, other) = runBlocking {
            store.edit { listOf("A gym", "Garage").map { add(GYM, usualEquipment(it, WeightUnit.KG).copy(plates = plates)) } }
        }
        show()
        tap("Start Upper A")
        waitFor("20 + 10 per side")
        waitFor("Gym: A gym")
        assertEquals(home, current().gymId)
        press("Change Bench press")
        waitFor("Add warm-ups: 20, 40, 60 kg")
        picture("workout-menu-gym")
        tap("Add warm-ups: 20, 40, 60 kg")
        waitFor("Just the bar")
        assertEquals(listOf(20_000L, 40_000L, 60_000L, 80_000L), current().exercises[0].sets.take(4).map { it.weightG })
        picture("workout-gym")
        press("Weight of set 1: 80 kg")
        press("Add 10")
        waitFor("20 + 10 + 5 per side")
        press("Take off 10")
        press("8", "3")
        waitFor("Closest here: 80 kg, 20 + 10 per side")
        picture("workout-gym-typing")
        // At the bar there is nothing lighter, so that key is gone.
        press("Delete", "Delete", "2", "0")
        waitFor("Just the bar")
        assertEquals(0, compose.onAllNodes(hasContentDescription("Take off", substring = true)).fetchSemanticsNodes().size)
        scrollAndTap("Gym: A gym")
        tap("Garage")
        compose.waitUntil(10_000) { current().gymId == other }
        assertEquals("what was typed is kept", 20_000L, current().exercises[0].sets[3].weightG)
    }

    @Test
    fun aDeletedWorkoutComesBack() {
        history()
        show()
        tap("Start Upper A")
        tap("Log 80 kg × 10")
        compose.waitUntil(10_000) { done().size == 1 }
        scrollAndTap("Finish workout")
        scrollAndTap("Delete this workout")
        waitFor("Deleted Upper A")
        assertNull(runBlocking { store.read { workoutInProgress() } })
        tap("Undo")
        waitFor("1 of 7 sets done")
        assertEquals(listOf<Pair<Long?, Long?>>(80_000L to 10L), done())
    }

    @Test
    fun aNoteIsKeptWithTheExercise() {
        history()
        show()
        tap("Start Upper A")
        waitFor("Your note: Thumbs on the rings")
        press("Change Bench press")
        tap("Add a note")
        compose.onNode(hasContentDescription("Note")).performTextInput("Left shoulder felt fine")
        tap("Save")
        waitFor("Note: Left shoulder felt fine")
        assertEquals("Left shoulder felt fine", current().exercises[0].note)
    }

    @Test
    fun timeDistanceAndBodyweightCanBeTyped() {
        runBlocking {
            store.edit {
                followProgram(today, PUSH.copy(exercises = listOf(planned("plank", PLANK, listOf(PlannedSet())), planned("pull", PULL_UP, listOf(PlannedSet(repsMin = 5))))))
            }
        }
        show()
        tap("Start Upper A")
        tap("Type the numbers")
        press("1", "Log")
        compose.waitUntil(10_000) { done().size == 1 }
        assertEquals(60L, current().doneSets.single().second.seconds)
        press("Weight of set 1: Body")
        waitFor("Added weight")
        tap("Helped by")
        press("2", "0")
        picture("workout-bodyweight")
        press("Log")
        compose.waitUntil(10_000) { done().size == 2 }
        assertEquals(-20_000L, current().doneSets.last().second.weightG)
        compose.onAllNodes(hasText("−20 kg")).onFirst().assertIsDisplayed()
    }

    private fun planOnce(vararg planned: PlannedWorkout) = runBlocking { store.edit { planned.forEachIndexed { i, one -> addOnce(PLANNED_WORKOUT, "made-up-once-$i", one) } } }

    private fun once(name: String, day: LocalDate, routineId: String? = null) = PlannedWorkout(
        day, name, "program-1".takeIf { routineId != null }, routineId,
        listOf(planned("once-pull-$name", PULL_UP, List(2) { PlannedSet(repsMin = 5) }), planned("once-plank-$name", PLANK, listOf(PlannedSet(seconds = 30)))),
    )

    @Test
    fun aWorkoutForOneDayComesBeforeTheProgramAndTakesItsPlace() {
        history()
        val before = runBlocking { store.read { programs(today) } }
        planOnce(once("Hotel", today, "routine-push"), once("Beach", today.plusDays(1)), once("Old", today.minusDays(8)))
        show()
        waitFor("Start Hotel")
        assertFalse("its routine makes room", shows("Start Upper A"))
        picture("one-time-workout-home")
        tap("Do something else")
        waitFor("Planned for tomorrow, just this once")
        assertTrue(shows("Planned for today, just this once"))
        assertFalse("nobody did it for a week", shows("Old"))
        picture("one-time-workout-choices")

        // Removing one can be undone.
        compose.onAllNodes(hasText("Remove it")).onLast().performScrollTo().performClick()
        waitFor("Removed Beach")
        compose.waitUntil(10_000) { !shows("Start Beach") }
        tap("Undo")
        waitFor("Start Beach")

        scrollAndTap("Start Hotel")
        waitFor("Pull-up")
        assertEquals("routine-push" to "Hotel", current().let { it.routineId to it.name })
        assertEquals(listOf("Pull-up", "Plank"), current().exercises.map { it.exercise.name })
        assertEquals("the numbers are filled in from last time", 8L, current().exercises.first().sets.first().reps)
        val id = runBlocking { store.read { workoutInProgress() } }!!.id
        val workout = current()
        assertEquals("it was never meant to be like the program", emptyList<Any>(), runBlocking { store.read { programChanges(workout, today, emptyMap()) } })
        runBlocking {
            store.edit { change(WORKOUT, id, workout.copy(endedAt = now(), exercises = workout.exercises.map { e -> e.copy(sets = e.sets.map { it.copy(reps = 5, doneAt = now()) }) })) }
        }
        assertEquals(listOf("Beach"), runBlocking { store.read { oneTimeWorkouts(today) } }.map { it.data.name })
        assertEquals("the program goes on after it", listOf("Lower A"), runBlocking { store.read { routinesFor(today) } }.map { it.name })
        assertEquals(before, runBlocking { store.read { programs(today) } })
    }

    @Test
    fun aWorkoutForOneDayNeedsNoProgram() {
        planOnce(once("Hotel", today))
        show()
        tap("Do something else")
        waitFor("Start without a plan")
        tap("Plan a workout with Claude")
        waitFor("I don't follow a program now.")
        picture("one-time-workout-ask-claude")
        tap("Cancel")
        scrollAndTap("Start Hotel")
        waitFor("Plank")
        assertNull(current().programId)
    }

    @Test
    fun cardioIsLoggedWithoutAProgram() = cardio("light")

    @Test
    @Config(qualifiers = "+night")
    fun cardioInTheDark() = cardio("dark")

    private fun cardio(suffix: String) {
        history()
        show()
        waitFor("A run, a ride or a class, without a plan.")
        picture("cardio-home-$suffix")
        scrollAndTap("Cardio")
        waitFor("Incline treadmill walk")
        picture("cardio-pick-$suffix")
        tap("Treadmill run")
        waitFor("Type the numbers")
        picture("cardio-workout-$suffix")
        tap("Type the numbers")
        press("3", "0")
        compose.onNode(hasContentDescription("Distance", substring = true) and hasClickAction()).performClick()
        press("3")
        compose.onNode(hasContentDescription("Incline", substring = true) and hasClickAction()).performClick()
        press("2", "Decimal point", "5")
        picture("cardio-typing-$suffix")
        press("Log")
        waitFor("6 km/h · 10:00 per km")
        picture("cardio-logged-$suffix")
        val set = current().doneSets.single().second
        assertEquals(listOf<Long?>(1_800, 300_000, 25, null), listOf(set.seconds, set.distanceCm, set.inclineTenths, set.levelTenths))
        assertNull("it isn't at a gym", current().gymId)

        tap("Finish workout")
        waitFor("Finish")
        tap("Finish")
        waitFor("This week: once, 30 min")
        picture("cardio-done-$suffix")
        val done = workouts().single { it.name == "Treadmill run" }
        assertTrue("it began half an hour ago, unless that was yesterday", done.at <= done.endedAt!!.minusMinutes(30) || done.at.toLocalDate() != done.endedAt!!.minusMinutes(30).toLocalDate())
        waitFor("Start Upper A")
    }

    @Test
    fun cardioGoesIntoTheWorkoutThatIsGoingOn() {
        history()
        show()
        tap("Start Upper A")
        waitFor("Log 80 kg × 10")
        screens = listOf(WorkoutsHome, PickCardio)
        tap("Exercise bike")
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            screens.last() is DoWorkout
        }
        assertEquals("Upper A", current().name)
        assertEquals("std-exercise-bike", current().exercises.last().exerciseId)
        assertEquals(3, workouts().size)
    }
}
