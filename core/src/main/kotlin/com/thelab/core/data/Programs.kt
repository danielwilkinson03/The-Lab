package com.thelab.core.data

import java.time.LocalDate

/*
 * Saving a program. The editor, "from now on" in a workout and a suggestion from Claude that was approved all end
 * here. Workouts have their own copy of the plan, so none of this can touch one.
 */

/** Adds a version that applies from [today]. Does nothing when the program already is like this. */
fun Editor.saveProgram(program: Program, today: LocalDate) {
    val tidy = program.tidy()
    val latest = all(PROGRAM).lastOrNull { it.data.programId == program.programId }?.data
    // Never before the last version, or that one would win after flying to an earlier time zone.
    val from = maxOf(today, latest?.effectiveFrom ?: today)
    if (latest != tidy.copy(effectiveFrom = latest?.effectiveFrom ?: from)) addVersion(PROGRAM, tidy.copy(effectiveFrom = from))
}

/** Makes [programId] the program the owner follows, or none when it is `null`. A switch planned with a later phase stays planned. */
fun Editor.follow(programId: String?, today: LocalDate) {
    val planned = all(GOAL).map { it.data.effectiveFrom }.filter { it > today }.toSet()
    // One from after today that no phase planned is there because the owner flew to an earlier time zone.
    val latest = all(ACTIVE_PROGRAM).lastOrNull { it.data.effectiveFrom !in planned }?.data
    if (latest?.programId == programId) return
    addVersion(ACTIVE_PROGRAM, ActiveProgram(maxOf(today, latest?.effectiveFrom ?: today), programId))
}

/** The lower number of reps first, however they were typed. */
fun PlannedSet.tidy(): PlannedSet {
    val (min, max) = repsMin to repsMax
    return if (min != null && max != null && min > max) copy(repsMin = max, repsMax = min) else this
}

/** What is saved: only what fits the program's order, with every name filled in. */
fun Program.tidy(): Program {
    val fixedDays = order == Program.Order.WEEKDAYS
    val cycle = fixedDays && cycleWeeks > 1
    return copy(
        name = name.trim(),
        cycleWeeks = if (cycle) cycleWeeks else 1,
        cycleStart = cycleStart.takeIf { cycle },
        routines = routines.mapIndexed { i, routine ->
            routine.copy(
                name = routine.name.trim().ifEmpty { "Workout ${i + 1}" },
                note = routine.note?.trim()?.ifEmpty { null },
                weekdays = if (fixedDays) routine.weekdays.sorted() else emptyList(),
                week = routine.week.takeIf { cycle },
                exercises = routine.exercises.withTidySupersets().map { exercise ->
                    exercise.copy(note = exercise.note?.trim()?.ifEmpty { null }, sets = exercise.sets.map(PlannedSet::tidy))
                },
            )
        },
    )
}

/** Numbers supersets from 1. An exercise left on its own isn't one anymore. */
fun List<PlannedExercise>.withTidySupersets(): List<PlannedExercise> {
    var number = 0
    return mapIndexed { i, exercise ->
        val withLast = exercise.superset != null && getOrNull(i - 1)?.superset == exercise.superset
        val withNext = exercise.superset != null && getOrNull(i + 1)?.superset == exercise.superset
        if (withNext && !withLast) number++
        exercise.copy(superset = number.takeIf { withLast || withNext })
    }
}
