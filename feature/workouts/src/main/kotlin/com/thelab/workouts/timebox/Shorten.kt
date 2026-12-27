package com.thelab.workouts.timebox

import com.thelab.core.data.Equipment
import com.thelab.core.data.Muscle
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.goesOn
import com.thelab.core.data.isCardio
import com.thelab.workouts.session.changeExercise
import com.thelab.workouts.session.removeExercise

/*
 * Makes a workout fit in the time there is, without saving it. Sets that were done never change, and neither does the
 * program. What costs the least training goes first: rest that two small exercises can share, then their extra sets,
 * then small exercises, and only then sets of the main lifts. A main lift is never left out.
 */

/**
 * One thing to do differently today.
 *
 * @property key stays the same while the owner looks at other lengths, and once the workout has started.
 */
internal data class Shortcut(val key: String, val text: String, val isOn: Boolean = true)

/** @property shortcuts what is different in [workout], and what the owner turned down, in the order of the workout. */
internal data class Shortened(val workout: Workout, val shortcuts: List<Shortcut>) {
    val isShorter get() = shortcuts.any { it.isOn }
}

/** Muscles that are trained by the lifts a workout is built around. Direct work for any other muscle is small. */
internal val LARGE = setOf(
    Muscle.CHEST, Muscle.FRONT_DELTS, Muscle.LATS, Muscle.UPPER_BACK, Muscle.LOWER_BACK, Muscle.QUADS, Muscle.HAMSTRINGS, Muscle.GLUTES,
)

/** Setting up two of these at once takes two bars or machines, and the plates for both. */
private val TAKES_PLATES = setOf(Equipment.BARBELL, Equipment.SMITH_MACHINE, Equipment.PLATE_LOADED, Equipment.TRAP_BAR)

private val COUNTS_REPS = setOf(Tracking.WEIGHT_REPS, Tracking.BODYWEIGHT_REPS)

/** Pairing up that saves less isn't worth the trouble. */
private const val WORTH_PAIRING_S = 60

/** A small exercise keeps this many sets, or else it goes as a whole. */
private const val FEW_SETS = 2

private const val PAIR = "pair"
private const val SETS = "sets"
private const val OUT = "out"

/** The same before and after the start, because a workout remembers the place in the program. */
private val WorkoutExercise.key get() = planId ?: id

/** The first lift for each large muscle that works others along with it. Without any, the first exercise. */
internal fun Workout.mainLifts(): List<WorkoutExercise> {
    val main = exercises.filter { it.exercise.tracking in COUNTS_REPS && it.exercise.mainMuscle in LARGE && it.exercise.otherMuscles.isNotEmpty() }
    return main.distinctBy { it.exercise.mainMuscle }.ifEmpty { exercises.take(1) }
}

/** What to do differently, by the keys of the exercises. */
private data class Choices(val pairs: List<Pair<String, String>> = emptyList(), val fewer: Map<String, Int> = emptyMap(), val out: Set<String> = emptySet())

/**
 * This workout in [seconds] from now, or as short as it gets.
 *
 * @param refused keys of the [Shortcut]s the owner doesn't want.
 */
internal fun Workout.shortened(seconds: Long, pace: Pace, refused: Set<String> = emptySet()): Shortened {
    val main = mainLifts().map { it.key }.toSet()
    val small = exercises.filter { it.key !in main }
    var choices = Choices()

    fun left(choices: Choices) = pace.secondsLeft(with(choices))
    fun fits(choices: Choices) = left(choices) <= seconds

    // Two small exercises that share their rest.
    while (!fits(choices)) {
        val now = left(choices)
        val taken = choices.pairs.flatMap { it.toList() }
        val free = small.filter { it.canPair && it.key !in taken }
        val pairs = free.flatMapIndexed { i, one -> free.drop(i + 1).filter { one.goesWith(it) }.map { one.key to it.key } }
        val best = pairs.filter { (one, other) -> "$PAIR $one $other" !in refused }.map { choices.copy(pairs = choices.pairs + it) }
            .minByOrNull(::left)?.takeIf { now - left(it) >= WORTH_PAIRING_S } ?: break
        choices = best
    }

    /** Takes sets away one at a time, from whichever has the most left. */
    fun fewerSets(of: List<WorkoutExercise>, atLeast: Int) {
        while (!fits(choices)) {
            val (one, sets) = of.filter { "$SETS ${it.key}" !in refused }.map { it to it.workingSets - (choices.fewer[it.key] ?: 0) }
                .filter { (exercise, sets) -> sets > atLeast && sets > exercise.workingSetsDone }.asReversed().maxByOrNull { it.second } ?: break
            choices = choices.copy(fewer = choices.fewer + (one.key to one.workingSets - sets + 1))
        }
    }
    fewerSets(small, FEW_SETS)

    // The last ones first, starting with those whose muscle another exercise trains too.
    val (extra, only) = small.asReversed().partition { one -> exercises.any { it.key != one.key && one.exercise.mainMuscle in it.exercise.otherMuscles + it.exercise.mainMuscle } }
    for (one in extra + only) {
        if (fits(choices)) break
        if ("$OUT ${one.key}" in refused || "$SETS ${one.key}" in refused || one.sets.all { it.doneAt != null }) continue
        choices = choices.copy(out = choices.out + one.key)
    }

    val lifts = exercises.filter { it.key in main }
    fewerSets(lifts, FEW_SETS)
    fewerSets(lifts, 1)

    // The last thing that went may have made more room than was needed, so what matters most comes back where it fits.
    for (key in lifts.map { it.key }) choices = choices.givingBack(key, ::fits)
    for (key in small.map { it.key }.filter { it in choices.out }) (choices.copy(out = choices.out - key)).takeIf(::fits)?.let { choices = it }
    for (key in small.map { it.key }.filter { it !in choices.out }) choices = choices.givingBack(key, ::fits)
    for (pair in choices.pairs) (choices.copy(pairs = choices.pairs - pair)).takeIf(::fits)?.let { choices = it }

    return Shortened(with(choices), shortcuts(choices, refused))
}

private fun Choices.givingBack(key: String, fits: (Choices) -> Boolean): Choices {
    var choices = this
    while (true) {
        val gone = choices.fewer[key] ?: return choices
        val more = choices.copy(fewer = if (gone == 1) choices.fewer - key else choices.fewer + (key to gone - 1))
        if (!fits(more)) return choices
        choices = more
    }
}

private val WorkoutExercise.workingSets get() = sets.count { it.type == SetType.WORKING }
private val WorkoutExercise.workingSetsDone get() = sets.count { it.type == SetType.WORKING && it.doneAt != null }

private val WorkoutExercise.canPair
    get() = superset == null && workingSets > 0 && sets.none { it.doneAt != null } && !isCardio && exercise.tracking != Tracking.DISTANCE_TIME

/** Whether each one rests while the other works. */
private fun WorkoutExercise.goesWith(other: WorkoutExercise): Boolean {
    val (mine, theirs) = listOf(this, other).map { it.exercise.otherMuscles + it.exercise.mainMuscle }
    return mine.none { it in theirs } && !(exercise.equipment in TAKES_PLATES && other.exercise.equipment in TAKES_PLATES)
}

private fun Workout.with(choices: Choices): Workout {
    var workout = this
    for (exercise in exercises) {
        val fewer = choices.fewer[exercise.key] ?: 0
        if (exercise.key in choices.out) {
            val done = exercise.sets.filter { it.doneAt != null }
            workout = if (done.isEmpty()) workout.removeExercise(exercise.id) else workout.changeExercise(exercise.id) { it.copy(sets = done) }
        } else if (fewer > 0) {
            workout = workout.changeExercise(exercise.id) { it.withFewerSets(fewer) }
        }
    }
    for ((one, other) in choices.pairs) workout = workout.pairing(one, other)
    return workout
}

/** The lightest go first, and the last of those that are the same, together with the drop sets that go on from them. */
internal fun WorkoutExercise.withFewerSets(count: Int): WorkoutExercise {
    val open = sets.indices.filter { sets[it].type == SetType.WORKING && sets[it].doneAt == null }
    val gone = open.sortedWith(compareBy<Int> { sets[it].plan?.percentTenths ?: 0 }.thenBy { sets[it].weightG ?: sets[it].plan?.weightG ?: 0 }.thenByDescending { it }).take(count)
    var keeps = true
    return copy(sets = sets.filterIndexed { i, set ->
        if (!set.type.goesOn) keeps = i !in gone
        keeps || set.doneAt != null
    })
}

/** Puts [other] right behind [one], to be done in turns. Nothing happens once either of them is gone. */
private fun Workout.pairing(one: String, other: String): Workout {
    val second = exercises.firstOrNull { it.key == other } ?: return this
    if (exercises.none { it.key == one }) return this
    val number = (exercises.mapNotNull { it.superset }.maxOrNull() ?: 0) + 1
    return copy(exercises = (exercises - second).flatMap { if (it.key == one) listOf(it.copy(superset = number), second.copy(superset = number)) else listOf(it) })
}

private fun Workout.shortcuts(choices: Choices, refused: Set<String>): List<Shortcut> = buildList {
    val names = exercises.associate { it.key to it.exercise.name }
    for (exercise in exercises) {
        val key = exercise.key
        val name = exercise.exercise.name
        fun offer(kind: String, on: String?, off: String) {
            val id = "$kind $key"
            if (on != null) add(Shortcut(id, on)) else if (id in refused) add(Shortcut(id, off, isOn = false))
        }
        val done = exercise.workingSetsDone
        offer(OUT, if (key !in choices.out) null else if (exercise.sets.none { it.doneAt != null }) "Leave out $name" else "Stop $name after ${setsText(done)}", "Leave out $name")
        val fewer = choices.fewer[key]?.takeIf { key !in choices.out }
        offer(SETS, fewer?.let { "$name: ${setsText(exercise.workingSets - it)} instead of ${exercise.workingSets}" }, "Fewer sets of $name")
        for (other in exercises) {
            val pair = key to other.key
            val id = "$PAIR $key ${other.key}"
            val isOn = pair in choices.pairs && key !in choices.out && other.key !in choices.out
            if (isOn || id in refused) add(Shortcut(id, "Take turns: $name and ${names.getValue(other.key)}", isOn))
        }
    }
}

private fun setsText(count: Int) = if (count == 1) "1 set" else "$count sets"
