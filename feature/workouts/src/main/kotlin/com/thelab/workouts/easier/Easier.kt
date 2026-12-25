package com.thelab.workouts.easier

import com.thelab.core.data.Reader
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.goesOn
import com.thelab.workouts.gym.Loads
import com.thelab.workouts.gym.loadsIn
import com.thelab.workouts.gym.withWarmUps
import com.thelab.workouts.session.changeExercise
import com.thelab.workouts.session.filled
import com.thelab.workouts.session.numbers
import com.thelab.workouts.session.with
import com.thelab.workouts.timebox.withFewerSets
import kotlinx.serialization.Serializable

/*
 * Makes the rest of a workout easier for one day, without saving it: about a third fewer sets, and 10% less weight. Sets
 * that were done never change, and neither does the program. docs/WORKOUTS.md has the rules in words.
 */

/** Where the next lighter weight is a bigger step down than to this share, the weight stays. */
private const val LEAST_PERCENT = 75

/** What to stop short by where there is no weight to take off. */
internal const val REPS_FEWER = 2L

/** About 10% less, or `null` when there is no weight like that here. */
private fun Loads.lighter(weightG: Long): Long? {
    if (weightG <= 0) return null
    val lighter = nearest(weightG * 9 / 10).takeIf { it < weightG } ?: below(weightG)
    return lighter?.takeIf { it * 100 >= weightG * LEAST_PERCENT }
}

/** Weight and reps for an easier day. Without a weight to take off, it is fewer reps. */
internal fun Loads.easier(weightG: Long?, reps: Long?, tracking: Tracking): Pair<Long?, Long?> {
    val lighter = weightG?.let(::lighter)
    return when {
        lighter != null -> lighter to reps
        // Not known yet, so there is nothing to make easier.
        weightG == null && tracking != Tracking.BODYWEIGHT_REPS -> null to reps
        else -> weightG to reps?.let { (it - REPS_FEWER).coerceAtLeast(minOf(it, 1)) }
    }
}

/** Only for working sets still to do. Warm-ups are light already. */
internal fun WorkoutSet.madeEasier(exercise: WorkoutExercise, loads: Loads): WorkoutSet {
    if (type != SetType.WORKING || doneAt != null) return this
    val (weight, reps) = loads.easier(weightG, reps, exercise.exercise.tracking)
    return copy(weightG = weight, reps = reps)
}

/** Two thirds of the sets, rounded up. Drop sets and rest-pauses go, because they are there to make a set harder. */
private fun WorkoutExercise.withEasierSets(): WorkoutExercise {
    val without = copy(sets = sets.filter { it.doneAt != null || !it.type.goesOn })
    val working = without.sets.filter { it.type == SetType.WORKING }
    val keep = (working.size * 2 + 2) / 3
    return without.withFewerSets(minOf(working.size - keep, working.count { it.doneAt == null }))
}

/** What is left of this workout, made easier. The same workout when nothing is left, or when it is easier already. */
internal fun Reader.madeEasier(workout: Workout): Workout {
    if (workout.easier || workout.endedAt != null || workout.exercises.all { exercise -> exercise.sets.all { it.doneAt != null } }) return workout
    val easier = workout.copy(
        easier = true,
        exercises = workout.exercises.map { exercise ->
            val loads = loadsIn(exercise, workout.gymId)
            exercise.withEasierSets().let { fewer -> fewer.copy(sets = fewer.sets.map { it.madeEasier(exercise, loads) }) }
        },
    )
    return withNewWarmUps(easier)
}

/** Works out the warm-ups again for the weights there are now, where the app had worked them out and none was done. */
private fun Reader.withNewWarmUps(workout: Workout): Workout = workout.exercises.fold(workout) { now, exercise ->
    val workedOut = exercise.sets.filter { it.isWorkedOut }
    if (workedOut.isEmpty() || exercise.sets.any { it.doneAt != null }) now
    else withWarmUps(now.changeExercise(exercise.id) { it.copy(sets = it.sets - workedOut.toSet()) }, exercise.id)
}

private val WorkoutSet.isWorkedOut get() = type == SetType.WARM_UP && plan == null && doneAt == null

/**
 * A workout as it was before it was made easier, to go back to.
 *
 * @property leftOut ids of the sets that were left out.
 */
@Serializable
internal data class Before(val workoutId: String, val workout: Workout, val leftOut: Set<String>) {
    /**
     * Not once one of the easier sets was done: as part of a normal workout, that set would look like a step back, and
     * the next weights would go by it.
     */
    fun canGoBack(now: Workout): Boolean {
        val open = workout.exercises.flatMap { it.sets }.filter { it.doneAt == null }.map { it.id }.toSet()
        val doneBefore = workout.exercises.flatMap { it.sets }.filter { it.doneAt != null }.map { it.id }.toSet()
        return now.easier && now.endedAt == null && open.isNotEmpty() && now.exercises.all { exercise -> exercise.sets.all { it.doneAt == null || it.id in doneBefore } }
    }
}

internal fun before(workoutId: String, full: Workout, easier: Workout): Before {
    val kept = easier.exercises.flatMap { it.sets }.map { it.id }.toSet()
    return Before(workoutId, full, full.exercises.flatMap { it.sets }.filter { it.id !in kept && !it.isWorkedOut }.map { it.id }.toSet())
}

/** The whole workout again. What the owner changed since stays. */
internal fun Reader.madeFull(workout: Workout, before: Before): Workout {
    if (!before.canGoBack(workout)) return workout
    val full = workout.copy(easier = false)
    val exercises = workout.exercises.map { exercise ->
        val old = before.workout.exercises.firstOrNull { it.id == exercise.id && it.exerciseId == exercise.exerciseId }
        val loads = old?.let { loadsIn(it, before.workout.gymId) }
        // For sets that came later, or that were worked out again at another gym.
        val (easierNow, fullNow) = listOf(workout, full).map { filled(exercise, it).sets.associateBy { set -> set.id } }
        val sets = exercise.sets.map { set ->
            if (set.doneAt != null || set.type != SetType.WORKING) return@map set
            val was = old?.sets?.firstOrNull { it.id == set.id }
            if (was != null && was.madeEasier(old, loads!!).numbers == set.numbers) return@map set.with(was.numbers)
            val (easy, normal) = easierNow[set.id] to fullNow[set.id]
            if (easy == null || normal == null || set.weightG != easy.weightG) set
            else set.copy(weightG = normal.weightG, reps = if (set.reps == easy.reps) normal.reps else set.reps)
        }
        exercise.copy(sets = if (old == null) sets else sets.withBack(old.sets, before.leftOut))
    }
    return withNewWarmUps(full.copy(exercises = exercises))
}

/** Puts the sets of [old] that were [leftOut] back in their places. */
private fun List<WorkoutSet>.withBack(old: List<WorkoutSet>, leftOut: Set<String>): List<WorkoutSet> {
    val sets = toMutableList()
    old.forEachIndexed { i, set ->
        if (set.id !in leftOut) return@forEachIndexed
        val previous = old.take(i).asReversed().firstNotNullOfOrNull { one -> sets.indexOfFirst { it.id == one.id }.takeIf { it >= 0 } }
        val next = old.drop(i + 1).firstNotNullOfOrNull { one -> sets.indexOfFirst { it.id == one.id }.takeIf { it >= 0 } }
        sets.add(previous?.plus(1) ?: next ?: sets.size, set)
    }
    return sets
}
