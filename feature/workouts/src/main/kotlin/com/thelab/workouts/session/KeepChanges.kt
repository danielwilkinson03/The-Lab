package com.thelab.workouts.session

import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.blocks
import com.thelab.core.data.newId
import com.thelab.core.data.programs
import java.time.LocalDate

/** One thing that was different from the program, which the owner can keep from now on. */
internal class ProgramChange(val text: String, val apply: (List<PlannedExercise>) -> List<PlannedExercise>)

/** What was different in [workout]. Empty for one without a program, or when its routine is gone. */
internal fun Reader.programChanges(workout: Workout, today: LocalDate): List<ProgramChange> {
    val program = programs(today).firstOrNull { it.data.programId == workout.programId }?.data?.takeIf { !it.archived }
    val routine = program?.routines?.firstOrNull { it.id == workout.routineId } ?: return emptyList()
    return changesFrom(workout, routine)
}

internal fun Program.with(changes: List<ProgramChange>, routineId: String?, from: LocalDate): Program = copy(
    effectiveFrom = from,
    routines = routines.map { if (it.id == routineId) it.copy(exercises = changes.fold(it.exercises) { list, change -> change.apply(list) }) else it },
)

internal fun changesFrom(workout: Workout, routine: Routine): List<ProgramChange> = buildList {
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
                list.map { if (it.id == plan.id) it.copy(exerciseId = now.exerciseId, exercise = now.exercise) else it }
            })
        }
        val sets = now.asPlanned()
        if (sets.map { it.type } != plan.sets.map { it.type }) {
            add(ProgramChange("${now.exercise.name}: ${setCount(sets)} instead of ${setCount(plan.sets)}") { list ->
                list.map { if (it.id == plan.id) it.copy(sets = sets) else it }
            })
        }
    }

    for ((place, extra) in workout.exercises.withIndex()) {
        if (extra.planId != null || extra.sets.none { it.doneAt != null }) continue
        val new = PlannedExercise(newId(), extra.exerciseId, extra.exercise, extra.asPlanned())
        val before = workout.exercises.take(place).mapNotNull { it.planId }
        add(ProgramChange("Add ${extra.exercise.name}, ${setCount(new.sets)}") { list ->
            val after = list.indexOfLast { it.id in before } + 1
            list.take(after) + new + list.drop(after)
        })
    }

    val order = workout.exercises.mapNotNull { it.planId }
    val oldOrder = planned.map { it.id }.filter { it in done }
    val together = workout.blocks.map { block -> block.mapNotNull { it.planId } }.pairs()
    val oldTogether = Workout(workout.day, workout.at, null, "x", null, null, null, null, planned.filter { it.id in done }.map {
        WorkoutExercise(it.id, it.id, it.exerciseId, it.exercise, it.superset, null, null, emptyList())
    }).blocks.map { block -> block.mapNotNull { it.planId } }.pairs()
    if (order != oldOrder || together != oldTogether) {
        val text = if (together == oldTogether) "This order of exercises" else "These supersets"
        add(ProgramChange(text) { list ->
            val inOrder = order.mapNotNull { id -> list.firstOrNull { it.id == id } }.iterator()
            // Even and odd numbers keep the supersets of this workout apart from those of exercises that weren't in it.
            list.map { if (it.id in done) inOrder.next().let { next -> next.copy(superset = done.getValue(next.id).superset?.times(2)) } else it.copy(superset = it.superset?.times(2)?.plus(1)) }
        })
    }
}

/** Which exercises are done in turns, however their supersets are numbered. */
private fun List<List<String>>.pairs() = flatMap { it.zipWithNext() }.toSet()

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
