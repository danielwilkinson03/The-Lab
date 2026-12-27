package com.thelab.core.data

import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/*
 * Questions about lifting that more than one screen asks. History and records add their sums here too, so that
 * Claude gets the same answers as the screens.
 */

/** The sets that were really done, each with its exercise, in the order of the workout. */
val Workout.doneSets: List<Pair<WorkoutExercise, WorkoutSet>>
    get() = exercises.flatMap { exercise -> exercise.sets.filter { it.doneAt != null }.map { exercise to it } }

/** The app's own cardio exercises from before [Exercise.cardio] was saved with each workout. */
private val CARDIO_BEFORE = setOf(
    "treadmill-run", "treadmill-walk", "outdoor-run", "outdoor-walk", "sprint", "ruck", "exercise-bike", "outdoor-bike-ride", "fan-bike",
    "rowing-machine", "ski-machine", "elliptical", "stair-climber", "swim", "battle-ropes", "jumping-jacks", "jump-rope",
).map { "std-$it" }.toSet()

val WorkoutExercise.isCardio: Boolean get() = exercise.cardio || exerciseId in CARDIO_BEFORE
val PlannedExercise.isCardio: Boolean get() = exercise.cardio || exerciseId in CARDIO_BEFORE

/** Whether its working sets count for its muscles. Carries are lifting, but measured in distance. */
val WorkoutExercise.countsForMuscles: Boolean get() = !isCardio && exercise.tracking != Tracking.DISTANCE_TIME
val PlannedExercise.countsForMuscles: Boolean get() = !isCardio && exercise.tracking != Tracking.DISTANCE_TIME

/** False for only a run or a ride, which takes no workout's place and doesn't keep up strength. */
val Workout.hasLifting: Boolean get() = doneSets.any { (exercise, _) -> !exercise.isCardio }

/** False for a routine with only cardio in it. */
val Routine.hasLifting: Boolean get() = exercises.isEmpty() || exercises.any { !it.isCardio }

/** When it started. `null` for exactly noon, which a workout brought over without a time gets, as a weigh-in filled in later does. */
val Workout.startTime: LocalTime? get() = at.toLocalTime().takeIf { it != LocalTime.NOON }

/** True for a set that belongs to the one before it, so that it is never a set of its own. */
val SetType.goesOn: Boolean get() = this == SetType.DROP || this == SetType.REST_PAUSE

/** The exercises, with those that are done in turns together. Most have a block to themselves. */
val Workout.blocks: List<List<WorkoutExercise>>
    get() = buildList<MutableList<WorkoutExercise>> {
        for (exercise in exercises) {
            if (exercise.superset != null && lastOrNull()?.last()?.superset == exercise.superset) last() += exercise else add(mutableListOf(exercise))
        }
    }

/**
 * Every set in the order it is meant to be done. A superset starts with everyone's warm-ups, and then takes one set
 * of each in turn. A drop set stays right behind the set it goes on from.
 */
val Workout.setsInOrder: List<Pair<WorkoutExercise, WorkoutSet>>
    get() = blocks.flatMap { block ->
        val turns = block.map { exercise ->
            val sets = mutableListOf<MutableList<WorkoutSet>>()
            for (set in exercise.sets) if (set.type.goesOn && sets.isNotEmpty()) sets.last() += set else sets += mutableListOf(set)
            exercise to sets.partition { it.first().type == SetType.WARM_UP }
        }
        val warmUps = turns.flatMap { (exercise, sets) -> sets.first.flatten().map { exercise to it } }
        val rounds = (0 until turns.maxOf { (_, sets) -> sets.second.size }).flatMap { round ->
            turns.flatMap { (exercise, sets) -> sets.second.getOrNull(round).orEmpty().map { exercise to it } }
        }
        warmUps + rounds
    }

/**
 * What to do now: the first set still to do after the last one that was done, or else one that was skipped. Warm-ups
 * that were added once the superset was going on come before the exercise's first set.
 */
val Workout.nextSet: Pair<WorkoutExercise, WorkoutSet>?
    get() {
        val sets = setsInOrder
        val last = sets.indices.filter { sets[it].second.doneAt != null }.maxWithOrNull(compareBy({ sets[it].second.doneAt!!.toInstant() }, { it }))
        val (exercise, next) = (sets.drop((last ?: -1) + 1) + sets).firstOrNull { (_, set) -> set.doneAt == null } ?: return null
        val open = exercise.sets.drop(exercise.sets.indexOfLast { it.doneAt != null } + 1)
        return exercise to (open.firstOrNull { it.type == SetType.WARM_UP } ?: next)
    }

/** True when [set] has all its numbers, so that one tap can mark it as done. */
fun WorkoutExercise.isReady(set: WorkoutSet): Boolean = when (exercise.tracking) {
    Tracking.WEIGHT_REPS -> set.reps != null && (set.weightG != null || exercise.equipment in setOf(Equipment.BAND, Equipment.OTHER))
    Tracking.BODYWEIGHT_REPS -> set.reps != null
    Tracking.TIME -> set.seconds != null
    Tracking.DISTANCE_TIME -> set.distanceCm != null || set.seconds != null
}

/** How an unfinished workout is saved. Quotes in a name are saved differently, so a name can never look like this. */
private const val GOING_ON = "\"ended_at\":null"

/** The workout that is going on, or the last one started if there are several. */
fun Reader.workoutInProgress(): Record<Workout>? = newestWith(WORKOUT, GOING_ON, 1).firstOrNull()

/** Finished workouts that have this exercise, newest first. The sets in them may still not be done. */
fun Reader.workoutsWith(exerciseId: String, limit: Int): List<Record<Workout>> =
    newestWith(WORKOUT, "\"exercise_id\":\"$exerciseId\"", limit, without = GOING_ON)

/**
 * Without the workouts that were made easier for a day, for anything that looks at how a lift is going. All of them if
 * there are no others.
 */
fun List<Workout>.withoutEasier(): List<Workout> = filterNot { it.easier }.ifEmpty { this }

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
 * rest day and without a program. During a [LifePause] fixed weekdays are empty, and the next in line stays the next.
 * It is only a suggestion, because any routine can be done on any day. A routine that was moved from [day] to another
 * one isn't in it, and [oneTimeWorkouts] has the workout it became.
 */
fun Reader.routinesFor(day: LocalDate): List<Routine> {
    val program = activeProgram(day)?.data ?: return emptyList()
    return when (program.order) {
        Program.Order.NEXT_IN_LINE -> listOfNotNull(nextInLine(program, day))
        Program.Order.WEEKDAYS -> program.withoutMoved(day, preferences().weekStartsOn, standstill(), all(PLANNED_WORKOUT).map { it.data })
    }
}

private fun Program.withoutMoved(day: LocalDate, weekStart: WeekStart, off: Standstill, oneTime: List<PlannedWorkout>): List<Routine> {
    val planned = plannedOn(day, weekStart, off).ifEmpty { return emptyList() }
    val moved = oneTime.filter { it.movedFrom == day && it.programId == programId }.map { it.routineId }
    return planned.filter { it.id !in moved }
}

/** What a program with fixed days has on [day], with the workouts that were moved there or take a routine's place. */
fun Reader.routinesOn(program: Program, day: LocalDate, weekStart: WeekStart, off: Standstill): List<Routine> =
    program.routinesOn(day, weekStart, off, all(PLANNED_WORKOUT).map { it.data })

private fun Program.routinesOn(day: LocalDate, weekStart: WeekStart, off: Standstill, oneTime: List<PlannedWorkout>): List<Routine> {
    val movedHere = oneTime.filter { it.day == day && it.programId == programId }.map { it.routineId }
    return (routines.filter { it.id in movedHere } + withoutMoved(day, weekStart, off, oneTime)).distinctBy { it.id }
}

/** One that wasn't done stays in sight this long. The relay uses the same number, in lifting.ts. */
private const val DAYS_KEPT = 7L

/** Workouts planned for one day that nobody started yet, first the ones whose day comes first. The last week's are still in it. */
fun Reader.oneTimeWorkouts(today: LocalDate): List<Record<PlannedWorkout>> =
    all(PLANNED_WORKOUT).filter { it.data.day >= today.minusDays(DAYS_KEPT) && !wasStarted(it) }

/** Whether a workout was made from it. Before `planned_id` was there, only the exercises said so. */
fun Reader.wasStarted(planned: Record<PlannedWorkout>): Boolean =
    newestWith(WORKOUT, "\"planned_id\":\"${planned.id}\"", 1).isNotEmpty() ||
        planned.data.exercises.any { newestWith(WORKOUT, "\"plan_id\":\"${it.id}\"", 1).isNotEmpty() }

/** On a rest day of a program with fixed days: the next day after [day] that has something planned, and what. */
fun Reader.nextPlannedDay(day: LocalDate): Pair<LocalDate, List<Routine>>? {
    val program = activeProgram(day)?.data?.takeIf { it.order == Program.Order.WEEKDAYS } ?: return null
    val weekStart = preferences().weekStartsOn
    val off = standstill()
    // One week more than the cycle, because a lighter week can put it off.
    return (1L..7L * (program.cycleWeeks + 1)).asSequence().map { day.plusDays(it) }.map { it to routinesOn(program, it, weekStart, off) }.firstOrNull { it.second.isNotEmpty() }
}

/**
 * The days in the range that a program with fixed days had something for, going by the program followed at the time and
 * by where each workout was planned then. So a day that is over stays what it was, also when its workout moves on later.
 * A day with only cardio isn't one.
 */
fun Reader.plannedDays(from: LocalDate, to: LocalDate): Set<LocalDate> {
    val followed = all(ACTIVE_PROGRAM).map { it.data }
    val versions = all(PROGRAM).map { it.data }
    if (versions.none { it.order == Program.Order.WEEKDAYS }) return emptySet()
    val weekStart = preferences().weekStartsOn
    val off = standstill()
    val oneTime = PlannedAtTheTime(this)
    return from.daysThrough(to).filter { day ->
        val id = followed.lastOrNull { it.effectiveFrom <= day }?.programId ?: return@filter false
        val program = versions.lastOrNull { it.programId == id && it.effectiveFrom <= day }
        program != null && !program.archived && program.order == Program.Order.WEEKDAYS &&
            program.routinesOn(day, weekStart, off, oneTime.on(day)).any { it.hasLifting }
    }.toSet()
}

/** Workouts planned for one day, as they were at the end of any day. The list of automatic changes knows what moved when. */
private class PlannedAtTheTime(reader: Reader) {
    private class Step(val day: LocalDate, val id: String, val before: PlannedWorkout?)

    private val now = reader.all(PLANNED_WORKOUT).associate { it.id to it.data }

    /** Every move and every undo of one, oldest first, with what was planned before it. */
    private val steps = reader.newestWith(AUTOMATIC_CHANGE, "\"kind\":\"${PLANNED_WORKOUT.name}\"", Int.MAX_VALUE).asReversed().flatMap { (_, _, change) ->
        change.touched.filter { it.kind == PLANNED_WORKOUT.name }.flatMap { (_, id, before, after) ->
            listOfNotNull(change.at to before, change.undoneAt?.let { it to after }).map { (at, json) -> at to Step(at.toLocalDate(), id, json?.let { PLANNED_WORKOUT.fromJson(it.toString()) }) }
        }
    }.sortedBy { (at, _) -> at.toInstant() }.map { it.second }

    fun on(day: LocalDate): List<PlannedWorkout> {
        val later = steps.filter { it.day > day }.ifEmpty { return now.values.toList() }
        // The first change after that day says what there was until then.
        return (now + later.asReversed().associate { it.id to it.before }).values.filterNotNull()
    }
}

/** What the program itself has on a day, before anything was moved. Only for one with fixed days. */
fun Program.plannedOn(day: LocalDate, weekStart: WeekStart, off: Standstill): List<Routine> {
    if (off.pauses.cover(day)) return emptyList()
    val week = weekOn(day, weekStart, off)
    return routines.filter { day.dayOfWeek in it.weekdays && (it.week == null || it.week == week) }
}

/**
 * Follows the last one that was really done. One that is no longer in the program is skipped over, and so are those of
 * a lighter week that is over: the program goes on where it was before.
 */
private fun Reader.nextInLine(program: Program, day: LocalDate): Routine? {
    val places = program.routines.withIndex().associate { (place, routine) -> routine.id to place }
    val over = lighterWeeks().filter { it.lastDay < day }
    val last = newestWith(WORKOUT, "\"program_id\":\"${program.programId}\"", 100, without = GOING_ON)
        .firstOrNull { (_, _, workout) -> workout.routineId in places && workout.doneSets.isNotEmpty() && over.none { workout.day in it } }
        ?: return program.routines.firstOrNull()
    return program.routines[(places.getValue(last.data.routineId!!) + 1) % program.routines.size]
}

/**
 * Which week of its cycle a program with fixed days is in on [day], from 1. Weeks start on the day the owner chose in
 * Settings. The cycle stands still for each week that was taken [off], so none of its weeks is lost to one.
 */
fun Program.weekOn(day: LocalDate, weekStart: WeekStart, off: Standstill): Int {
    val start = cycleStart?.weekStart(weekStart) ?: return 1
    val stoodStill = off.weeksBefore(day, since = start, weekStart)
    return Math.floorMod(ChronoUnit.WEEKS.between(start, day.weekStart(weekStart)) - stoodStill, cycleWeeks) + 1
}

/** Moves the start of the cycle so that [day] is in its week number [week]. */
fun Program.withWeekNow(week: Int, day: LocalDate, weekStart: WeekStart, off: Standstill): Program {
    require(week in 1..cycleWeeks) { "that week isn't in the cycle" }
    return generateSequence(0L) { it + 1 }.map { copy(cycleStart = day.minusWeeks(it)) }.first { it.weekOn(day, weekStart, off) == week }
}
