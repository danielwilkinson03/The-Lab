package com.thelab.workouts.missed

import com.thelab.core.data.AutoMode
import com.thelab.core.data.Automation
import com.thelab.core.data.Editor
import com.thelab.core.data.Muscle
import com.thelab.core.data.PLANNED_WORKOUT
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.PlannedWorkout
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.SetGoals
import com.thelab.core.data.SetType
import com.thelab.core.data.Standstill
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.Workout
import com.thelab.core.data.activeProgram
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.cover
import com.thelab.core.data.daysThrough
import com.thelab.core.data.doneSets
import com.thelab.core.data.hasLifting
import com.thelab.core.data.isCardio
import com.thelab.core.data.modeOf
import com.thelab.core.data.newId
import com.thelab.core.data.plannedOn
import com.thelab.core.data.preferences
import com.thelab.core.data.routinesFor
import com.thelab.core.data.setGoals
import com.thelab.core.data.standstill
import com.thelab.core.data.wasStarted
import com.thelab.core.data.weekStart
import com.thelab.core.data.workoutInProgress
import com.thelab.workouts.setgoals.extraSetsAt
import com.thelab.workouts.setgoals.withMoreSets
import com.thelab.workouts.setgoals.workingSets
import com.thelab.workouts.timebox.LARGE
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/*
 * Finds a new place for workouts that were missed, in what is left of the week. Only for programs with fixed days: one
 * that is in line waits by itself. The program never changes. docs/WORKOUTS.md has the rules in words.
 */

val MISSED_WORKOUTS = Automation(
    id = "missed-workouts",
    label = "Missed workouts",
    description = "Moves a workout you missed to another day of the week, or adds its most important sets to the workouts you have left. Only for programs with fixed days.",
)

/** Each muscle gets at least this share of its week's sets, where there is room for it. */
private const val ENOUGH_PERCENT = 80

/** More than this makes a workout too long. */
private const val MOST_EXTRA_SETS = 6

/** Of one exercise in one workout. */
private const val MOST_SETS_ADDED = 3

/** Training this many days in a row is fine, also when the program itself never does. */
private const val DAYS_IN_A_ROW = 3

/**
 * A workout of the program and the day it is on now.
 *
 * @property planned is there when it was moved or replaced before.
 * @property extraSets what the app adds or takes away once it starts, by the id in the program. It is counted here, but
 *     never saved with a workout that moves, because it would be added twice.
 */
internal data class Due(
    val day: LocalDate, val programId: String, val routineId: String, val name: String, val note: String?,
    val exercises: List<PlannedExercise>, val planned: Record<PlannedWorkout>?, val extraSets: Map<String, Int> = emptyMap(),
) {
    val asStarted get() = exercises.withMoreSets(extraSets)
}

/** Sets of one exercise from a missed workout. */
internal data class Extra(val from: Due, val exercise: PlannedExercise, val sets: Int)

/** What happens to one workout that is still to come: another day, extra sets, or both. */
internal data class Placed(val due: Due, val day: LocalDate, val extras: List<Extra>)

/** @property got the sets a muscle gets this week, out of [planned] in the program. */
internal data class MuscleWeek(val muscle: Muscle, val got: Int, val planned: Int)

/**
 * A better week.
 *
 * @property missed what wasn't done, oldest first.
 * @property placed only the workouts that change.
 * @property muscles those of the missed workouts, hardest hit first.
 */
internal data class Rearranged(val missed: List<Due>, val placed: List<Placed>, val muscles: List<MuscleWeek>)

/** How to make up for what was missed before [today], or `null` when there is nothing to do or no way to do it. */
internal fun Reader.rearranged(today: LocalDate, declinedOn: LocalDate? = null): Rearranged? {
    if (modeOf(MISSED_WORKOUTS) == AutoMode.OFF || workoutInProgress() != null) return null
    val program = activeProgram(today)?.data?.takeIf { it.order == Program.Order.WEEKDAYS } ?: return null
    val startsOn = preferences().weekStartsOn
    val first = today.weekStart(startsOn)
    val last = first.plusDays(6)
    // A lighter week is there to rest, so nothing is made up for in it.
    val off = standstill()
    if (first.daysThrough(last).any { day -> off.lighter.any { day in it } }) return null
    // While everything is on hold, nothing is asked either.
    if (off.pauses.cover(today)) return null
    // Another program can take over in the middle of the week. Its days are its own.
    val followed = first.daysThrough(last).filter { activeProgram(it)?.data?.programId == program.programId }
    // Whatever was missed before the last answer was part of the question, whether the answer was yes, no or undo.
    val answeredOn = listOfNotNull(declinedOn?.takeIf { it <= today }, automaticChanges(today, 1, MISSED_WORKOUTS).firstOrNull()?.data?.day).maxOrNull()

    val trained = between(WORKOUT, first.minusDays(7), today).map { it.data }.filter { it.doneSets.isNotEmpty() }
    val thisWeek = trained.filter { it.day >= first }
    val oneTime = between(PLANNED_WORKOUT, first, last)
    val goals = setGoals(today)
    val open = first.daysThrough(last).flatMap { dueOn(it, program, oneTime, startsOn, off) }.withoutDone(thisWeek)
        .withExtraSets(program, goals, thisWeek)
    val missed = open.filter { it.day < today && (answeredOn == null || it.day >= answeredOn) }
    if (missed.isEmpty()) return null

    val busy = oneTime.filter { it.data.routineId == null && it.data.day >= today && !wasStarted(it) }.map { it.data.day }.toSet() +
        thisWeek.filter { it.day == today && (it.hasLifting || it.programId != null) }.map { it.day } + first.daysThrough(last).filter { it !in followed }
    val week = Week(today, last, program, startsOn, off, trained, open.filter { it.day >= today }, busy)
    val moved = week.move(missed)
    val left = missed - moved.map { it.due }.toSet()
    val target = followed.flatMap { program.plannedOn(it, startsOn, off) }.groupBy { it.id }.values
        .flatMap { same -> same.flatMapIndexed { place, routine -> routine.exercises.withMoreSets(program.extraSetsAt(place, routine, goals)) } }.setsByMuscle()
    val done = thisWeek.flatMap { it.doneSets }.filter { (exercise, set) -> set.type == SetType.WORKING && !exercise.isCardio }.groupingBy { (exercise, _) -> exercise.exercise.mainMuscle }.eachCount()
    val placed = moved.withExtras(left, target, done, trained)

    val changed = placed.filter { it.day != it.due.day || it.extras.isNotEmpty() }
    if (changed.isEmpty()) return null
    val gets = placed.flatMap { it.due.asStarted }.setsByMuscle()
    val extra = placed.flatMap { it.extras }.groupBy { it.exercise.exercise.mainMuscle }.mapValues { (_, extras) -> extras.sumOf { it.sets } }
    val muscles = missed.flatMap { it.exercises }.setsByMuscle().keys.mapNotNull { muscle ->
        val planned = target[muscle] ?: return@mapNotNull null
        MuscleWeek(muscle, (done[muscle] ?: 0) + (gets[muscle] ?: 0) + (extra[muscle] ?: 0), planned)
    }
    return Rearranged(missed, changed, muscles.sortedBy { it.got.toDouble() / it.planned })
}

/** What the program had for [day] at the time, and still has now. The owner may have moved a routine to another weekday since. */
private fun Reader.dueOn(day: LocalDate, program: Program, oneTime: List<Record<PlannedWorkout>>, startsOn: WeekStart, off: Standstill): List<Due> {
    if (off.pauses.cover(day)) return emptyList() // On hold, so not missed, also when it was moved there.
    val moved = oneTime.filter { it.data.day == day && it.data.programId == program.programId }
        .map { Due(day, program.programId, it.data.routineId!!, it.data.name, it.data.note, it.data.exercises, it) }
    if (activeProgram(day)?.data?.programId != program.programId) return moved
    val atTheTime = routinesFor(day).map { it.id }
    val now = program.plannedOn(day, startsOn, off).filter { it.id in atTheTime && it.exercises.isNotEmpty() && moved.none { due -> due.routineId == it.id } }
    return moved + now.map { Due(day, program.programId, it.id, it.name, it.note, it.exercises, null) }
}

/** Takes off what was done on its day, or later on the owner's own accord. A day with any other workout wasn't missed either, but a run makes up for no lifting. */
private fun List<Due>.withoutDone(workouts: List<Workout>): List<Due> {
    val left = workouts.toMutableList()
    fun List<Due>.unless(done: (Due, Workout) -> Boolean) = filterNot { due -> left.firstOrNull { done(due, it) }?.let(left::remove) == true }
    fun Workout.isFor(due: Due) = programId == due.programId && routineId == due.routineId
    return unless { due, workout -> workout.plannedId != null && workout.plannedId == due.planned?.id }
        .unless { due, workout -> workout.isFor(due) && workout.day == due.day }
        .unless { due, workout -> workout.isFor(due) && workout.day > due.day }
        .unless { due, workout -> workout.day == due.day && (workout.hasLifting || due.exercises.all { it.isCardio }) }
}

private fun List<PlannedExercise>.setsByMuscle(): Map<Muscle, Int> =
    filter { !it.isCardio }.groupBy { it.exercise.mainMuscle }.mapValues { (_, exercises) -> exercises.sumOf { it.workingSets } }.filterValues { it > 0 }

/** Like [Program.extraSetsAt] for each of them, after those [done] this week. */
private fun List<Due>.withExtraSets(program: Program, goals: SetGoals?, done: List<Workout>): List<Due> {
    val places = done.filter { it.programId == program.programId }.groupingBy { it.routineId }.eachCount().toMutableMap()
    return map { due ->
        val routine = program.routines.firstOrNull { it.id == due.routineId } ?: return@map due
        val place = places[due.routineId] ?: 0
        places[due.routineId] = place + 1
        due.copy(extraSets = program.extraSetsAt(place, routine, goals))
    }
}

/** The muscles that need a day of rest before they are trained again. */
private fun List<PlannedExercise>.largeMuscles() = setsByMuscle().keys.filter { it in LARGE }.toSet()

/** What is known about this week and the days around it, to compare ways of moving workouts. */
private class Week(
    private val today: LocalDate, private val last: LocalDate, private val program: Program, private val startsOn: WeekStart,
    private val off: Standstill, trained: List<Workout>, private val coming: List<Due>, private val busy: Set<LocalDate>,
) {
    private val before = trained.groupBy { it.day }.mapValues { (_, workouts) ->
        workouts.flatMap { it.doneSets }.filter { (exercise, _) -> !exercise.isCardio }.map { (exercise, _) -> exercise.exercise.mainMuscle }.filter { it in LARGE }.toSet()
    }
    private val after = last.plusDays(1).daysThrough(last.plusDays(7)).associateWith { program.plannedOn(it, startsOn, off) }
        .filterValues { it.isNotEmpty() }.mapValues { (_, routines) -> routines.flatMap { it.exercises }.largeMuscles() }

    private val asWritten = last.minusDays(6).daysThrough(last).associateWith { program.plannedOn(it, startsOn, off) }
        .filterValues { it.isNotEmpty() }.mapValues { (_, routines) -> routines.flatMap { it.exercises }.largeMuscles() } + after
    private val usualClashes = asWritten.clashes(last)
    private val usualRun = maxOf(asWritten.longestRun(), DAYS_IN_A_ROW)

    /** Workouts that share a day stay together. */
    private val days = coming.groupBy { it.day }.toSortedMap()

    /**
     * Every coming workout, and as many of the [missed] ones as fit without training a large muscle on two days in a
     * row or training too many days in a row, unless the program does so itself. What the owner planned moves only when
     * there is no other way.
     */
    fun move(missed: List<Due>): List<Placed> {
        val units = missed.groupBy { it.day }.values.toList()
        // First all of them, then all but one, and so on.
        val choices = (1 until (1 shl units.size)).map { bits -> units.filterIndexed { i, _ -> bits and (1 shl i) != 0 } }.sortedByDescending { it.size }
        for ((_, sameSize) in choices.groupBy { it.size }) {
            val ways = sameSize.flatMap { ways(it) }.filter { it.isGood() }
            ways.minWithOrNull(bestFirst)?.let { return it }
        }
        return coming.map { Placed(it, it.day, emptyList()) }
    }

    /** Moves the fewest workouts, then keeps muscles apart, then moves the others the least, and then makes up for the missed ones soonest. */
    private val bestFirst = compareBy<List<Placed>>(
        { way -> way.count { it.day != it.due.day && it.due.day >= today } },
        { way -> way.muscles().clashes(last) },
        { way -> way.filter { it.due.day >= today }.sumOf { abs(ChronoUnit.DAYS.between(it.due.day, it.day)) } },
        { way -> way.filter { it.due.day < today }.sumOf { it.day.toEpochDay() } },
    )

    /** The coming workouts stay in the same order. A day with something else on it is left alone. */
    private fun ways(missed: List<List<Due>>): List<List<Placed>> {
        val fixed = days.filterKeys { it in busy }.values.flatten().map { Placed(it, it.day, emptyList()) }
        val movable = days.filterKeys { it !in busy }.values.toList()
        val free = today.daysThrough(last).filter { it !in busy }
        fun place(units: List<List<Due>>, free: List<LocalDate>, inOrder: Boolean): List<List<Pair<List<Due>, LocalDate>>> {
            if (units.isEmpty()) return listOf(emptyList())
            return free.flatMap { day ->
                place(units.drop(1), free.filter { if (inOrder) it > day else it != day }, inOrder).map { listOf(units.first() to day) + it }
            }
        }
        return place(movable, free, inOrder = true).flatMap { coming ->
            place(missed, free - coming.map { it.second }.toSet(), inOrder = false).map { coming + it }
        }.map { way -> fixed + way.flatMap { (dues, day) -> dues.map { Placed(it, day, emptyList()) } } }
    }

    private fun List<Placed>.muscles(): Map<LocalDate, Set<Muscle>> {
        val placed = groupBy { it.day }.mapValues { (_, all) -> all.flatMap { it.due.exercises }.largeMuscles() }
        return before + placed + after
    }

    private fun List<Placed>.isGood() = muscles().let { it.clashes(last) <= usualClashes && it.longestRun() <= usualRun }

    /** Large muscles trained on two days in a row, from this week into the first day of the next. */
    private fun Map<LocalDate, Set<Muscle>>.clashes(last: LocalDate) =
        last.minusDays(6).daysThrough(last).sumOf { day -> get(day).orEmpty().intersect(get(day.plusDays(1)).orEmpty()).size }

    private fun Map<LocalDate, *>.longestRun(): Int = keys.maxOfOrNull { day -> generateSequence(day) { it.plusDays(1) }.takeWhile { it in this }.count() } ?: 0
}

/** Adds sets from the workouts that found no day of their own, until each muscle has enough or there is no more room. */
private fun List<Placed>.withExtras(left: List<Due>, target: Map<Muscle, Int>, done: Map<Muscle, Int>, trained: List<Workout>): List<Placed> {
    val placed = toMutableList()
    val has = done.toMutableMap()
    for ((muscle, sets) in flatMap { it.due.asStarted }.setsByMuscle()) has.merge(muscle, sets, Int::plus)
    fun Placed.muscles() = (due.exercises + extras.map { it.exercise }).map { it.exercise.mainMuscle }
    fun trains(day: LocalDate, muscle: Muscle) = placed.any { it.day == day && muscle in it.muscles() } ||
        trained.any { workout -> workout.day == day && workout.doneSets.any { (exercise, _) -> exercise.exercise.mainMuscle == muscle } }

    // The big lifts first, in case there isn't room for everything.
    val exercises = left.flatMap { due -> due.exercises.map { due to it } }.sortedBy { (_, it) -> it.exercise.mainMuscle !in LARGE || it.exercise.otherMuscles.isEmpty() }
    for ((from, exercise) in exercises) {
        val muscle = exercise.exercise.mainMuscle
        val enough = ((target[muscle] ?: 0) * ENOUGH_PERCENT + 99) / 100
        var open = exercise.workingSets
        val full = mutableSetOf<Placed>()
        while (open > 0 && (has[muscle] ?: 0) < enough) {
            val to = placed.filter { it !in full && it.room > 0 }.minWithOrNull(
                compareBy({ to -> to.muscles().contains(muscle).not() && (trains(to.day.minusDays(1), muscle) || trains(to.day.plusDays(1), muscle)) }, { MOST_EXTRA_SETS - it.room }, { it.day }),
            ) ?: break
            val isNew = to.due.exercises.none { it.exerciseId == exercise.exerciseId }
            // One set of a new exercise isn't worth setting it up.
            val atLeast = if (isNew) minOf(2, exercise.workingSets) else 1
            val sets = minOf(maxOf(enough - (has[muscle] ?: 0), atLeast), open, minOf(MOST_SETS_ADDED, to.room))
            if (sets < atLeast) {
                full += to
                continue
            }
            val more = to.copy(extras = to.extras + Extra(from, exercise, sets))
            placed[placed.indexOf(to)] = more
            full += more
            open -= sets
            has.merge(muscle, sets, Int::plus)
        }
    }
    return placed
}

private val Placed.room get() = MOST_EXTRA_SETS - extras.sumOf { it.sets }

/** Saves the new week. Every workout that changes becomes one planned for its day, and the program stays as it is. */
internal fun Editor.save(week: Rearranged, today: LocalDate) {
    for ((due, day, extras) in week.placed) {
        val leaves = due.day.takeIf { it >= today && it != day }
        val planned = due.planned
        // One that was opened and left without a set counts as started, and wouldn't be offered again.
        if (planned != null && !wasStarted(planned)) {
            change(PLANNED_WORKOUT, planned.id, planned.data.copy(day = day, exercises = due.exercises.with(extras), movedFrom = planned.data.movedFrom ?: leaves))
        } else {
            val copies = due.exercises.map { it.copy(id = newId(), planId = it.planId ?: it.id) }
            add(PLANNED_WORKOUT, PlannedWorkout(day, due.name, due.programId, due.routineId, copies.with(extras), leaves, due.note))
        }
    }
    // What was moved before and is missed again now lives on in other workouts.
    val extrasFrom = week.placed.flatMap { it.extras }.map { it.from }
    for (due in week.missed) if (due in extrasFrom) due.planned?.let { delete(PLANNED_WORKOUT, it.id) }
}

private fun List<PlannedExercise>.with(extras: List<Extra>): List<PlannedExercise> = extras.fold(this) { exercises, (_, extra, sets) ->
    val place = exercises.indexOfFirst { it.exerciseId == extra.exerciseId }
    if (place < 0) exercises + extra.copy(id = newId(), planId = extra.planId ?: extra.id, superset = null, sets = extra.firstSets(sets))
    else exercises.mapIndexed { i, exercise -> if (i == place) exercise.copy(sets = exercise.sets + List(sets) { exercise.lightestSet() }) else exercise }
}

private fun PlannedExercise.lightestSet() =
    sets.filter { it.type == SetType.WORKING }.ifEmpty { sets }.minWith(compareBy({ it.percentTenths ?: 0 }, { it.weightG ?: 0 }))

/** The warm-ups and the first working sets, with the drop sets that go on from those. */
private fun PlannedExercise.firstSets(count: Int): List<PlannedSet> {
    var seen = 0
    return sets.takeWhile { if (it.type == SetType.WORKING) seen++; seen <= count }
}
