package com.thelab.workouts.easeback

import com.thelab.core.data.EASE_STEP_PERCENT
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.EaseBack
import com.thelab.core.data.Editor
import com.thelab.core.data.Reader
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.easeBacks
import com.thelab.core.data.lighterWeeks
import com.thelab.core.data.withoutEasier
import com.thelab.core.data.withoutLighter
import com.thelab.core.data.workoutsWith
import com.thelab.workouts.gym.Loads
import com.thelab.workouts.session.filled
import java.time.LocalDate

/*
 * How much lighter one lift is after time off. It goes by what was really done since, so nothing about a lift is saved:
 * see docs/WORKOUTS.md, "After time off".
 */

/**
 * Where a lift is on its way back.
 *
 * @property offSince the last workout before the break.
 * @property steps how many steps below its usual weight. 0 for the first time at the usual weight again.
 */
internal data class Easing(val offSince: LocalDate, val steps: Int) {
    val percent get() = 100 - steps * EASE_STEP_PERCENT
}

/** @property usual past workouts that say how strong the owner is, newest first, without those on the way back. */
internal class WayBack(val usual: List<Workout>, val easing: Easing?)

/** @param past the earlier workouts with this exercise, newest first. */
internal fun Reader.wayBack(exercise: WorkoutExercise, workout: Workout, past: List<Workout>): WayBack {
    val none = WayBack(past, null)
    val tracking = exercise.exercise.tracking
    // Nothing is held back for a plank or a run, or where the owner picks every weight.
    if (tracking == Tracking.TIME || tracking == Tracking.DISTANCE_TIME) return none
    val settings = get(EXERCISE_SETTINGS, exercise.exerciseId)?.data
    if (settings?.suggest == false) return none
    val backs = easeBacks().filter { it.steps > 0 && it.day <= workout.day }
    if (backs.isEmpty()) return none

    val way = Way(exercise.exerciseId, settings?.maxG, backs)
    past.asReversed().forEach(way::add)
    val easing = way.at(workout.day)
    return WayBack(way.usual.asReversed().ifEmpty { past }, easing)
}

/** How many past workouts to look through. More than a way back takes, so that the time before the break is in it. */
private const val LOOK_BACK = 30

/** The same for a [workout] of which nothing was read yet. Easier days and lighter weeks are left out. */
internal fun Reader.wayBack(exercise: WorkoutExercise, workout: Workout): WayBack = wayBack(
    exercise, workout,
    workoutsWith(exercise.exerciseId, LOOK_BACK).map { it.data }.filter { it.at.toInstant() < workout.at.toInstant() }.withoutEasier().withoutLighter(lighterWeeks()),
)

/** Goes through the workouts with one exercise, oldest first. */
private class Way(private val exerciseId: String, private val maxG: Long?, private val backs: List<EaseBack>) {
    val usual = mutableListOf<Workout>()
    private var back: EaseBack? = null
    private var steps = 0

    /** The lift reached its usual weight, or has none to go back to. */
    private var isOver = true
    private var wasEased = false

    /** The last time on the way back, when it had too few reps. */
    private var tooHeavy: Workout? = null

    private fun Workout.sets(counts: (WorkoutExercise) -> Boolean = { true }): List<WorkoutSet> =
        exercises.filter { it.exerciseId == exerciseId && counts(it) }.flatMap { it.sets }.filter { it.type == SetType.WORKING && it.doneAt != null && it.reps != null }

    private fun goTo(day: LocalDate) {
        val now = backs.lastOrNull { it.day <= day }
        if (now != back) {
            back = now
            steps = now?.steps ?: 0
            isOver = now == null || usual.none { it.sets().isNotEmpty() }
            wasEased = false
            tooHeavy = null
        }
        // The days are over while it was still too heavy, so that weight is the usual one now.
        if (!isOver && day > now!!.lastDay) tooHeavy?.let(::startOverFrom)
    }

    private fun startOverFrom(workout: Workout) {
        usual += workout
        isOver = true
    }

    fun add(workout: Workout) {
        goTo(workout.day)
        val sets = workout.sets()
        when {
            sets.isEmpty() -> usual += workout
            isOver || workout.day > back!!.lastDay || steps == 0 -> startOverFrom(workout)
            else -> compare(workout, sets)
        }
    }

    private fun compare(workout: Workout, sets: List<WorkoutSet>) {
        val before = usual.last { it.sets().isNotEmpty() }
        val place = workout.exercises.first { it.exerciseId == exerciseId }.planId
        // A heavy and a light day of one exercise each go back to their own weight.
        val usualSets = usual.lastOrNull { past -> past.sets { it.planId == place }.isNotEmpty() }?.sets { it.planId == place } ?: before.sets()
        val top = sets.maxBy { it.weightG ?: 0 }
        val weight = top.weightG ?: 0
        val usualWeight = top.namedWeight() ?: usualSets.maxOf { it.weightG ?: 0 }
        val tooFew = sets.any { set -> set.plan?.repsMin?.let { set.reps!! < it } == true }
        wasEased = true
        when {
            // Without a lighter weight there were fewer reps instead.
            usualWeight <= 0 || weight >= usualWeight -> if (weight > usualWeight || top.reps!! >= (top.namedReps() ?: usualSets.first().reps!!)) startOverFrom(workout) else steps--
            // Once more at this weight. After a second time it is where the lift goes on from.
            tooFew && tooHeavy != null -> startOverFrom(workout)
            tooFew -> tooHeavy = workout
            else -> {
                tooHeavy = null
                val below = Math.ceilDiv((usualWeight - weight) * 100, usualWeight * EASE_STEP_PERCENT).toInt()
                // Whoever took more weight than suggested goes on from there.
                steps = minOf(steps, below) - 1
            }
        }
    }

    private fun WorkoutSet.namedWeight() = plan?.weightG ?: plan?.percentTenths?.let { percent -> maxG?.let { it * percent / 1000 } }
    private fun WorkoutSet.namedReps() = plan?.takeIf { it.weightG != null || it.percentTenths != null }?.let { it.repsMin ?: it.repsMax }

    fun at(day: LocalDate): Easing? {
        goTo(day)
        val back = back ?: return null
        return when {
            isOver -> null
            day <= back.lastDay && steps > 0 -> Easing(back.offSince, steps)
            wasEased -> Easing(back.offSince, 0)
            else -> null
        }
    }
}

/** Weight and reps at this share of the usual. Where nothing lighter is close enough, it is fewer reps instead. */
internal fun Easing.numbers(weightG: Long?, reps: Long?, loads: Loads, tracking: Tracking): Pair<Long?, Long?> {
    val lighter = weightG?.let { lighter(it, loads) }
    return when {
        steps == 0 -> weightG to reps
        lighter != null -> lighter to reps
        // Not known yet, so there is nothing to take off.
        weightG == null && tracking != Tracking.BODYWEIGHT_REPS -> null to reps
        else -> weightG to reps?.let { minOf(it - 1, it * percent / 100).coerceAtLeast(1) }
    }
}

/** How much further down than asked for is still fine, in percent of the usual weight. */
private const val ROOM_PERCENT = 10

internal fun Easing.lighter(weightG: Long, loads: Loads): Long? {
    if (weightG <= 0 || steps == 0) return null
    val lighter = loads.nearest(weightG * percent / 100).takeIf { it < weightG } ?: loads.below(weightG)
    return lighter?.takeIf { it > 0 && it * 100 >= weightG * (percent - ROOM_PERCENT) }
}

/**
 * Makes [change], and fills in the numbers of [workout] again for what it changed. Only while no set is done, and what
 * the owner typed stays.
 */
internal fun Editor.refilled(workout: Workout, change: Editor.() -> Unit): Workout {
    fun numbers() = workout.exercises.flatMap { filled(it, workout).sets }.associateBy { it.id }
    val old = numbers()
    change()
    val new = numbers()
    if (workout.exercises.any { exercise -> exercise.sets.any { it.doneAt != null } }) return workout
    return workout.copy(exercises = workout.exercises.map { exercise ->
        exercise.copy(sets = exercise.sets.map { set -> if (set == old[set.id]) new[set.id] ?: set else set })
    })
}
