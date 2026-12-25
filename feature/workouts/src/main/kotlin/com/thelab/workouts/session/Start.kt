package com.thelab.workouts.session

import com.thelab.core.data.Exercise
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedWorkout
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.blocks
import com.thelab.core.data.doneSets
import com.thelab.core.data.isLighter
import com.thelab.core.data.newId
import com.thelab.core.data.usualGym
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.lighter.half
import com.thelab.workouts.setgoals.withExtraSets
import java.time.Duration
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

internal const val UNPLANNED_NAME = "Workout"

/** Now, as exactly as it is saved, so that a workout read back is equal to the one that was saved. */
internal fun now(): OffsetDateTime = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS)

/** When [workout] ends if it is finished [now]. One that was left open for an hour or more ended at its last set. */
internal fun endOf(workout: Workout, now: OffsetDateTime): OffsetDateTime {
    val last = workout.doneSets.mapNotNull { (_, set) -> set.doneAt }.maxByOrNull { it.toInstant() }
    return if (last != null && Duration.between(last, now) >= Duration.ofHours(1)) last else now
}

/**
 * A workout with its own copy of everything in [routine], and the numbers filled in. In a lighter week it has half the sets,
 * and otherwise those that the app added or took away.
 */
internal fun Reader.newWorkout(programId: String?, routine: Routine?, now: OffsetDateTime, library: ExerciseLibrary): Workout {
    val plan = routine?.exercises.orEmpty()
    val today = when {
        routine == null || programId == null -> plan
        isLighter(now.toLocalDate()) -> plan.map { planned -> planned.copy(sets = planned.sets.half { it.type }) }
        else -> withExtraSets(programId, routine, now).exercises
    }
    return newWorkout(routine?.name ?: UNPLANNED_NAME, programId.takeIf { routine != null }, routine?.id, routine?.note, today, now, library)
}

/**
 * The same for a workout that was planned for one day. The program goes on after the routine it takes the place of. It
 * keeps all its sets in a lighter week, because it was made for that day.
 */
internal fun Reader.newWorkout(planned: PlannedWorkout, now: OffsetDateTime, library: ExerciseLibrary): Workout =
    newWorkout(planned.name, planned.programId, planned.routineId, null, planned.exercises, now, library)

private fun Reader.newWorkout(
    name: String, programId: String?, routineId: String?, note: String?, plan: List<PlannedExercise>, now: OffsetDateTime, library: ExerciseLibrary,
): Workout {
    val workout = Workout(
        day = now.toLocalDate(),
        at = now,
        endedAt = null,
        name = name,
        programId = programId,
        routineId = routineId,
        gymId = usualGym()?.id,
        note = note,
        exercises = plan.map { planned ->
            WorkoutExercise(
                id = newId(),
                planId = planned.id,
                exerciseId = planned.exerciseId,
                exercise = library.find(this, planned.exerciseId)?.exercise ?: planned.exercise,
                superset = planned.superset,
                restS = planned.restS,
                note = planned.note,
                sets = planned.sets.map { WorkoutSet(newId(), it.type, it, null, null, null, null, null, null) },
            )
        },
    )
    // Two supersets with the same number must stay apart when what is between them is moved or removed.
    val numbered = workout.blocks.flatMapIndexed { i, block -> block.map { it.copy(superset = if (block.size > 1) i + 1 else null) } }
    return workout.copy(exercises = numbered.map { if (it.sets.isEmpty()) it else filled(it, workout) })
}

/** An exercise added on the spot, with as many sets as last time. */
internal fun Reader.newExercise(exerciseId: String, exercise: Exercise, workout: Workout) =
    filled(WorkoutExercise(newId(), null, exerciseId, exercise, null, null, null, emptyList()), workout)
