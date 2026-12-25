package com.thelab.workouts.session

import android.content.Context
import com.thelab.core.FeaturePart
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Gym
import com.thelab.core.data.GYM
import com.thelab.core.data.Muscle
import com.thelab.core.data.Reader
import com.thelab.core.data.SetType
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.blocks
import com.thelab.core.data.doneSets
import com.thelab.workouts.gym.BARS
import com.thelab.workouts.gym.withWarmUps
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.library.LibraryExercise
import com.thelab.workouts.program.countsReps
import java.time.LocalDate

/*
 * What to do when the equipment for an exercise is taken. Plain functions of saved data. They only change the sets
 * still to do in this workout, never the program.
 */

/** The button in a workout. The list on the swap page stays without it. */
val TAKEN_PART = FeaturePart("workouts.taken", "“Taken?” button", "When a machine is taken, one tap changes the order or picks another exercise.")

/** What was changed because an exercise was taken, and the words for it. */
internal class Way(val workout: Workout, val text: String)

/**
 * The best way on while the exercise with [id] is taken. When something else can go first without tiring the same
 * muscles, that is all that changes. Otherwise, or when it is [taken] for the second time, another exercise takes over
 * the sets that are left.
 *
 * @param taken the exercises that were taken before in this workout, by their id in the library.
 * @return `null` when there is nothing to suggest.
 */
internal fun Reader.wayAround(workout: Workout, id: String, taken: Set<String>, library: ExerciseLibrary, today: LocalDate): Way? {
    val exercise = workout.exercises.firstOrNull { it.id == id } ?: return null
    if (exercise.exerciseId !in taken) {
        workout.firstInstead(id, taken)?.let { (other, changed) -> return Way(changed, "${other.exercise.name} first. ${exercise.exercise.name} comes after.") }
    }
    val best = swapsFor(exercise, workout, library.all(this, today), today, taken).firstOrNull() ?: return null
    return Way(swappedFor(workout, id, best.id, best.exercise), "${best.exercise.name} instead of ${exercise.exercise.name}")
}

/** Puts a later exercise before the one with [id], or `null` when it was started already or none can go first. */
private fun Workout.firstInstead(id: String, taken: Set<String>): Pair<WorkoutExercise, Workout>? {
    val blocks = blocks.toMutableList()
    val at = blocks.indexOfFirst { block -> block.any { it.id == id } }
    // Waiting for one exercise of a superset would hold up the others.
    val waiting = blocks[at].singleOrNull() ?: return null
    if (waiting.sets.any { it.doneAt != null }) return null
    val needed = waiting.exercise.otherMuscles + waiting.exercise.mainMuscle
    val instead = (at + 1..blocks.lastIndex).firstOrNull { i ->
        blocks[i].any { exercise -> exercise.sets.any { it.doneAt == null } } &&
            blocks[i].none { it.exerciseId == waiting.exerciseId || it.exerciseId in taken || it.exercise.mainMuscle in needed }
    } ?: return null
    blocks.add(at, blocks.removeAt(instead))
    return blocks[at].first() to copy(exercises = blocks.flatten())
}

/**
 * Exercises that can take the place of [exercise], best first: with other equipment than the one that is taken, then
 * what the owner does most at a gym that has it, then the most common ones. What the gym surely doesn't have is left out.
 *
 * @param all every exercise, with how often each was done lately.
 */
internal fun Reader.swapsFor(exercise: WorkoutExercise, workout: Workout, all: List<LibraryExercise>, today: LocalDate, taken: Set<String> = emptySet()): List<LibraryExercise> {
    val old = exercise.exercise
    val gym = workout.gymId?.let { get(GYM, it) }?.data
    val doneHere = between(WORKOUT, today.minusDays(ExerciseLibrary.RECENT_DAYS), today)
        // Before the owner added a gym, workouts had none.
        .filter { it.data.gymId == workout.gymId || it.data.gymId == null }
        .flatMap { past -> past.data.doneSets.map { (done, _) -> done.exerciseId } }.toSet()
    val used = workout.exercises.map { it.exerciseId } + taken
    val busy = all.filter { it.id in taken && it.exercise.mainMuscle == old.mainMuscle }.map { it.exercise.equipment } + old.equipment

    fun LibraryExercise.isHere() = id in doneHere || gym?.has(this) == true
    val possible = all.filter { other ->
        val new = other.exercise
        other.id !in used && other.id != exercise.exerciseId && new.mainMuscle == old.mainMuscle &&
            (if (old.countsReps) new.countsReps else new.tracking == old.tracking) &&
            (other.id in doneHere || gym?.has(other) != false)
    }
    return possible.filter { it.exercise.movesLike(old) || old.saysLittle(exercise.exerciseId) || it.exercise.saysLittle(it.id) }.ifEmpty { possible }.sortedWith(
        compareBy<LibraryExercise> { it.exercise.equipment in busy }
            .thenByDescending { if (it.isHere()) it.uses else 0 }
            .thenByDescending { it.common || it.origin == LibraryExercise.Origin.OWN }
            .thenByDescending { it.isHere() }
            .thenByDescending { it.exercise.sharedWith(old) },
    )
}

/** Whether a gym has what [item] needs, or `null` when it doesn't say, as for most machines. */
private fun Gym.has(item: LibraryExercise): Boolean? = if (machines.any { it.exerciseId == item.id }) true else when (val equipment = item.exercise.equipment) {
    in BARS -> bars.any { it.equipment == equipment }
    Equipment.DUMBBELL -> dumbbellsG.isNotEmpty()
    Equipment.PLATE_LOADED -> if (plates.isEmpty()) false else null
    Equipment.BODYWEIGHT -> true
    else -> null
}

/** Large muscles that help in a press, a row or a squat, but not in a fly, a pulldown with straight arms or a leg extension. */
internal val HELPERS = setOf(Muscle.CHEST, Muscle.LATS, Muscle.BICEPS, Muscle.TRICEPS, Muscle.QUADS, Muscle.HAMSTRINGS, Muscle.GLUTES)

private fun Exercise.movesLike(other: Exercise) = otherMuscles.filter { it in HELPERS }.toSet() == other.otherMuscles.filter { it in HELPERS }.toSet()

/** The owner's own exercise, with only its main muscle filled in. That doesn't tell how it moves. */
private fun Exercise.saysLittle(id: String) = otherMuscles.isEmpty() && !id.startsWith("std-")

/** How much the other muscles are the same, from 0 to 1. */
private fun Exercise.sharedWith(other: Exercise): Double {
    val all = (otherMuscles + other.otherMuscles).toSet()
    return if (all.isEmpty()) 1.0 else otherMuscles.count { it in other.otherMuscles }.toDouble() / all.size
}

/** Like [swap], with the numbers filled in. Warm-ups that were worked out for the old weight are worked out again. */
internal fun Reader.swappedFor(workout: Workout, id: String, newId: String, new: Exercise): Workout {
    val old = workout.exercises.firstOrNull { it.id == id } ?: return workout
    val workedOut = old.sets.filter { it.type == SetType.WARM_UP && it.plan == null && it.doneAt == null }
    val without = workout.changeExercise(id) { exercise -> exercise.copy(sets = exercise.sets - workedOut.toSet()) }
    val swapped = without.swap(id, newId, new) { filled(it, workout) }
    if (workedOut.isEmpty() || old.sets.any { it.doneAt != null }) return swapped
    return withWarmUps(swapped, id)
}

/**
 * Which exercises were taken in the workout that is going on, so that a second tap moves on to something else. Kept in
 * the app's settings, because Android may close the app between two sets. It is no part of the history.
 */
internal class TakenToday(app: Context) {
    private val saved = app.getSharedPreferences("taken", Context.MODE_PRIVATE)

    fun of(workoutId: String): Set<String> =
        if (saved.getString("workout", null) == workoutId) saved.getStringSet("exercises", null).orEmpty().toSet() else emptySet()

    fun add(workoutId: String, exerciseId: String) {
        val all = of(workoutId) + exerciseId
        saved.edit().putString("workout", workoutId).putStringSet("exercises", all).apply()
    }
}
