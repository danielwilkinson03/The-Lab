package com.thelab.workouts.easier

import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.LabStore
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.SetType
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.workouts.advice.suggestions
import com.thelab.workouts.session.AT
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.PLANK
import com.thelab.workouts.session.PULL_UP
import com.thelab.workouts.session.PUSH
import com.thelab.workouts.session.ROW
import com.thelab.workouts.session.SetNumbers
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.anExercise
import com.thelab.workouts.session.changesFrom
import com.thelab.workouts.session.filled
import com.thelab.workouts.session.followProgram
import com.thelab.workouts.session.lastTime
import com.thelab.workouts.session.swappedFor
import com.thelab.workouts.session.tick
import com.thelab.workouts.session.withNumbers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class EasierTest {
    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = AT.plusDays(10)

    init {
        runBlocking { store.edit { followProgram(AT.toLocalDate().minusDays(60)) } }
    }

    private fun easier(workout: Workout) = runBlocking { store.read { madeEasier(workout) } }
    private fun full(workout: Workout, before: Before) = runBlocking { store.read { madeFull(workout, before) } }
    private fun sets(id: String, count: Int, weightG: Long? = 60_000, reps: Long = 10) = Array(count) { aSet("$id$it", weightG, reps) }
    private fun WorkoutExercise.numbers() = sets.map { it.weightG to it.reps }
    private fun plannedBench(count: Int = 3) = anExercise("bench", BENCH, *Array(count) { aSet("b$it", plan = EIGHT_TO_TWELVE) }, planId = "plan-bench-00")
    private fun fill(workout: Workout) = runBlocking { store.read { workout.copy(exercises = workout.exercises.map { filled(it, workout) }) } }

    private fun did(daysAgo: Long, weightG: Long, reps: Long, easier: Boolean = false) = runBlocking {
        val at = today.minusDays(daysAgo)
        val sets = Array(3) { aSet("d$daysAgo$it", weightG, reps, at, plan = EIGHT_TO_TWELVE) }
        store.edit { add(WORKOUT, aWorkout(anExercise("bench", BENCH, *sets, planId = "plan-bench-00"), at = at, endedAt = at.plusHours(1)).copy(easier = easier)) }
        Unit
    }

    @Test
    fun aThirdOfTheSetsAndATenthOfTheWeightGo() {
        val counts = (1..6).associateWith { easier(aWorkout(anExercise("bench", BENCH, *sets("b", it)))).exercises[0].sets.size }
        assertEquals(mapOf(1 to 1, 2 to 2, 3 to 2, 4 to 3, 5 to 4, 6 to 4), counts)
        val workout = easier(aWorkout(anExercise("bench", BENCH, *sets("b", 3, 100_000))))
        assertTrue(workout.easier)
        assertEquals(listOf(90_000L to 10L, 90_000L to 10L), workout.exercises[0].numbers())
        assertEquals("a second tap does nothing", workout, easier(workout))
    }

    @Test
    fun withoutWeightToTakeOffItIsFewerReps() {
        val workout = easier(
            aWorkout(
                anExercise("pull", PULL_UP, *sets("p", 3, weightG = null)),
                anExercise("row", ROW, *sets("r", 1, weightG = 2_500)),
                anExercise("bench", BENCH, *sets("b", 1, weightG = null)),
                anExercise("plank", PLANK, aSet("k").copy(seconds = 60)),
            ),
        )
        assertEquals(listOf(null to 8L, null to 8L), workout.exercises[0].numbers())
        assertEquals("the next lighter step would be nothing at all", listOf(2_500L to 8L), workout.exercises[1].numbers())
        assertEquals("a weight that isn't known yet stays open", listOf(null to 10L), workout.exercises[2].numbers())
        assertEquals(60L, workout.exercises[3].sets.single().seconds)
    }

    @Test
    fun setsThatWereDoneNeverChange() {
        val going = aWorkout(anExercise("bench", BENCH, *sets("b", 4), aSet("drop", 40_000, 10, type = SetType.DROP))).tick("set-b0-00", AT)
        val workout = easier(going)
        assertEquals(going.exercises[0].sets[0], workout.exercises[0].sets[0])
        assertEquals("three of four stay, and the drop set goes", listOf(60_000L, 55_000L, 55_000L), workout.exercises[0].sets.map { it.weightG })
        val done = going.exercises[0].sets.take(3).fold(going) { now, set -> now.tick(set.id, AT) }
        assertEquals("three of four were done, so the fourth goes", done.exercises[0].sets.take(3), easier(done).exercises[0].sets)
        val finished = aWorkout(anExercise("bench", BENCH, aSet("b", 60_000, 10, AT)))
        assertEquals("nothing is left to make easier", finished, easier(finished))
    }

    @Test
    fun theTopSetStaysAndTheProgramsOwnWeightGoesDownToo() {
        val plans = listOf(PlannedSet(percentTenths = 650, repsMin = 5), PlannedSet(percentTenths = 750, repsMin = 5), PlannedSet(percentTenths = 850, repsMin = 5))
        runBlocking { store.edit { set(EXERCISE_SETTINGS, "made-up-bench-press", ExerciseSettings(maxG = 100_000)) } }
        val workout = fill(aWorkout(anExercise("bench", BENCH, *plans.mapIndexed { i, plan -> aSet("b$i", plan = plan) }.toTypedArray())))
        assertEquals(listOf(65_000L, 75_000L, 85_000L), workout.exercises[0].sets.map { it.weightG })
        assertEquals(listOf(67_500L, 77_500L), easier(workout).exercises[0].sets.map { it.weightG })
    }

    /** What the owner agreed to: the app doesn't read it as getting weaker. */
    @Test
    fun theNextWeightsLookPastAnEasierDay() {
        did(9, 60_000, 12)
        val next = fill(aWorkout(plannedBench(), at = today))
        assertEquals("every set had the most reps, so it goes up", 62_500L, next.exercises[0].sets[0].weightG)
        did(6, 55_000, 8, easier = true)
        did(3, 55_000, 7, easier = true)
        assertEquals("easier days in between change nothing", next.exercises, fill(aWorkout(plannedBench(), at = today)).exercises)
        val last = runBlocking { store.read { lastTime(plannedBench(), aWorkout(at = today)) } }!!
        assertEquals("last time is the last full one", today.minusDays(9).toLocalDate(), last.day)
    }

    @Test
    fun whenEveryTimeWasEasyThatIsAllThereIsToGoBy() {
        did(3, 55_000, 10, easier = true)
        assertEquals(55_000L, fill(aWorkout(plannedBench(), at = today)).exercises[0].sets[0].weightG)
    }

    @Test
    fun afterWeeksOfOnlyEasierDaysItStartsWhereTheFullOnesStopped() {
        did(40, 60_000, 12)
        did(5, 55_000, 8, easier = true)
        assertEquals("too long ago to go up from", 60_000L, fill(aWorkout(plannedBench(), at = today)).exercises[0].sets[0].weightG)
    }

    @Test
    fun theReasonSaysItIsAnEasierDay() {
        did(3, 60_000, 12)
        val workout = easier(fill(aWorkout(plannedBench(), at = today)))
        val reasons = runBlocking { store.read { suggestions(workout.exercises[0], workout) } }
        assertEquals("Easier today: 55 kg instead of 62.5 kg.", reasons[0]!!.reason)
        assertEquals("the reason is about the number in the set", workout.exercises[0].sets.map { it.weightG }, reasons.map { it!!.weightG })
    }

    @Test
    fun aSwapOnAnEasierDayIsEasierToo() {
        did(3, 60_000, 12)
        val workout = easier(aWorkout(anExercise("row", ROW, *sets("r", 3)), at = today))
        val swapped = runBlocking { store.read { swappedFor(workout, "exercise-row", "made-up-bench-press", BENCH) } }
        assertEquals(List(2) { 55_000L }, swapped.exercises[0].sets.map { it.weightG })
    }

    @Test
    fun goingBackBringsEverythingBack() {
        did(3, 60_000, 12)
        val warmUp = aSet("w", 30_000, 5, type = SetType.WARM_UP, plan = PlannedSet(SetType.WARM_UP, repsMin = 5))
        val drop = aSet("drop", 40_000, 10, type = SetType.DROP)
        val bench = anExercise("bench", BENCH, warmUp, aSet("light", 50_000, 10), *sets("b", 3), drop)
        val workout = aWorkout(bench, anExercise("pull", PULL_UP, *sets("p", 3, weightG = null)), at = today).tick("set-w-00", AT)
        val easy = easier(workout)
        assertFalse("the lightest went first", easy.exercises[0].sets.any { it.id == "set-light-00" })
        val before = before("made-up-workout", workout, easy)
        assertEquals("it survives the app being closed", before, Json.decodeFromString(Before.serializer(), Json.encodeToString(Before.serializer(), before)))
        assertEquals(workout, full(easy, before))
        val typed = easy.withNumbers("set-p0-00", SetNumbers(null, 5))
        assertEquals("what was typed since stays", 5L, full(typed, before).exercises[1].sets[0].reps)
    }

    @Test
    fun onceAnEasierSetWasDoneThereIsNoWayBack() {
        val workout = aWorkout(anExercise("bench", BENCH, *sets("b", 3))).tick("set-b0-00", AT)
        val easy = easier(workout)
        val before = before("made-up-workout", workout, easy)
        assertTrue("the set from before doesn't matter", before.canGoBack(easy))
        val done = easy.tick(easy.exercises[0].sets.last().id, AT)
        assertFalse(before.canGoBack(done))
        assertEquals(done, full(done, before))
    }

    @Test
    fun fewerSetsAreNotOfferedToKeep() {
        val workout = aWorkout(
            *PUSH.exercises.map { plan -> anExercise(plan.id, plan.exercise, *plan.sets.mapIndexed { i, set -> aSet("${plan.id}$i", 60_000, 8, plan = set) }.toTypedArray(), superset = plan.superset, planId = plan.id) }.toTypedArray(),
            routineId = PUSH.id,
        )
        val easy = easier(workout)
        assertEquals(2, easy.exercises[0].sets.size)
        assertEquals(emptyList<String>(), changesFrom(easy, PUSH).map { it.text })
        assertEquals("on any other day they are", 1, changesFrom(easy.copy(easier = false), PUSH).size)
    }
}
