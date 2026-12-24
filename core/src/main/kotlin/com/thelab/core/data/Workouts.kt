package com.thelab.core.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/*
 * Questions about lifting that more than one screen asks. History and records add their sums here too, so that
 * Claude gets the same answers as the screens.
 */

/** The sets that were really done, each with its exercise, in the order of the workout. */
val Workout.doneSets: List<Pair<WorkoutExercise, WorkoutSet>>
    get() = exercises.flatMap { exercise -> exercise.sets.filter { it.doneAt != null }.map { exercise to it } }

/** How an unfinished workout is saved. Quotes in a name are saved differently, so a name can never look like this. */
private const val GOING_ON = "\"ended_at\":null"

/** The workout that is going on, or the last one started if there are several. */
fun Reader.workoutInProgress(): Record<Workout>? = newestWith(WORKOUT, GOING_ON, 1).firstOrNull()

/** Finished workouts that have this exercise, newest first. The sets in them may still not be done. */
fun Reader.workoutsWith(exerciseId: String, limit: Int): List<Record<Workout>> =
    newestWith(WORKOUT, "\"exercise_id\":\"$exerciseId\"", limit, without = GOING_ON)

/** The owner's gyms by name, so that changing one doesn't move it. */
fun Reader.gyms(): List<Record<Gym>> = all(GYM).sortedWith(compareBy({ it.data.name.lowercase() }, { it.id }))

/** Where the owner most likely trains next: the gym of the last workout that has one, or else the first in the list. */
fun Reader.usualGym(): Record<Gym>? {
    val gyms = gyms()
    if (gyms.size <= 1) return gyms.firstOrNull()
    val recent = newestWith(WORKOUT, "\"gym_id\":\"", 50).firstNotNullOfOrNull { workout -> gyms.firstOrNull { it.id == workout.data.gymId } }
    return recent ?: gyms.first()
}

/** The version of every program that applies on [day], archived ones included. */
fun Reader.programs(day: LocalDate): List<Record<Program>> =
    all(PROGRAM).filter { it.data.effectiveFrom <= day }.associateBy { it.data.programId }.values.toList()

/** The program the owner follows on [day]. One that was put away is no longer followed. */
fun Reader.activeProgram(day: LocalDate): Record<Program>? {
    val id = inForce(ACTIVE_PROGRAM, day)?.data?.programId ?: return null
    return programs(day).firstOrNull { it.data.programId == id && !it.data.archived }
}

/**
 * What the active program has for [day]: the next one in line, or everything planned for that weekday. Empty on a
 * rest day and without a program. It is only a suggestion, because any routine can be done on any day.
 */
fun Reader.routinesFor(day: LocalDate): List<Routine> {
    val program = activeProgram(day)?.data ?: return emptyList()
    return when (program.order) {
        Program.Order.NEXT_IN_LINE -> listOfNotNull(nextInLine(program))
        Program.Order.WEEKDAYS -> program.plannedOn(day, preferences().weekStartsOn)
    }
}

/** On a rest day of a program with fixed days: the next day after [day] that has something planned, and what. */
fun Reader.nextPlannedDay(day: LocalDate): Pair<LocalDate, List<Routine>>? {
    val program = activeProgram(day)?.data?.takeIf { it.order == Program.Order.WEEKDAYS } ?: return null
    val weekStart = preferences().weekStartsOn
    return (1L..7L * program.cycleWeeks).asSequence().map { day.plusDays(it) }.map { it to program.plannedOn(it, weekStart) }.firstOrNull { it.second.isNotEmpty() }
}

private fun Program.plannedOn(day: LocalDate, weekStart: WeekStart): List<Routine> {
    val week = weekOn(day, weekStart)
    return routines.filter { day.dayOfWeek in it.weekdays && (it.week == null || it.week == week) }
}

/** Follows the last one that was really done. One that is no longer in the program is skipped over. */
private fun Reader.nextInLine(program: Program): Routine? {
    val places = program.routines.withIndex().associate { (place, routine) -> routine.id to place }
    val last = newestWith(WORKOUT, "\"program_id\":\"${program.programId}\"", 100, without = GOING_ON)
        .firstOrNull { (_, _, workout) -> workout.routineId in places && workout.doneSets.isNotEmpty() }
        ?: return program.routines.firstOrNull()
    return program.routines[(places.getValue(last.data.routineId!!) + 1) % program.routines.size]
}

/** Which week of its cycle a program with fixed days is in on [day], from 1. Weeks start on the day the owner chose in Settings. */
fun Program.weekOn(day: LocalDate, weekStart: WeekStart): Int {
    val start = cycleStart ?: return 1
    val firstDay = TemporalAdjusters.previousOrSame(weekStart.day)
    return Math.floorMod(ChronoUnit.WEEKS.between(start.with(firstDay), day.with(firstDay)), cycleWeeks) + 1
}
