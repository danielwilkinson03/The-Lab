package com.thelab.workouts.program

import com.thelab.core.data.ACTIVE_PROGRAM
import com.thelab.core.data.ActiveProgram
import com.thelab.core.data.Editor
import com.thelab.core.data.Exercise
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.goesOn
import com.thelab.core.data.newId
import com.thelab.core.data.programs
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.library.LibraryExercise
import java.time.LocalDate

/*
 * Every change to a program. The functions on Program and Routine only give back a changed copy, and nothing is saved
 * until saveProgram. Workouts have their own copy of the plan, so none of this can touch one.
 */

/** Adds a version that applies from [today]. Does nothing when the program already is like this. */
fun Editor.saveProgram(program: Program, today: LocalDate) {
    val tidy = program.tidy()
    val latest = all(PROGRAM).lastOrNull { it.data.programId == program.programId }?.data
    // Never before the last version, or that one would win after flying to an earlier time zone.
    val from = maxOf(today, latest?.effectiveFrom ?: today)
    if (latest != tidy.copy(effectiveFrom = latest?.effectiveFrom ?: from)) addVersion(PROGRAM, tidy.copy(effectiveFrom = from))
}

/**
 * Changes one planned exercise from [today] on, such as after a workout. [change] gives `null` to take it out.
 *
 * @return false when the program or the exercise in it is gone, and nothing was changed.
 */
fun Editor.changePlanned(programId: String, planId: String, today: LocalDate, change: (PlannedExercise) -> PlannedExercise?): Boolean {
    val program = programs(today).firstOrNull { it.data.programId == programId }?.data ?: return false
    val routine = program.routines.firstOrNull { routine -> routine.exercises.any { it.id == planId } } ?: return false
    saveProgram(program.with(routine.copy(exercises = routine.exercises.mapNotNull { if (it.id == planId) change(it) else it })), today)
    return true
}

/** Makes [programId] the program the owner follows, or none when it is `null`. */
fun Editor.follow(programId: String?, today: LocalDate) {
    val latest = all(ACTIVE_PROGRAM).lastOrNull()?.data
    if (latest?.programId == programId) return
    addVersion(ACTIVE_PROGRAM, ActiveProgram(maxOf(today, latest?.effectiveFrom ?: today), programId))
}

/** [program] with the library's own version of each exercise, where it still has one. */
internal fun Reader.withLibrary(library: ExerciseLibrary, program: Program): Program {
    val found = program.routines.flatMap { it.exercises }.map { it.exerciseId }.distinct().associateWith { library.find(this, it)?.exercise }
    return program.copy(
        routines = program.routines.map { routine ->
            routine.copy(exercises = routine.exercises.map { it.copy(exercise = found[it.exerciseId] ?: it.exercise) })
        },
    )
}

internal fun newProgram(today: LocalDate, name: String) = Program(today, newId(), name, Program.Order.NEXT_IN_LINE, emptyList())

/** A program of its own that starts out the same. */
internal fun Program.copied() = copy(programId = newId(), name = "$name copy", archived = false, routines = routines.map { it.copied(it.name) })

internal fun Program.with(routine: Routine) = copy(routines = routines.map { if (it.id == routine.id) routine else it })

internal fun Program.without(routineId: String) = copy(routines = routines.filter { it.id != routineId })

internal fun Program.withNewRoutine() = copy(routines = routines + Routine(newId(), freeName("Workout A"), emptyList()))

/** Puts a copy right after the original. The copy of "Push A" is "Push B". */
internal fun Program.withCopyOf(routineId: String): Program {
    val place = routines.indexOfFirst { it.id == routineId }
    val copy = routines[place].let { it.copied(freeName(it.name)) }
    return copy(routines = routines.take(place + 1) + copy + routines.drop(place + 1))
}

private fun Routine.copied(name: String) = copy(id = newId(), name = name, exercises = exercises.map { it.copy(id = newId()) })

private fun Program.freeName(name: String): String {
    val taken = routines.map { it.name }.toSet()
    if (name !in taken) return name
    val letter = Regex("(.* )([A-Z])").matchEntire(name)
    val lettered = letter?.let { found -> (found.groupValues[2][0]..'Z').map { found.groupValues[1] + it } }.orEmpty()
    return (lettered.asSequence() + "$name copy" + generateSequence(2) { it + 1 }.map { "$name copy $it" }).first { it !in taken }
}

private val WEEK_IN_NAME = Regex("(.*) · week (\\d+)")

private fun Routine.weekInName() = WEEK_IN_NAME.matchEntire(name)?.groupValues?.get(2)?.toIntOrNull()

/** How many weeks the program is written out for. One in line has no weeks of its own, so there they are in the names. */
internal val Program.weeks: Int
    get() = if (order == Program.Order.WEEKDAYS) cycleWeeks else routines.maxOfOrNull { it.weekInName() ?: 1 } ?: 1

/** Adds a week that starts out like the last one, for a block or a deload. [weekNow] keeps its number. */
internal fun Program.withWeekAdded(today: LocalDate, weekNow: Int): Program {
    val last = weeks
    if (order == Program.Order.WEEKDAYS) {
        val old = if (last == 1) routines.map { it.copy(week = 1) } else routines
        val new = old.filter { it.week == last }.map { it.copied(it.name).copy(week = last + 1) }
        return copy(routines = old + new, cycleWeeks = last + 1).withWeekNow(weekNow, today)
    }
    val old = if (last == 1) routines.map { it.copy(name = it.name.removeWeek() + " · week 1") } else routines
    return copy(routines = old + old.filter { it.weekInName() == last }.map { it.copied("${it.name.removeWeek()} · week ${last + 1}") })
}

internal fun Program.withLastWeekRemoved(today: LocalDate, weekNow: Int): Program {
    val last = weeks
    if (last == 1) return this
    if (order == Program.Order.WEEKDAYS) {
        val left = routines.filter { it.week != last }
        if (last == 2) return copy(routines = left.map { it.copy(week = null) }, cycleWeeks = 1, cycleStart = null)
        return copy(routines = left, cycleWeeks = last - 1).withWeekNow(minOf(weekNow, last - 1), today)
    }
    val left = routines.filter { it.weekInName() != last }
    return copy(routines = if (last == 2) left.map { it.copy(name = it.name.removeWeek()) } else left)
}

private fun String.removeWeek() = WEEK_IN_NAME.matchEntire(this)?.groupValues?.get(1) ?: this

/** Shifts the cycle so that [today] is in week [week]. */
internal fun Program.withWeekNow(week: Int, today: LocalDate) = copy(cycleStart = today.minusWeeks(week - 1L))

/** Moves one place up or down. */
internal fun <T> List<T>.moved(place: Int, down: Boolean): List<T> {
    val to = if (down) place + 1 else place - 1
    if (place !in indices || to !in indices) return this
    return toMutableList().apply { add(to, removeAt(place)) }
}

/** An exercise moves past a whole superset at once. One inside a superset leaves it at the edge, and moves on after that. */
internal fun Routine.withExerciseMoved(place: Int, down: Boolean): Routine {
    val step = if (down) 1 else -1
    val moving = exercises[place]
    val next = exercises.getOrNull(place + step)
    if (moving.superset != null && moving.superset != next?.superset) {
        return copy(exercises = exercises.map { if (it.id == moving.id) it.copy(superset = null) else it }.withTidySupersets())
    }
    if (next == null) return this
    var to = place + step
    if (moving.superset == null && next.superset != null) while (exercises.getOrNull(to + step)?.superset == next.superset) to += step
    return copy(exercises = exercises.toMutableList().apply { add(to, removeAt(place)) }.withTidySupersets())
}

/** Whether the exercise at [place] is done in turns with the one after it. */
internal fun Routine.isLinked(place: Int) = exercises[place].superset != null && exercises.getOrNull(place + 1)?.superset == exercises[place].superset

internal fun Routine.withLink(place: Int, linked: Boolean): Routine {
    val links = exercises.indices.map { if (it == place) linked && it < exercises.lastIndex else isLinked(it) }
    var number = 1
    return copy(
        exercises = exercises.mapIndexed { i, exercise ->
            val after = i > 0 && links[i - 1]
            exercise.copy(superset = if (after || links[i]) number else null).also { if (!links[i]) number++ }
        }.withTidySupersets(),
    )
}

internal fun Routine.without(planId: String) = copy(exercises = exercises.filter { it.id != planId }.withTidySupersets())

/** Numbers supersets from 1. An exercise left on its own isn't one anymore. */
private fun List<PlannedExercise>.withTidySupersets(): List<PlannedExercise> {
    var number = 0
    return mapIndexed { i, exercise ->
        val withLast = exercise.superset != null && getOrNull(i - 1)?.superset == exercise.superset
        val withNext = exercise.superset != null && getOrNull(i + 1)?.superset == exercise.superset
        if (withNext && !withLast) number++
        exercise.copy(superset = number.takeIf { withLast || withNext })
    }
}

/** Starts with the sets this exercise already has elsewhere in the program, or else with common ones. */
internal fun Program.withExerciseAdded(routineId: String, picked: LibraryExercise): Program {
    val same = routines.flatMap { it.exercises }.lastOrNull { it.exerciseId == picked.id }
    val new = PlannedExercise(newId(), picked.id, picked.exercise, same?.sets ?: usualSets(picked.exercise), restS = same?.restS, progression = same?.progression)
    return with(routines.first { it.id == routineId }.let { it.copy(exercises = it.exercises + new) })
}

/** Keeps the sets, unless the new exercise counts something else. */
internal fun PlannedExercise.swapped(picked: LibraryExercise) = copy(
    exerciseId = picked.id,
    exercise = picked.exercise,
    // A step that suits a squat is far too much for a curl.
    progression = null,
    sets = if (picked.exercise.countsReps == exercise.countsReps && (exercise.countsReps || picked.exercise.tracking == exercise.tracking)) sets else usualSets(picked.exercise),
)

internal val Exercise.countsReps get() = tracking == Tracking.WEIGHT_REPS || tracking == Tracking.BODYWEIGHT_REPS

private fun usualSets(exercise: Exercise) = List(3) { if (exercise.countsReps) PlannedSet(repsMin = 8, repsMax = 12) else PlannedSet() }

/**
 * Sets that are the same and follow each other, for one line on screen.
 *
 * @property sets one set, with the drop or rest-pause sets that go on from it.
 * @property place of its first set in the exercise.
 */
internal data class SetBlock(val count: Int, val sets: List<PlannedSet>, val place: Int) {
    val size get() = count * sets.size
    val all get() = List(count) { sets }.flatten()
}

internal fun List<PlannedSet>.blocks(): List<SetBlock> {
    val whole = mutableListOf<MutableList<PlannedSet>>()
    for (set in this) if (set.type.goesOn && whole.isNotEmpty()) whole.last() += set else whole += mutableListOf(set)
    val blocks = mutableListOf<SetBlock>()
    var place = 0
    for (sets in whole) {
        val last = blocks.lastOrNull()
        if (last?.sets == sets) blocks[blocks.lastIndex] = last.copy(count = last.count + 1) else blocks += SetBlock(1, sets, place)
        place += sets.size
    }
    return blocks
}

/** The lower number of reps first, however they were typed. */
internal fun PlannedSet.tidy(): PlannedSet {
    val (min, max) = repsMin to repsMax
    return if (min != null && max != null && min > max) copy(repsMin = max, repsMax = min) else this
}

/** What is saved: only what fits the program's order, with every name filled in. */
internal fun Program.tidy(): Program {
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
