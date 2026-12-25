package com.thelab.workouts.timebox

import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Reader
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.doneSets
import com.thelab.core.data.finishedWorkouts
import com.thelab.core.data.setsInOrder
import com.thelab.workouts.timer.USUAL_REST_S
import com.thelab.workouts.timer.secondsBetween
import java.time.Duration

/* How long a workout takes. An estimate from its sets and rests, corrected by how long the owner's own workouts took. */

/** Getting ready for a set and writing it down. */
private const val AROUND_A_SET_S = 15L
private const val A_REP_S = 4L

/** For a set that doesn't say how much it is. */
private const val USUAL_REPS = 10L

/** Walking over and setting up. Shorter between two exercises that are done in turns, because both are ready. */
private const val NEXT_EXERCISE_S = 60L
private const val NEXT_IN_SUPERSET_S = 15L

/** Fewer workouts than this say too little about the owner. */
internal const val ENOUGH_WORKOUTS = 3
private const val LEARN_FROM = 5

/**
 * @param usualRest how long to rest after an exercise.
 * @property factor how much longer or shorter the owner's workouts take than the plain estimate.
 * @property learnedFrom the number of workouts behind [factor], or zero while there are too few.
 */
internal class Pace(private val usualRest: (WorkoutExercise) -> Long, val factor: Double = 1.0, val learnedFrom: Int = 0) {
    /** For every set still to do. */
    fun secondsLeft(workout: Workout): Long = (plainSeconds(workout, usualRest) * factor).toLong()

    /** Rounded up, so that a workout that "fits" really does. */
    fun minutesLeft(workout: Workout): Int = ((secondsLeft(workout) + 59) / 60).toInt()
}

private fun plainSeconds(workout: Workout, usualRest: (WorkoutExercise) -> Long): Long {
    val toDo = workout.setsInOrder.filter { (_, set) -> set.doneAt == null }
    val between = toDo.zipWithNext { (exercise, set), (next, nextSet) ->
        val walk = when {
            exercise.id == next.id -> 0
            exercise.superset != null && exercise.superset == next.superset -> NEXT_IN_SUPERSET_S
            else -> NEXT_EXERCISE_S
        }
        walk + secondsBetween(workout, exercise, set, next, nextSet, usualRest(exercise))
    }
    return toDo.sumOf { (_, set) -> set.secondsToDo() } + between.sum()
}

/** How long doing it takes, with getting ready and writing it down. */
internal fun WorkoutSet.secondsToDo(): Long {
    val distance = distanceCm ?: plan?.distanceCm
    val work = seconds ?: plan?.seconds
        // A carry goes at a walk, and anything long at an easy run.
        ?: distance?.let { it / if (it < 20_000) 100 else 250 }
        ?: ((reps ?: plan?.repsMin ?: plan?.repsMax ?: USUAL_REPS) * A_REP_S)
    return work + AROUND_A_SET_S
}

/** The owner's pace for [workout], from the last few workouts that were really done in one go. */
internal fun Reader.paceFor(workout: Workout): Pace {
    val chosen = mutableMapOf<String, Long>()
    fun look(workout: Workout) = workout.exercises.forEach { exercise ->
        chosen.getOrPut(exercise.exerciseId) { get(EXERCISE_SETTINGS, exercise.exerciseId)?.data?.restS ?: USUAL_REST_S }
    }
    val usualRest = { exercise: WorkoutExercise -> exercise.restS ?: chosen[exercise.exerciseId] ?: USUAL_REST_S }
    look(workout)
    val factors = finishedWorkouts(2 * LEARN_FROM).mapNotNull { (_, _, past) ->
        look(past)
        factorOf(past, usualRest)
    }.take(LEARN_FROM).sorted()
    return if (factors.size < ENOUGH_WORKOUTS) Pace(usualRest) else Pace(usualRest, factors[factors.size / 2], factors.size)
}

/** `null` for one that says nothing: a few sets, or one that was left open or logged afterwards. */
private fun factorOf(workout: Workout, usualRest: (WorkoutExercise) -> Long): Double? {
    if (workout.doneSets.size < 5) return null
    val took = Duration.between(workout.at, workout.endedAt ?: return null).seconds
    if (took !in 10 * 60..4 * 3600) return null
    val again = workout.copy(exercises = workout.exercises.map { exercise -> exercise.copy(sets = exercise.sets.filter { it.doneAt != null }.map { it.copy(doneAt = null) }) }.filter { it.sets.isNotEmpty() })
    return (took.toDouble() / plainSeconds(again, usualRest)).takeIf { it in 0.4..4.0 }
}
