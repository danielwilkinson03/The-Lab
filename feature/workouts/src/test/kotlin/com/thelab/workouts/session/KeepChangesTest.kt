package com.thelab.workouts.session

import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Program
import com.thelab.core.data.SetType
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutSet
import org.junit.Assert.assertEquals
import org.junit.Test

class KeepChangesTest {
    /** The routine as a workout, before anything is changed. */
    private val workout = aWorkout(
        *PUSH.exercises.mapIndexed { i, plan ->
            anExercise("$i", plan.exercise, *plan.sets.mapIndexed { n, set -> aSet("$i-$n", 50_000, 8, AT, plan = set) }.toTypedArray(), superset = plan.superset, planId = plan.id)
                .copy(id = "exercise-$i")
        }.toTypedArray(),
        routineId = PUSH.id,
    )

    private fun Workout.texts() = changesFrom(this, PUSH).map { it.text }
    private fun Workout.kept() = changesFrom(this, PUSH).applyTo(PUSH.exercises)

    @Test
    fun nothingDifferentMeansNothingToKeep() {
        assertEquals(emptyList<String>(), workout.texts())
        assertEquals("other weights and reps are not a change of plan", emptyList<String>(), workout.withNumbers("set-0-0-00", SetNumbers(90_000, 3)).texts())
        assertEquals("nor are warm-ups", emptyList<String>(), workout.addWarmUp("exercise-0").texts())
    }

    @Test
    fun aSwapIsKeptWithItsPlan() {
        val fresh = workout.copy(exercises = workout.exercises.map { it.copy(sets = it.sets.map { set -> set.copy(doneAt = null) }) })
        val swapped = fresh.swap("exercise-0", "made-up-plank", PLANK) { it }
        assertEquals(listOf("Plank instead of Bench press"), swapped.texts())
        assertEquals(PUSH.exercises[0].copy(exerciseId = "made-up-plank", exercise = PLANK, sets = List(3) { PlannedSet() }), swapped.kept()[0])
    }

    @Test
    fun moreSetsAreKeptLikeTheOnesBefore() {
        val more = workout.addSet("exercise-0").addDrop("exercise-0", WeightUnit.KG)
        assertEquals(listOf("Bench press: 4 sets and 1 drop set instead of 3 sets"), more.texts())
        assertEquals(4, more.kept()[0].sets.count { it == EIGHT_TO_TWELVE })
        assertEquals(1, more.kept()[0].sets.count { it.type == SetType.DROP })
    }

    @Test
    fun addedAndRemovedExercisesAreKept() {
        val plank: Array<WorkoutSet> = arrayOf(aSet("new").copy(seconds = 60, doneAt = AT))
        val new = anExercise("new", PLANK, *plank)
        val changed = workout.copy(exercises = listOf(workout.exercises[0], new) + workout.exercises.drop(1)).removeExercise("exercise-2")
        assertEquals(listOf("Leave out Pull-up", "Add Plank, 1 set"), changed.texts())
        assertEquals(listOf("Bench press", "Plank", "Cable row"), changed.kept().map { it.exercise.name })
        val untouched = workout.addExercise(new.copy(sets = listOf(aSet("new"))))
        assertEquals("one that wasn't done isn't offered", emptyList<String>(), untouched.texts())
    }

    @Test
    fun anotherOrderAndSupersetsAreKept() {
        val moved = workout.move("exercise-0", down = true)
        assertEquals(listOf("This order of exercises"), moved.texts())
        assertEquals(listOf("Cable row", "Pull-up", "Bench press"), moved.kept().map { it.exercise.name })
        val apart = workout.leaveSuperset("exercise-1")
        assertEquals(listOf("These supersets"), apart.texts())
        assertEquals(listOf(null, null, null), apart.kept().map { it.superset })
    }

    /** Only the change called [text], like an owner who turns on one switch. */
    private fun Workout.keptOnly(text: String) = changesFrom(this, PUSH).filter { it.text == text }.applyTo(PUSH.exercises)

    @Test
    fun aMissingPartnerStaysInItsSuperset() {
        val changed = workout.removeExercise("exercise-2").move("exercise-0", down = true)
        val kept = changed.keptOnly("This order of exercises")
        assertEquals(listOf("Cable row", "Pull-up", "Bench press"), kept.map { it.exercise.name })
        assertEquals(kept[0].superset, kept[1].superset)
        assertEquals(listOf(false, false, true), kept.map { it.superset == null })
        assertEquals("alone it is none", null, changed.keptOnly("Leave out Pull-up")[1].superset)
    }

    @Test
    fun anAddedExerciseJoinsTheSupersetItWasDoneIn() {
        val open = workout.copy(exercises = workout.exercises.map { it.copy(sets = it.sets.mapIndexed { i, set -> if (i == 0) set else set.copy(doneAt = null) }) })
        val split = open.swap("exercise-1", "made-up-plank", PLANK) { it.copy(sets = it.sets.map { set -> set.copy(seconds = 60, doneAt = AT) }) }
        val kept = split.keptOnly("Add Plank, 1 set")
        assertEquals(listOf("Bench press", "Cable row", "Plank", "Pull-up"), kept.map { it.exercise.name })
        assertEquals(1, kept.drop(1).map { it.superset }.distinct().size)

        val behind = workout.copy(exercises = workout.exercises.take(2) + split.exercises.first { it.exercise == PLANK }.copy(superset = null) + workout.exercises.drop(2))
        assertEquals("one done apart goes behind the superset", listOf("Bench press", "Cable row", "Pull-up", "Plank"), behind.keptOnly("Add Plank, 1 set").map { it.exercise.name })
    }

    @Test
    fun aFixedWeightIsNotKeptForAnotherExercise() {
        val fixed = PUSH.copy(exercises = listOf(planned("bench", BENCH, listOf(PlannedSet(repsMin = 5, repsMax = 5, weightG = 100_000)))))
        val swapped = aWorkout(anExercise("0", ROW, aSet("1", 40_000, 5, AT), planId = "plan-bench-00"), routineId = PUSH.id)
        assertEquals(listOf(PlannedSet(repsMin = 5, repsMax = 5)), changesFrom(swapped, fixed).applyTo(fixed.exercises).single().sets)
    }

    @Test
    fun onlyTheRoutineOfTheWorkoutChanges() {
        val program = Program(AT.toLocalDate(), "program-1", "Example", Program.Order.NEXT_IN_LINE, listOf(PUSH, PUSH.copy(id = "routine-two")))
        val kept = program.with(changesFrom(workout.move("exercise-0", down = true), PUSH), PUSH.id, AT.toLocalDate().plusDays(1))
        assertEquals("Cable row", kept.routines[0].exercises[0].exercise.name)
        assertEquals(PUSH.exercises, kept.routines[1].exercises)
        assertEquals(AT.toLocalDate().plusDays(1), kept.effectiveFrom)
    }
}
