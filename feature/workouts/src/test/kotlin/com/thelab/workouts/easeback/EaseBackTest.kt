package com.thelab.workouts.easeback

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.Navigator
import com.thelab.core.data.AutoMode
import com.thelab.core.data.EASE_BACK
import com.thelab.core.data.EASE_BACK_IN
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.EaseBack
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.LabStore
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.PlannedWorkout
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.easeBacks
import com.thelab.core.data.finishedWorkouts
import com.thelab.core.data.setMode
import com.thelab.core.data.workoutInProgress
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import com.thelab.workouts.adjust.adjustment
import com.thelab.workouts.advice.suggestions
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.PULL_UP
import com.thelab.workouts.session.ROW
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.anExercise
import com.thelab.workouts.session.filled
import com.thelab.workouts.session.followProgram
import com.thelab.workouts.session.newExercise
import com.thelab.workouts.session.newWorkout
import com.thelab.workouts.session.now
import com.thelab.workouts.session.planned
import java.time.LocalDate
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

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class EaseBackTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val today = LocalDate.now()
    private var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome))

    private val upper = Routine(
        "routine-upper", "Upper body",
        listOf(
            planned("bench", BENCH, listOf(PlannedSet(SetType.WARM_UP, repsMin = 5), EIGHT_TO_TWELVE, EIGHT_TO_TWELVE, PlannedSet(SetType.DROP))),
            planned("row", ROW, listOf(PlannedSet(repsMin = 5, percentTenths = 800))),
            planned("pull", PULL_UP, listOf(PlannedSet(repsMin = 5, repsMax = 10))),
        ),
    )

    /** The last workout: bench at 100 kg, with a warm-up at 60 and a drop set at 70, and 10 pull-ups. */
    private fun trained(back: Long) = runBlocking {
        store.edit {
            followProgram(today.minusDays(300), upper)
            set(EXERCISE_SETTINGS, "made-up-cable-row", ExerciseSettings(maxG = 100_000))
            val at = now().minusDays(back)
            add(WORKOUT, aWorkout(
                anExercise(
                    "bench", BENCH, aSet("w", 60_000, 5, at, SetType.WARM_UP), aSet("b1", 100_000, 12, at, plan = EIGHT_TO_TWELVE), aSet("b2", 100_000, 12, at, plan = EIGHT_TO_TWELVE),
                    aSet("d", 70_000, 10, at, SetType.DROP), planId = "plan-bench-00",
                ),
                anExercise("row", ROW, aSet("r", 80_000, 5, at, plan = PlannedSet(repsMin = 5, percentTenths = 800)), planId = "plan-row-00"),
                anExercise("pull", PULL_UP, aSet("p", null, 10, at, plan = PlannedSet(repsMin = 5, repsMax = 10)), planId = "plan-pull-00"),
                at = at, endedAt = at.plusHours(1), routineId = "routine-upper",
            ))
        }
    }

    private fun easing(from: Long, steps: Int, lastDay: Long = from - 7L * steps + 1) = runBlocking {
        store.edit { add(EASE_BACK, EaseBack(today.minusDays(from), today.minusDays(lastDay), today.minusDays(from + 30), steps)) }
        Unit
    }

    private fun next(): Workout = runBlocking { store.read { newWorkout("program-1", upper, now(), ExerciseLibrary.of(app)) } }

    /** Does the workout the app gives, some days ago. [change] is what the owner did differently on the bench. */
    private fun doNext(back: Long, change: (Long?, Long?) -> Pair<Long?, Long?> = { weight, reps -> weight to reps }): Workout = runBlocking {
        val at = now().minusDays(back)
        val workout = store.read { newWorkout("program-1", upper, at, ExerciseLibrary.of(app)) }
        val done = workout.copy(endedAt = at.plusHours(1), exercises = workout.exercises.map { exercise ->
            exercise.copy(sets = exercise.sets.map { set ->
                val (weight, reps) = if (exercise.exerciseId == "made-up-bench-press" && set.type == SetType.WORKING) change(set.weightG, set.reps) else set.weightG to set.reps
                set.copy(weightG = weight, reps = reps, doneAt = at)
            })
        })
        store.edit { add(WORKOUT, done) }
        workout
    }

    private fun Workout.bench() = exercises.first().sets.filter { it.type == SetType.WORKING }.map { it.weightG!! / 1000.0 }.distinct().single()

    @Test
    fun everyKindOfSetStartsLighterAndTheProgramStays() {
        trained(back = 50)
        val usual = next()
        easing(from = 20, steps = 3)
        val first = doNext(back = 20)
        val (warmUp, one, two, drop) = first.exercises[0].sets
        assertEquals(listOf(50_000L, 85_000L, 85_000L, 60_000L), listOf(warmUp, one, two, drop).map { it.weightG })
        assertEquals("the reps stay", listOf(12L, 12L), listOf(one, two).map { it.reps })
        assertEquals("a percentage of the program too", 67_500L, first.exercises[1].sets.single().weightG)
        assertEquals("pull-ups have no weight to take off", 8L, first.exercises[2].sets.single().reps)
        assertEquals(usual.exercises.map { it.sets.map { set -> set.plan } }, first.exercises.map { it.sets.map { set -> set.plan } })
    }

    @Test
    fun eachWorkoutGoesUpAStepAndThenTheUsualRuleGoesOn() {
        trained(back = 50)
        easing(from = 20, steps = 3)
        assertEquals(listOf(85.0, 90.0, 95.0), listOf(20L, 17L, 14L).map { doNext(it).bench() })
        val now = next()
        assertEquals("the old weight, not a heavier one", 100.0, now.bench(), 0.0)
        assertEquals("Back at your usual weight after easing in.", runBlocking { store.read { suggestions(now.exercises[0], now) } }[1]!!.reason)
        assertEquals(80_000L to 10L, now.exercises[1].sets.single().weightG to now.exercises[2].sets.single().reps)
        assertEquals(100.0, doNext(back = 10).bench(), 0.0)
        assertEquals("up again by the usual rule", 102.5, next().bench(), 0.0)
    }

    @Test
    fun itFollowsWhatWasReallyDone() {
        trained(back = 50)
        easing(from = 20, steps = 3)
        doNext(back = 20) { _, reps -> 95_000L to reps }
        assertEquals("heavier than suggested went well", 100.0, next().bench(), 0.0)
    }

    @Test
    fun atTheUsualWeightRightAwayItIsOver() {
        trained(back = 50)
        easing(from = 20, steps = 3)
        doNext(back = 20) { _, reps -> 100_000L to reps }
        assertEquals("every set had 12 reps, so the usual rule goes up", 102.5, next().bench(), 0.0)
    }

    @Test
    fun tooFewRepsKeepTheWeightAndTwiceMakesItTheNewUsual() {
        trained(back = 50)
        easing(from = 20, steps = 3)
        doNext(back = 20) { weight, _ -> weight to 6L }
        assertEquals("the same once more", 85.0, doNext(back = 17) { weight, _ -> weight to 7L }.bench(), 0.0)
        assertEquals("not back up to 100", 85.0, doNext(back = 14).bench(), 0.0)
        assertEquals(85.0, next().bench(), 0.0)
    }

    @Test
    fun onceTheDaysAreOverItIsBackToUsual() {
        trained(back = 60)
        easing(from = 30, steps = 3)
        doNext(back = 30)
        assertEquals(100.0, next().bench(), 0.0)
    }

    @Test
    fun tooHeavyAtTheEndDoesNotJumpBackUp() {
        trained(back = 60)
        easing(from = 30, steps = 3)
        doNext(back = 30) { weight, _ -> weight to 6L }
        assertEquals(85.0, next().bench(), 0.0)
    }

    @Test
    fun withoutSuggestionsNothingIsHeldBack() {
        trained(back = 50)
        easing(from = 0, steps = 3)
        runBlocking { store.edit { set(EXERCISE_SETTINGS, "made-up-bench-press", ExerciseSettings(suggest = false)) } }
        assertEquals(100.0, next().bench(), 0.0)
    }

    @Test
    fun aWeightChosenForThisDayStaysAndAnAddedExerciseIsLighter() = runBlocking {
        trained(back = 50)
        easing(from = 0, steps = 3)
        val once = PlannedWorkout(today, "Hotel gym", null, null, listOf(planned("once", BENCH, listOf(PlannedSet(repsMin = 8, weightG = 90_000)))))
        assertEquals(90_000L, store.read { newWorkout("made-up-once", once, now(), ExerciseLibrary.of(app)) }.exercises.single().sets.single().weightG)
        val added = store.read { newExercise("made-up-bench-press", BENCH, aWorkout(at = now())) }
        assertEquals(listOf(50_000L, 85_000L, 85_000L, 60_000L), added.sets.map { it.weightG })
    }

    @Test
    fun anEasierDayOnTheWayBackIsLighterStillAndNoStep() {
        trained(back = 50)
        easing(from = 20, steps = 3)
        val now = next()
        val easier = runBlocking { store.read { filled(now.exercises[0], now.copy(easier = true)) } }
        assertEquals("15% off, and then 10% of that", listOf(77_500L, 77_500L), easier.sets.filter { it.type == SetType.WORKING }.map { it.weightG })
        doNext(back = 20)
        runBlocking { store.edit { val (id, _, last) = finishedWorkouts(1).single(); change(WORKOUT, id, last.copy(easier = true)) } }
        assertEquals("as if it wasn't there", 85.0, next().bench(), 0.0)
    }

    @Test
    fun lightSetsAreNoReasonForMoreWeightTheSameDay() {
        trained(back = 50)
        val at = now()
        fun afterTheFirstSet(reps: Long): Workout {
            val now = next()
            return now.copy(exercises = now.exercises.map { exercise ->
                val first = exercise.sets.first { it.type == SetType.WORKING }
                exercise.copy(sets = exercise.sets.map { if (it.id == first.id) it.copy(reps = reps, doneAt = at) else it })
            })
        }
        fun Workout.change(place: Int) = runBlocking { store.read { adjustment(this@change, exercises[place].id) } }
        assertTrue("without a break it goes up", afterTheFirstSet(16).change(0) != null)
        easing(from = 0, steps = 3)
        assertEquals(null, afterTheFirstSet(16).change(0))
        assertTrue("too heavy is still too heavy", afterTheFirstSet(4).change(0) != null)
    }

    // ---- On screen ----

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
            LabTheme { Surface(color = MaterialTheme.colorScheme.background) { entries(screens.last()).Content() } }
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(text: String) = compose.waitUntil(10_000) { shows(text) }
    private fun waitForGone(text: String) = compose.waitUntil(10_000) { !shows(text) }
    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)
    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodes(hasText(text)).onLast().performClick()
    }

    private fun backs() = runBlocking { store.read { easeBacks() } }
    private fun goingOn() = runBlocking { store.read { workoutInProgress() } }!!.data

    private fun lookAround(suffix: String) {
        trained(back = 30)
        show()
        waitFor("Your last workout was 4 weeks ago.")
        picture("ease-back-ask-$suffix")
        tap("Ease back in")
        waitFor("Each lift is a little lighter than usual")
        assertEquals(EaseBack(today, today.plusDays(20), today.minusDays(30), 3), backs().single())
        picture("ease-back-going-on-$suffix")
        tap("Start Upper body")
        waitFor("Easing back in after time off")
        picture("ease-back-workout-$suffix")
        tap("Log 50 kg × 5")
        waitFor("Easing back in after 4 weeks off: 85 kg instead of 100 kg.")
        assertFalse("too late to change what is on the bar", shows("Use my usual weights"))
        assertEquals(85.0, goingOn().bench(), 0.0)
    }

    @Test
    fun light() = lookAround("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = lookAround("dark")

    @Test
    fun itCanStillBeChosenOnceTheWorkoutWasStarted() {
        trained(back = 30)
        show()
        waitFor("Welcome back")
        tap("Start Upper body")
        waitFor("Your last workout was 4 weeks ago.")
        picture("ease-back-ask-in-workout")
        assertEquals(100.0, goingOn().bench(), 0.0)
        tap("Ease back in")
        waitFor("Log 50 kg")
        assertEquals(85.0, goingOn().bench(), 0.0)
        assertEquals(listOf(50_000L, 60_000L), goingOn().exercises[0].sets.filter { it.type != SetType.WORKING }.map { it.weightG })
        tap("Use my usual weights")
        waitFor("Log 60 kg")
        assertEquals(100.0, goingOn().bench(), 0.0)
        assertFalse(shows("Ease back in"))
    }

    @Test
    fun aNoIsRemembered() {
        trained(back = 30)
        show()
        tap("Use my usual weights")
        waitForGone("Welcome back")
        assertEquals(0, backs().single().steps)
        assertEquals("nothing changed, so nothing is listed", 0, runBlocking { store.read { automaticChanges(today, 5) } }.size)
    }

    @Test
    fun byItselfItHappensWhenTheWorkoutStartsAndIsListed() {
        trained(back = 30)
        runBlocking { store.edit { setMode(EASE_BACK_IN, AutoMode.DO_IT) } }
        show()
        waitFor("Welcome back")
        assertFalse(shows("Ease back in"))
        tap("Start Upper body")
        waitFor("Easing back in after time off")
        assertEquals(85.0, goingOn().bench(), 0.0)
        val change = runBlocking { store.read { automaticChanges(today, 5) } }.single().data
        assertTrue(change.byItself)
        assertEquals("Weights start about 15% lighter and build back up", change.title)
    }

    @Test
    fun turnedOffNothingChanges() {
        trained(back = 30)
        runBlocking { store.edit { setMode(EASE_BACK_IN, AutoMode.OFF) } }
        show()
        tap("Start Upper body")
        waitFor("so this starts where you stopped")
        assertFalse(shows("Ease back in"))
        assertEquals(100.0, goingOn().bench(), 0.0)
    }
}
