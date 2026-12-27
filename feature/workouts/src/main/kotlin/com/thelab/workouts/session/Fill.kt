package com.thelab.workouts.session

import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Reader
import com.thelab.core.data.SetType
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.isLighter
import com.thelab.workouts.advice.inProgram
import com.thelab.workouts.advice.suggestions
import com.thelab.workouts.easeback.Easing
import com.thelab.workouts.easeback.lighter
import com.thelab.workouts.easeback.numbers
import com.thelab.workouts.easeback.wayBack
import com.thelab.workouts.easier.madeEasier
import com.thelab.workouts.gym.Loads
import com.thelab.workouts.gym.loadsIn
import com.thelab.workouts.gym.percentOf
import com.thelab.workouts.lighter.half
import java.time.LocalDate

/** What was done the last time an exercise came up. */
internal data class LastTime(val day: LocalDate, val sets: List<WorkoutSet>) {
    /** The set to compare with the one that is [place]th of its [type], or the last there was. */
    fun like(type: SetType, place: Int): WorkoutSet? = sets.filter { it.type == type }.let { it.getOrNull(place) ?: it.lastOrNull() }
}

/**
 * The last time before [workout] that [exercise] was done. The same place in the program counts first, because a
 * heavy and a light day of one exercise have different numbers. Easier days, lighter weeks and the way back after time off are looked past.
 */
internal fun Reader.lastTime(exercise: WorkoutExercise, workout: Workout): LastTime? {
    val times = wayBack(exercise, workout).usual
    fun newest(counts: (WorkoutExercise) -> Boolean) = times.firstNotNullOfOrNull { time ->
        val sets = time.exercises.filter { it.exerciseId == exercise.exerciseId && counts(it) }.flatMap { it.sets }.filter { it.doneAt != null }
        LastTime(time.day, sets).takeIf { sets.isNotEmpty() }
    }
    return exercise.planId?.let { id -> newest { it.planId == id } } ?: newest { true }
}

/**
 * Fills in the numbers of every set still to do, so that one tap logs it: what [suggestions] says, and last time's
 * numbers for the rest. An exercise without sets gets as many as last time, or half in a lighter week. On the way back
 * after time off, everything is lighter.
 */
internal fun Reader.filled(exercise: WorkoutExercise, workout: Workout): WorkoutExercise {
    val loads = loadsIn(exercise, workout.gymId)
    val easing = wayBack(exercise, workout).easing
    // A weight that was chosen for this one day stays.
    val mayChangeNamed = easing != null && inProgram(exercise, workout.day) != null
    val full = likeLastTime(exercise, workout)
    val filled = full.copy(sets = full.sets.map { set ->
        val isNamed = set.plan?.weightG != null || set.plan?.percentTenths != null
        val back = if (easing == null || set.doneAt != null || isNamed && !mayChangeNamed) set else set.eased(easing, full, loads)
        if (workout.easier) back.madeEasier(exercise, loads) else back
    })
    // These have the same steps in them already.
    val suggested = suggestions(filled, workout)
    val sets = filled.sets.zip(suggested) { set, suggestion ->
        if (suggestion == null || set.doneAt != null) set else set.copy(weightG = suggestion.weightG ?: set.weightG, reps = suggestion.reps ?: set.reps)
    }
    return filled.copy(sets = sets.withRestPausesLikeTheirSet { main, _ -> suggested[main]?.weightG != null })
}

/** On the way back after time off. Warm-ups and drop sets only get lighter. */
private fun WorkoutSet.eased(easing: Easing, exercise: WorkoutExercise, loads: Loads): WorkoutSet {
    if (type != SetType.WORKING) return copy(weightG = weightG?.let { easing.lighter(it, loads) } ?: weightG)
    val (weight, fewer) = easing.numbers(weightG, reps, loads, exercise.exercise.tracking)
    return copy(weightG = weight, reps = fewer)
}

/** A rest-pause set goes on with the same weight as the set before it, where [follows] says so for the places of both. */
internal fun List<WorkoutSet>.withRestPausesLikeTheirSet(follows: (main: Int, restPause: Int) -> Boolean): List<WorkoutSet> {
    var main = -1
    return mapIndexed { i, set ->
        if (set.type != SetType.REST_PAUSE) main = i
        val isFixed = set.plan?.weightG != null || set.plan?.percentTenths != null
        if (set.type != SetType.REST_PAUSE || set.doneAt != null || isFixed || main < 0 || !follows(main, i)) set else set.copy(weightG = this[main].weightG)
    }
}

/** What the program says, and last time's numbers for the rest. */
private fun Reader.likeLastTime(exercise: WorkoutExercise, workout: Workout): WorkoutExercise {
    val last = lastTime(exercise, workout)
    val max = get(EXERCISE_SETTINGS, exercise.exerciseId)?.data?.maxG
    val loads = loadsIn(exercise, workout.gymId)
    val sets = exercise.sets.ifEmpty {
        val before = last?.sets?.map { newSet(it.type) } ?: listOf(newSet())
        if (isLighter(workout.day)) before.half { it.type } else before
    }
    return exercise.copy(
        sets = sets.mapIndexed { i, set ->
            if (set.doneAt != null) return@mapIndexed set
            val plan = set.plan
            val before = last?.like(set.type, sets.take(i).count { it.type == set.type })
            val planned = plan?.weightG ?: plan?.percentTenths?.let { percent -> max?.let { loads.percentOf(it, percent) } }
            // Reps done with another weight say nothing about this one.
            val repsBefore = before?.reps?.takeIf { planned == null || planned == before.weightG }
            set.copy(
                weightG = planned ?: before?.weightG,
                reps = repsBefore?.coerceIn(plan?.repsMin ?: 0, maxOf(plan?.repsMin ?: 0, plan?.repsMax ?: Long.MAX_VALUE)) ?: plan?.repsMin ?: plan?.repsMax,
                seconds = plan?.seconds ?: before?.seconds,
                distanceCm = plan?.distanceCm ?: before?.distanceCm,
                inclineTenths = plan?.inclineTenths ?: before?.inclineTenths,
                levelTenths = plan?.levelTenths ?: before?.levelTenths,
            )
        },
    )
}
