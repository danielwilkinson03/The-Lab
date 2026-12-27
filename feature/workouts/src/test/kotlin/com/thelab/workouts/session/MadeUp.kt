package com.thelab.workouts.session

import com.thelab.core.data.ACTIVE_PROGRAM
import com.thelab.core.data.ActiveProgram
import com.thelab.core.data.Editor
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Muscle
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Preferences
import com.thelab.core.data.Program
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import java.time.LocalDate
import java.time.OffsetDateTime

/* A made-up program and workouts, for the tests in this folder. */

internal val AT: OffsetDateTime = OffsetDateTime.parse("2031-04-05T18:00:00+02:00")

internal val BENCH = Exercise("Bench press", Muscle.CHEST, listOf(Muscle.TRICEPS), Equipment.BARBELL, Tracking.WEIGHT_REPS)
internal val ROW = Exercise("Cable row", Muscle.UPPER_BACK, emptyList(), Equipment.CABLE, Tracking.WEIGHT_REPS)
internal val PULL_UP = Exercise("Pull-up", Muscle.LATS, emptyList(), Equipment.BODYWEIGHT, Tracking.BODYWEIGHT_REPS)
internal val PLANK = Exercise("Plank", Muscle.ABS, emptyList(), Equipment.BODYWEIGHT, Tracking.TIME)
internal val RUN = Exercise("Example run", Muscle.QUADS, emptyList(), Equipment.MACHINE, Tracking.DISTANCE_TIME, cardio = true)

internal fun aSet(id: String, weightG: Long? = null, reps: Long? = null, done: OffsetDateTime? = null, type: SetType = SetType.WORKING, plan: PlannedSet? = null) =
    WorkoutSet("set-$id-00", type, plan, done, weightG, reps, null, null, null)

internal fun anExercise(id: String, exercise: Exercise, vararg sets: WorkoutSet, superset: Int? = null, planId: String? = null) =
    WorkoutExercise("exercise-$id", planId, "made-up-${exercise.name.lowercase().replace(' ', '-')}", exercise, superset, null, null, sets.toList())

internal fun aWorkout(vararg exercises: WorkoutExercise, at: OffsetDateTime = AT, endedAt: OffsetDateTime? = null, routineId: String? = null) =
    Workout(at.toLocalDate(), at, endedAt, "Example", "program-1".takeIf { routineId != null }, routineId, null, null, exercises.toList())

internal val EIGHT_TO_TWELVE = PlannedSet(repsMin = 8, repsMax = 12, rirTenths = 20)

internal fun planned(id: String, exercise: Exercise, sets: List<PlannedSet>, superset: Int? = null) =
    PlannedExercise("plan-$id-00", "made-up-${exercise.name.lowercase().replace(' ', '-')}", exercise, sets, superset)

internal val PUSH = Routine(
    "routine-push", "Upper A",
    listOf(
        planned("bench", BENCH, List(3) { EIGHT_TO_TWELVE }),
        planned("row", ROW, List(2) { EIGHT_TO_TWELVE }, superset = 1),
        planned("pull", PULL_UP, List(2) { PlannedSet(repsMin = 5) }, superset = 1),
    ),
)

/** Saves the program and follows it, with weights in kg. */
internal fun Editor.followProgram(from: LocalDate, vararg routines: Routine = arrayOf(PUSH, PUSH.copy(id = "routine-legs", name = "Lower A", exercises = emptyList()))) {
    set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY))
    addVersion(PROGRAM, Program(from, "program-1", "Example program", Program.Order.NEXT_IN_LINE, routines.toList()))
    addVersion(ACTIVE_PROGRAM, ActiveProgram(from, "program-1"))
}
