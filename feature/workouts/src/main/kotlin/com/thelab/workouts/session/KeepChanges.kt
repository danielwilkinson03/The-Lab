package com.thelab.workouts.session

import com.thelab.core.data.PLANNED_WORKOUT
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.PlannedWorkout
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.blocks
import com.thelab.core.data.isLighter
import com.thelab.core.data.newId
import com.thelab.core.data.programs
import com.thelab.workouts.setgoals.extraSetsAt
import com.thelab.workouts.setgoals.withMoreSets
import java.time.LocalDate

/** One thing that was different from the program, which the owner can keep from now on. */
internal class ProgramChange(val text: String, val apply: (List<PlannedExercise>) -> List<PlannedExercise>)

/**
 * What was different in [workout]. Empty for one without a program, or when its routine is gone.
 *
 * @param gymSwaps what was only swapped because of the gym, which says nothing about the program.
 */
internal fun Reader.programChanges(workout: Workout, today: LocalDate, gymSwaps: Map<String, GymSwap>): List<ProgramChange> {
    val program = programs(today).firstOrNull { it.data.programId == workout.programId }?.data?.takeIf { !it.archived }
    val routine = program?.routines?.firstOrNull { it.id == workout.routineId } ?: return emptyList()
    // A workout for one day can take the place of a routine. When it was meant to be different, there is nothing to keep.
    val plans = workout.exercises.mapNotNull { it.planId }
    if (plans.isNotEmpty() && routine.exercises.none { it.id in plans }) return emptyList()
    if (workout.plannedId != null && get(PLANNED_WORKOUT, workout.plannedId!!)?.data?.isCopyOf(routine) != true) return emptyList()
    val lighter = isLighter(workout.day)
    // Sets that the app added or took away were already in the workout when it started.
    val asStarted = if (lighter) routine else routine.copy(exercises = routine.exercises.withMoreSets(extraSetsAt(workout.at, program.programId, routine.id)))
    return changesFrom(workout.withoutGymSwaps(gymSwaps), asStarted, lighter)
}

/** True when the whole routine only moved to another day. */
private fun PlannedWorkout.isCopyOf(routine: Routine) = exercises.map { it.copy(id = it.planId ?: it.id, planId = null) } == routine.exercises

internal fun Program.with(changes: List<ProgramChange>, routineId: String?): Program = copy(
    routines = routines.map { if (it.id == routineId) it.copy(exercises = changes.applyTo(it.exercises)) else it },
)

internal fun List<ProgramChange>.applyTo(exercises: List<PlannedExercise>): List<PlannedExercise> =
    // One exercise alone is no superset, for example when its partner is left out.
    fold(exercises) { list, change -> change.apply(list) }.inBlocks().flatMap { block -> if (block.size == 1) block.map { it.copy(superset = null) } else block }

private fun List<PlannedExercise>.inBlocks(): List<List<PlannedExercise>> = buildList<MutableList<PlannedExercise>> {
    for (exercise in this@inBlocks) {
        if (exercise.superset != null && lastOrNull()?.last()?.superset == exercise.superset) last() += exercise else add(mutableListOf(exercise))
    }
}

/** In a [lighter] week there are fewer sets on purpose, so their number isn't a change to keep. */
internal fun changesFrom(workout: Workout, routine: Routine, lighter: Boolean = false): List<ProgramChange> = buildList {
    val planned = routine.exercises
    val done = workout.exercises.filter { it.planId != null }.associateBy { it.planId }

    for (plan in planned) {
        val now = done[plan.id]
        if (now == null) {
            add(ProgramChange("Leave out ${plan.exercise.name}") { list -> list.filter { it.id != plan.id } })
            continue
        }
        if (now.exerciseId != plan.exerciseId) {
            add(ProgramChange("${now.exercise.name} instead of ${plan.exercise.name}") { list ->
                list.map { if (it.id == plan.id) it.copy(exerciseId = now.exerciseId, exercise = now.exercise, progression = null, sets = it.sets.map { set -> set.forSwap(plan.exercise, now.exercise) }) else it }
            })
        }
        val sets = now.asPlanned()
        // Fewer sets on an easier day say nothing about the program.
        val onlyEasier = workout.easier && SetType.entries.all { type -> sets.count { it.type == type } <= plan.sets.count { it.type == type } }
        if (!lighter && !onlyEasier && sets.map { it.type } != plan.sets.map { it.type }) {
            add(ProgramChange("${now.exercise.name}: ${setCount(sets)} instead of ${setCount(plan.sets)}") { list ->
                list.map { if (it.id == plan.id) it.copy(sets = sets) else it }
            })
        }
    }

    val ids = workout.exercises.associate { it.id to (it.planId ?: newId()) }
    for ((place, extra) in workout.exercises.withIndex()) {
        if (extra.planId != null || extra.sets.none { it.doneAt != null }) continue
        val new = PlannedExercise(ids.getValue(extra.id), extra.exerciseId, extra.exercise, extra.asPlanned())
        val before = workout.exercises.take(place).map { ids.getValue(it.id) }
        val block = workout.blocks.indexOfFirst { extra in it }
        val partners = workout.blocks[block].filter { it.id != extra.id }.map { ids.getValue(it.id) }
        add(ProgramChange("Add ${extra.exercise.name}, ${setCount(new.sets)}") { list -> list.adding(new, before, partners, block) })
    }

    val order = workout.exercises.mapNotNull { it.planId }
    val oldOrder = planned.map { it.id }.filter { it in done }
    val together = workout.blocks.map { block -> block.mapNotNull { it.planId }.toSet() }.filter { it.size > 1 }.toSet()
    val oldTogether = planned.inBlocks().map { block -> block.map { it.id }.filter { it in done }.toSet() }.filter { it.size > 1 }.toSet()
    if (together != oldTogether) {
        add(ProgramChange("These supersets") { list -> list.withSupersetsOf(done).inOrder(order) })
    } else if (order != oldOrder) {
        add(ProgramChange("This order of exercises") { list -> list.inOrder(order) })
    }
}

/** Puts [new] behind the last one of [before]. It joins its [partners], or else stays out of the superset it lands in. */
private fun List<PlannedExercise>.adding(new: PlannedExercise, before: List<String>, partners: List<String>, block: Int): List<PlannedExercise> {
    var place = indexOfLast { it.id in before } + 1
    val here = filter { it.id in partners }
    if (here.isEmpty()) {
        while (place in 1..lastIndex && this[place].superset != null && this[place].superset == this[place - 1].superset) place++
        // Its partners may still be added after it. If they aren't, applyTo clears the number again.
        val number = NEW_SUPERSET + block
        return take(place) + new.copy(superset = number.takeIf { partners.isNotEmpty() }) + drop(place)
    }
    val number = here.firstNotNullOfOrNull { it.superset } ?: (NEW_SUPERSET + block)
    val joined = map { if (it.id in partners && it.superset == null) it.copy(superset = number) else it }
    return joined.take(place) + new.copy(superset = number) + joined.drop(place)
}

/** Higher than any number a program uses, so that a new superset is never taken for one next to it. */
private const val NEW_SUPERSET = 1_000

/** The exercises in this [order]. One that wasn't in the workout stays with its superset, or behind the one before it. */
private fun List<PlannedExercise>.inOrder(order: List<String>): List<PlannedExercise> {
    val sorted = order.mapNotNull { id -> firstOrNull { it.id == id } }.toMutableList()
    forEachIndexed { i, exercise ->
        if (exercise.id in order) return@forEachIndexed
        val partner = getOrNull(i + 1)?.takeIf { exercise.superset != null && it.superset == exercise.superset }
        val previous = getOrNull(i - 1)
        val afterPartner = previous != null && exercise.superset != null && previous.superset == exercise.superset
        val beforePartner = sorted.indexOfFirst { it.id == partner?.id }
        if (!afterPartner && beforePartner >= 0) sorted.add(beforePartner, exercise)
        else {
            var place = sorted.indexOfFirst { it.id == previous?.id } + 1
            // Not into the middle of a superset it doesn't belong to.
            if (!afterPartner) while (place in 1..sorted.lastIndex && sorted[place].superset != null && sorted[place].superset == sorted[place - 1].superset) place++
            sorted.add(place, exercise)
        }
    }
    return sorted
}

/** The supersets as they were done. One whose partners weren't in the workout at all keeps those it has in the program. */
private fun List<PlannedExercise>.withSupersetsOf(done: Map<String?, WorkoutExercise>): List<PlannedExercise> = inBlocks().flatMap { block ->
    val partnersMissing = block.count { it.id in done } <= 1
    block.map { exercise ->
        val now = done[exercise.id]?.superset
        // Even and odd numbers keep the two kinds apart.
        val old = exercise.superset?.let { it * 2 + 1 }
        exercise.copy(superset = if (now != null) now * 2 else old.takeIf { partnersMissing || exercise.id !in done })
    }
}

/** The sets as a plan. One that was added on the spot is planned like the one of its type before it. Warm-ups worked out for the day are left out. */
private fun WorkoutExercise.asPlanned(): List<PlannedSet> {
    val plans = mutableListOf<PlannedSet>()
    for (set in sets) {
        if (set.plan == null && set.type == SetType.WARM_UP) continue
        plans += set.plan?.copy(type = set.type) ?: plans.lastOrNull { it.type == set.type } ?: PlannedSet(set.type)
    }
    return plans
}

/** Such as "3 sets", or "3 sets and 1 drop set". */
private fun setCount(sets: List<PlannedSet>): String = SetType.entries.mapNotNull { type ->
    val count = sets.count { it.type == type }
    if (count == 0) return@mapNotNull null
    val name = when (type) {
        SetType.WORKING -> "set"
        SetType.WARM_UP -> "warm-up"
        SetType.DROP -> "drop set"
        SetType.REST_PAUSE -> "rest-pause"
    }
    "$count $name" + if (count == 1) "" else "s"
}.ifEmpty { listOf("no sets") }.joinToString(" and ")
