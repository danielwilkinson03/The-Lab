package com.thelab.workouts.session

import com.thelab.core.data.Exercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.blocks
import com.thelab.core.data.isReady
import com.thelab.core.data.newId
import com.thelab.workouts.gym.Loads
import java.math.BigDecimal
import java.time.OffsetDateTime

/*
 * What can be changed in a workout, without saving it. WorkoutLog saves, and gives each change its Undo. Anything that
 * is gone by the time a tap arrives is left alone, because the timer's notification can change the workout too.
 */

/** What was lifted in a set. */
internal data class SetNumbers(
    val weightG: Long? = null, val reps: Long? = null, val rirTenths: Long? = null, val seconds: Long? = null, val distanceCm: Long? = null,
    val inclineTenths: Long? = null, val levelTenths: Long? = null,
)

internal val WorkoutSet.numbers get() = SetNumbers(weightG, reps, rirTenths, seconds, distanceCm, inclineTenths, levelTenths)

internal fun WorkoutSet.with(numbers: SetNumbers) = copy(
    weightG = numbers.weightG, reps = numbers.reps, rirTenths = numbers.rirTenths, seconds = numbers.seconds, distanceCm = numbers.distanceCm,
    inclineTenths = numbers.inclineTenths, levelTenths = numbers.levelTenths,
)

internal fun newSet(type: SetType = SetType.WORKING) = WorkoutSet(newId(), type, null, null, null, null, null, null, null)

internal fun Workout.exerciseOf(setId: String): WorkoutExercise? = exercises.firstOrNull { exercise -> exercise.sets.any { it.id == setId } }

internal fun Workout.changeExercise(id: String, change: (WorkoutExercise) -> WorkoutExercise) =
    copy(exercises = exercises.map { if (it.id == id) change(it) else it })

private fun Workout.changeSet(setId: String, change: (WorkoutSet) -> WorkoutSet) =
    copy(exercises = exercises.map { exercise -> exercise.copy(sets = exercise.sets.map { if (it.id == setId) change(it) else it }) })

/** Marks a set as done with the numbers it has. A set that is corrected in a finished workout was done back then. */
internal fun Workout.tick(setId: String, now: OffsetDateTime): Workout {
    val exercise = exerciseOf(setId) ?: return this
    return changeSet(setId) { if (it.doneAt == null && exercise.isReady(it)) it.copy(doneAt = endedAt ?: now) else it }
}

/** Like [tick], for numbers the owner just typed, which can leave the weight empty. */
internal fun Workout.logged(setId: String, now: OffsetDateTime) = changeSet(setId) { it.copy(doneAt = it.doneAt ?: endedAt ?: now) }

internal fun Workout.withRir(setId: String, tenths: Long) = changeSet(setId) { it.copy(rirTenths = tenths) }

internal fun Workout.untick(setId: String) = changeSet(setId) { it.copy(doneAt = null) }

/**
 * Changes the numbers of a set. The sets after it that still have to be done and had the same weight get the new
 * weight too, and gaps in them are filled, so that a change is typed only once.
 */
internal fun Workout.withNumbers(setId: String, new: SetNumbers): Workout {
    val exercise = exerciseOf(setId) ?: return this
    val place = exercise.sets.indexOfFirst { it.id == setId }
    val old = exercise.sets[place]
    val sets = exercise.sets.mapIndexed { i, set ->
        when {
            i == place -> set.with(new)
            i < place || set.doneAt != null || set.type != old.type -> set
            else -> set.copy(
                weightG = if (set.weightG == old.weightG) new.weightG else set.weightG,
                reps = set.reps ?: new.reps,
                seconds = set.seconds ?: new.seconds,
                distanceCm = set.distanceCm ?: new.distanceCm,
                inclineTenths = set.inclineTenths ?: new.inclineTenths,
                levelTenths = set.levelTenths ?: new.levelTenths,
            )
        }
    }
    return changeExercise(exercise.id) { it.copy(sets = sets) }
}

internal fun Workout.withType(setId: String, type: SetType) = changeSet(setId) { it.copy(type = type) }

/** One more like the last working set, with its drop sets left out. */
internal fun Workout.addSet(exerciseId: String) = changeExercise(exerciseId) { exercise ->
    val last = exercise.sets.lastOrNull { it.type == SetType.WORKING }
    exercise.copy(sets = exercise.sets + newSet().with(last?.numbers?.copy(rirTenths = null) ?: SetNumbers()))
}

internal fun Workout.addWarmUp(exerciseId: String) = changeExercise(exerciseId) { exercise ->
    val place = exercise.sets.indexOfLast { it.type == SetType.WARM_UP } + 1
    exercise.copy(sets = exercise.sets.take(place) + newSet(SetType.WARM_UP) + exercise.sets.drop(place))
}

/**
 * Goes on from the set done last, or else from the last one planned, with about a fifth less weight. [loads] are the
 * weights there are. The weight stays empty when none is lighter.
 */
internal fun Workout.addDrop(exerciseId: String, loads: Loads) = changeExercise(exerciseId) { exercise ->
    val after = exercise.sets.indexOfLast { it.doneAt != null }.takeIf { it >= 0 } ?: exercise.sets.lastIndex
    val from = exercise.sets.getOrNull(after)
    val weight = from?.weightG?.takeIf { it > 0 }?.let { heavy -> loads.nearest(heavy * 8 / 10).takeIf { it < heavy } ?: loads.below(heavy) }?.takeIf { it > 0 }
    exercise.copy(sets = exercise.sets.take(after + 1) + newSet(SetType.DROP).copy(weightG = weight, reps = from?.reps) + exercise.sets.drop(after + 1))
}

internal fun Workout.removeSet(setId: String) =
    copy(exercises = exercises.map { exercise -> exercise.copy(sets = exercise.sets.filter { it.id != setId }) })

internal fun Workout.addExercise(exercise: WorkoutExercise) = copy(exercises = exercises + exercise)

internal fun Workout.removeExercise(id: String) = copy(exercises = exercises.filter { it.id != id }).tidy()

/**
 * The plan of a set once another exercise takes over. A weight never fits both, and reps only if both count them. Of
 * cardio the time stays: a mile on a bike is no mile on foot, and a level says nothing on another machine.
 */
internal fun PlannedSet.forSwap(old: Exercise, new: Exercise): PlannedSet {
    if (old.cardio && new.cardio && seconds != null) return PlannedSet(type, seconds = seconds)
    val counted = setOf(Tracking.WEIGHT_REPS, Tracking.BODYWEIGHT_REPS)
    val alike = old.tracking == new.tracking || (old.tracking in counted && new.tracking in counted)
    return if (alike) copy(weightG = null, inclineTenths = null, levelTenths = null) else PlannedSet(type)
}

/**
 * Puts another exercise in the place of the one with [id]. Sets that were already done stay what they were, and the
 * new exercise then takes over the rest. [fill] looks up the numbers for the new one.
 */
internal fun Workout.swap(id: String, newId: String, new: Exercise, fill: (WorkoutExercise) -> WorkoutExercise): Workout {
    val place = exercises.indexOfFirst { it.id == id }
    if (place < 0) return this
    val old = exercises[place]
    val (done, rest) = old.sets.partition { it.doneAt != null }
    val swapped = old.copy(exerciseId = newId, exercise = new, sets = rest.map { it.with(SetNumbers()).copy(id = newId(), plan = it.plan?.forSwap(old.exercise, new)) })
    val both = if (done.isEmpty()) {
        listOf(fill(swapped))
    } else {
        listOf(old.copy(sets = done), fill(swapped.copy(id = newId(), planId = null, sets = swapped.sets.ifEmpty { listOf(newSet()) })))
    }
    return copy(exercises = exercises.take(place) + both + exercises.drop(place + 1))
}

/** Moves an exercise one place within its superset, or else moves all of its superset past what is next to it. */
internal fun Workout.move(id: String, down: Boolean): Workout {
    val blocks = blocks.toMutableList()
    val at = blocks.indexOfFirst { block -> block.any { it.id == id } }
    if (at < 0) return this
    val step = if (down) 1 else -1
    val block = blocks[at].toMutableList()
    val inside = block.indexOfFirst { it.id == id }
    if (inside + step in block.indices) {
        block.add(inside + step, block.removeAt(inside))
        blocks[at] = block
    } else if (at + step in blocks.indices) {
        blocks.add(at + step, blocks.removeAt(at))
    }
    return copy(exercises = blocks.flatten())
}

internal fun Workout.canMove(id: String, down: Boolean) = move(id, down) != this

/** The exercise that [joinNext] would do in turns with this one. */
internal fun Workout.nextTo(id: String): WorkoutExercise? {
    val at = blocks.indexOfFirst { block -> block.any { it.id == id } }
    return blocks.getOrNull(at + 1)?.first()
}

internal fun Workout.joinNext(id: String): Workout {
    val at = blocks.indexOfFirst { block -> block.any { it.id == id } }
    val together = (blocks.getOrNull(at).orEmpty() + (blocks.getOrNull(at + 1) ?: return this)).map { it.id }
    val number = (exercises.mapNotNull { it.superset }.maxOrNull() ?: 0) + 1
    return copy(exercises = exercises.map { if (it.id in together) it.copy(superset = number) else it })
}

/** Takes one exercise out of its superset and puts it right after the others. */
internal fun Workout.leaveSuperset(id: String): Workout = copy(
    exercises = blocks.flatMap { block ->
        val (out, others) = block.partition { it.id == id }
        others + out.map { it.copy(superset = null) }
    },
).tidy()

/** One exercise alone is no superset. */
private fun Workout.tidy() = copy(exercises = blocks.flatMap { block -> if (block.size == 1) block.map { it.copy(superset = null) } else block })

/** Such as "set 2" or "warm-up 1". Drop sets have no number, because they are no sets of their own. */
internal fun WorkoutExercise.nameOf(set: WorkoutSet): String {
    val place = sets.indexOf(set)
    return when (set.type) {
        SetType.WARM_UP -> "warm-up ${sets.take(place + 1).count { it.type == SetType.WARM_UP }}"
        SetType.DROP -> "drop set"
        SetType.REST_PAUSE -> "rest-pause"
        SetType.WORKING -> "set ${sets.take(place + 1).count { it.type == SetType.WORKING }}"
    }
}

/** The smallest jump on most equipment, for weights the app works out before it knows the owner's gym. */
internal val WeightUnit.step: BigDecimal get() = if (this == WeightUnit.KG) BigDecimal("2.5") else BigDecimal(5)
