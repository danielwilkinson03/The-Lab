package com.thelab.workouts.session

import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.GYM
import com.thelab.core.data.Gym
import com.thelab.core.data.LabStore
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.SetType
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.workouts.gym.movedTo
import com.thelab.workouts.gym.usualEquipment
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FillTest {
    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val now = aWorkout(at = AT.plusDays(30))

    init {
        runBlocking {
            store.edit {
                followProgram(AT.toLocalDate())
                // Most of these are about last time's numbers. AdviceTest has the suggestions.
                set(EXERCISE_SETTINGS, "made-up-bench-press", ExerciseSettings(suggest = false))
            }
        }
    }

    private fun save(daysLater: Long, vararg exercises: WorkoutExercise) = runBlocking {
        val at = AT.plusDays(daysLater)
        store.edit { add(WORKOUT, aWorkout(*exercises, at = at, endedAt = at.plusHours(1))) }
    }

    private fun fill(exercise: WorkoutExercise, workout: Workout = now) =
        runBlocking { store.read { filled(exercise, workout) } }.sets.map { it.weightG to it.reps }

    private fun plannedBench(vararg plans: PlannedSet, planId: String? = null) =
        anExercise("bench", BENCH, *plans.mapIndexed { i, plan -> aSet("n$i", plan = plan) }.toTypedArray(), planId = planId)

    @Test
    fun lastTimesNumbersAreFilledInSetBySet() {
        save(1, anExercise("bench", BENCH, aSet("b1", 80_000, 10, AT), aSet("b2", 75_000, 14, AT), aSet("b3", 70_000, 9)))
        assertEquals(
            "reps stay within the plan, a set that wasn't done doesn't count, and an extra set is like the last one",
            listOf(80_000L to 10L, 75_000L to 12L, 75_000L to 12L), fill(plannedBench(EIGHT_TO_TWELVE, EIGHT_TO_TWELVE, EIGHT_TO_TWELVE)),
        )
        assertEquals("without a plan there are as many sets as last time", listOf(80_000L to 10L, 75_000L to 14L), fill(anExercise("bench", BENCH)))
    }

    @Test
    fun heavyAndLightDaysOfOneExerciseStayApart() {
        save(1, anExercise("bench", BENCH, aSet("b1", 100_000, 5, AT), planId = "plan-heavy"))
        save(2, anExercise("bench", BENCH, aSet("b1", 70_000, 12, AT), planId = "plan-light"))
        assertEquals(listOf(100_000L to 5L), fill(plannedBench(PlannedSet(), planId = "plan-heavy")))
        assertEquals("the newest otherwise", listOf(70_000L to 12L), fill(plannedBench(PlannedSet(), planId = "plan-other")))
    }

    @Test
    fun theProgramsOwnWeightWins() {
        save(1, anExercise("bench", BENCH, aSet("b1", 80_000, 10, AT)))
        val plan = PlannedSet(repsMin = 5, percentTenths = 850)
        assertEquals("a percentage needs a max", listOf(80_000L to 10L), fill(plannedBench(plan)))
        runBlocking { store.edit { set(EXERCISE_SETTINGS, "made-up-bench-press", ExerciseSettings(maxG = 101_000, suggest = false)) } }
        assertEquals("85.85 kg can't be loaded, 85 can", listOf(85_000L to 5L), fill(plannedBench(plan)))
        assertEquals(listOf(60_000L to 8L), fill(plannedBench(PlannedSet(repsMin = 8, repsMax = 8, weightG = 60_000))))
    }

    @Test
    fun suggestionsReplaceLastTimesNumbers() {
        runBlocking { store.edit { clear(EXERCISE_SETTINGS, "made-up-bench-press") } }
        val exercise = anExercise("bench", BENCH, aSet("n0", type = SetType.WARM_UP), aSet("n1", plan = EIGHT_TO_TWELVE), aSet("n2", plan = EIGHT_TO_TWELVE))
        save(29, anExercise("bench", BENCH, aSet("w1", 40_000, 6, AT, SetType.WARM_UP), aSet("b1", 80_000, 12, AT, plan = EIGHT_TO_TWELVE), aSet("b2", 80_000, 12, AT, plan = EIGHT_TO_TWELVE)))
        assertEquals(listOf(40_000L to 6L, 82_500L to 11L, 82_500L to 11L), fill(exercise))
        val halfway = exercise.copy(sets = exercise.sets.mapIndexed { i, set -> if (i == 1) set.copy(weightG = 70_000, reps = 5, doneAt = AT) else set })
        assertEquals("a set that was done is never touched", listOf(40_000L to 6L, 70_000L to 5L, 82_500L to 11L), fill(halfway))
    }

    @Test
    fun aRestPauseSetKeepsTheWeightOfItsSet() {
        runBlocking { store.edit { clear(EXERCISE_SETTINGS, "made-up-bench-press") } }
        val done = aSet("b1", 80_000, 12, AT, plan = EIGHT_TO_TWELVE)
        save(29, anExercise("bench", BENCH, done, aSet("b2", 80_000, 4, AT, SetType.REST_PAUSE), aSet("b3", 60_000, 9, AT, SetType.DROP)))
        val today = anExercise("bench", BENCH, aSet("n1", plan = EIGHT_TO_TWELVE), aSet("n2", type = SetType.REST_PAUSE), aSet("n3", type = SetType.DROP))
        assertEquals(listOf(82_500L to 11L, 82_500L to 4L, 60_000L to 9L), fill(today))
    }

    @Test
    fun anotherGymSuggestsOnlyWhatItHas() {
        save(29, anExercise("bench", BENCH, aSet("b1", 80_000, 12, AT, plan = EIGHT_TO_TWELVE), aSet("b2", 80_000, 12, AT, plan = EIGHT_TO_TWELVE)))
        val weights = runBlocking {
            store.edit {
                clear(EXERCISE_SETTINGS, "made-up-bench-press")
                val usual = usualEquipment("Example", WeightUnit.KG)
                val home = add(GYM, usual)
                val other = add(GYM, usual.copy(plates = listOf(20_000L, 10_000L, 5_000L).map { Gym.Plate(it, null) }))
                val workout = now.copy(gymId = home)
                val bench = filled(plannedBench(EIGHT_TO_TWELVE, EIGHT_TO_TWELVE), workout)
                val (first, second) = bench.sets
                val going = workout.copy(exercises = listOf(bench.copy(sets = listOf(first.copy(weightG = 70_000), second))))
                listOf(bench, movedTo(going, other).exercises[0]).map { exercise -> exercise.sets.map { it.weightG } }
            }
        }
        assertEquals(listOf(82_500L, 82_500L), weights[0])
        assertEquals("only a set that is still as suggested", listOf(70_000L, 90_000L), weights[1])
    }

    @Test
    fun anotherGymWorksOutPercentagesAgain() {
        val plan = PlannedSet(repsMin = 5, percentTenths = 850)
        val weights = runBlocking {
            store.edit {
                set(EXERCISE_SETTINGS, "made-up-bench-press", ExerciseSettings(maxG = 100_000))
                val usual = usualEquipment("Example", WeightUnit.KG)
                val home = add(GYM, usual.copy(plates = listOf(20_000L, 10_000L, 5_000L).map { Gym.Plate(it, null) }))
                val other = add(GYM, usual)
                val workout = now.copy(gymId = home)
                val bench = filled(plannedBench(plan, plan, plan), workout)
                val (first, second, third) = bench.sets
                val going = workout.copy(exercises = listOf(bench.copy(sets = listOf(first.copy(doneAt = AT), second.copy(weightG = 70_000), third))))
                listOf(bench, movedTo(going, other).exercises[0]).map { exercise -> exercise.sets.map { it.weightG } }
            }
        }
        assertEquals(listOf(80_000L, 80_000L, 80_000L), weights[0])
        assertEquals("only a set that is still as planned", listOf(80_000L, 70_000L, 85_000L), weights[1])
    }

    @Test
    fun aFirstTimeOnlyKnowsThePlan() {
        assertEquals(listOf<Pair<Long?, Long?>>(null to 8L), fill(plannedBench(EIGHT_TO_TWELVE)))
        assertEquals(listOf<Pair<Long?, Long?>>(null to null), fill(anExercise("bench", BENCH)))
    }

    @Test
    fun anOldWorkoutIsOnlyComparedWithOlderOnes() {
        save(1, anExercise("bench", BENCH, aSet("b1", 80_000, 10, AT)))
        save(9, anExercise("bench", BENCH, aSet("b1", 90_000, 10, AT)))
        assertEquals(listOf(80_000L to 10L), fill(plannedBench(EIGHT_TO_TWELVE), aWorkout(at = AT.plusDays(5))))
    }
}
