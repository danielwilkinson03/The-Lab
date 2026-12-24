package com.thelab.workouts.session

import com.thelab.core.data.Exercise
import com.thelab.core.data.GYM
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.blocks
import com.thelab.core.data.doneSets
import com.thelab.core.data.newId
import com.thelab.workouts.library.ExerciseLibrary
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

/** A workout with its own copy of everything in [routine], and the numbers filled in. */
internal fun Reader.newWorkout(programId: String?, routine: Routine?, now: OffsetDateTime, library: ExerciseLibrary): Workout {
    val workout = Workout(
        day = now.toLocalDate(),
        at = now,
        endedAt = null,
        name = routine?.name ?: UNPLANNED_NAME,
        programId = programId.takeIf { routine != null },
        routineId = routine?.id,
        gymId = usualGymId(now),
        note = routine?.note,
        exercises = routine?.exercises.orEmpty().map { planned ->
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

/** Where the last workout was, or else the first gym. */
private fun Reader.usualGymId(now: OffsetDateTime): String? {
    val gyms = all(GYM).map { it.id }
    return latest(WORKOUT, now.toLocalDate())?.data?.gymId?.takeIf { it in gyms } ?: gyms.firstOrNull()
}
