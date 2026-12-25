package com.thelab.core.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/*
 * Lighter weeks: which days are in one, and whether enough lifts are stuck to suggest one. docs/WORKOUTS.md has the
 * rules in words.
 */

/** Only ever a suggestion, so there is no "Do it". */
val LIGHTER_WEEKS = Automation(
    id = "lighter-weeks",
    label = "Lighter weeks",
    description = "Suggests one when several lifts stall or drop at the same time.",
    modes = listOf(AutoMode.ASK, AutoMode.OFF),
)

/** Every lighter week, planned ones included, oldest first. */
fun Reader.lighterWeeks(): List<LighterWeek> = all(LIGHTER_WEEK).map { it.data }

/** The lighter week that [day] is in, or else the next one planned. */
fun Reader.lighterWeek(day: LocalDate): Record<LighterWeek>? = all(LIGHTER_WEEK).firstOrNull { it.data.lastDay >= day }

/** Whether workouts on [day] are lighter ones. */
fun Reader.isLighter(day: LocalDate): Boolean = lighterWeeks().any { day in it }

/** True once something was logged on [day], or a workout is open: too late to call the whole day lighter, or not. */
fun Reader.trainedOn(day: LocalDate): Boolean =
    between(WORKOUT, day, day).any { it.data.endedAt == null || it.data.doneSets.isNotEmpty() }

/** True once the lighter week with this id had a workout in it. */
internal fun Reader.wasUsed(lighterWeekId: String, today: LocalDate): Boolean =
    get(LIGHTER_WEEK, lighterWeekId)?.data?.let { week -> usedDays(week, today).isNotEmpty() } == true

private fun Reader.usedDays(week: LighterWeek, today: LocalDate): List<LocalDate> =
    between(WORKOUT, week.day, minOf(week.lastDay, today)).map { it.data }.filter { it.endedAt == null || it.doneSets.isNotEmpty() }.map { it.day }

/** Plans one from [from] on. Does nothing while another one is going on or planned. */
fun Editor.planLighterWeek(from: LocalDate, today: LocalDate) {
    if (from >= today && lighterWeek(today) == null) add(LIGHTER_WEEK, LighterWeek(from, from.plusDays(6)))
}

/** Calls off a planned one, or ends the one going on. Days on which it was used stay in it, because they are history. */
fun Editor.endLighterWeek(today: LocalDate) {
    val (id, _, week) = lighterWeek(today) ?: return
    val last = usedDays(week, today).maxOrNull()
    if (last == null) delete(LIGHTER_WEEK, id) else change(LIGHTER_WEEK, id, week.copy(lastDay = last))
}

/**
 * How many whole weeks a program with a cycle stood still before [day], because the owner took a lighter week. One that
 * was ended early doesn't move the cycle. [since] is the first day of the cycle.
 */
internal fun List<LighterWeek>.weeksBefore(day: LocalDate, since: LocalDate): Int =
    count { it.day >= since && it.lastDay < day && it.isWhole }

internal val LighterWeek.isWhole get() = lastDay == day.plusDays(6)

/** Without the workouts of lighter weeks, which say nothing about how strong the owner is. All of them if there are no others. */
fun List<Workout>.withoutLighter(weeks: List<LighterWeek>): List<Workout> =
    filterNot { workout -> weeks.any { workout.day in it } }.ifEmpty { this }

/** How far back to look for a lift that is stuck. */
private const val LOOK_BACK_DAYS = 56L

/** A lift that wasn't done for this long isn't part of what the owner does now, and a pause this long explains a drop by itself. */
private const val PAUSE_DAYS = 14L

private const val LEAST_STUCK = 3

/**
 * A lift that didn't get better for some workouts in a row.
 *
 * @property dropped true when it went down, false when it only stood still.
 * @property workouts how many workouts in a row, the one with [before] included.
 * @property before the sets of the last time it was better or as good.
 * @property planId its place in the program, or `null` when it was added on the spot.
 */
data class StuckLift(
    val exerciseId: String, val planId: String?, val name: String, val tracking: Tracking, val dropped: Boolean, val workouts: Int,
    val now: List<WorkoutSet>, val nowOn: LocalDate, val before: List<WorkoutSet>, val beforeOn: LocalDate,
)

/** @property compared how many lifts were done often enough lately to tell. */
data class LiftCheck(val stuck: List<StuckLift>, val compared: Int) {
    /** One bad lift is a bad lift. Several at once, and at least half of them, point to being tired. */
    val suggestsLighterWeek get() = stuck.size >= LEAST_STUCK && stuck.size * 2 >= compared
}

/** Looks at every lift of the last weeks for ones that are stuck. */
fun Reader.checkLifts(today: LocalDate): LiftCheck {
    val lifts = liftTrends(today)
    return LiftCheck(lifts.mapNotNull { it.stuck }.sortedBy { !it.dropped }, lifts.size)
}

/**
 * How one lift is going.
 *
 * @property goesUp it was better the last time, or holds on to all the reps the program asks for.
 * @property stuck set when it went down over 3 workouts in a row, or got no better over 4. Never together with [goesUp].
 */
data class LiftTrend(val exerciseId: String, val exercise: Exercise, val goesUp: Boolean, val stuck: StuckLift?)

/** Every lift that was done often enough in the weeks up to [today] to tell. It starts again after each lighter week. */
fun Reader.liftTrends(today: LocalDate): List<LiftTrend> {
    val pauses = lifePauses()
    return liftPlaces(today).mapNotNull { all ->
        val places = all.mapNotNull { trend(it, today, pauses) }.ifEmpty { return@mapNotNull null }
        // Going up in one place is enough to not be stuck.
        val goesUp = places.any(Trend::goesUp)
        val (id, exercise) = all.first().first().exercise.let { it.exerciseId to it.exercise }
        LiftTrend(id, exercise, goesUp, places.firstNotNullOfOrNull { it.stuck }.takeIf { !goesUp })
    }
}

/**
 * Every lift done since the last lighter week, by its places in the program, each with its times from new to old. A heavy
 * and a light day of one exercise are different places, and never compared with each other.
 */
private fun Reader.liftPlaces(today: LocalDate): List<List<List<LiftTime>>> {
    val lighter = lighterWeeks()
    val from = (lighter.filter { it.day <= today }.maxOfOrNull { it.lastDay.plusDays(1) } ?: LocalDate.MIN).coerceAtLeast(today.minusDays(LOOK_BACK_DAYS))
    if (from > today) return emptyList()
    val easeBacks = easeBacks()
    // A day that was made easier, or on the way back after time off, is lighter on purpose, not a drop.
    val workouts = between(WORKOUT, from, today).map { it.data }.filter { it.endedAt != null && !it.easier && easeBacks.none { back -> it.day in back } }.asReversed()
    val times = workouts.flatMap { workout -> workout.exercises.mapNotNull { timeOf(it, workout) } }
    return times.groupBy { it.exercise.exerciseId }.values.map { all -> all.groupBy { it.exercise.planId }.values.toList() }
}

/** One exercise in one workout, with the working sets that were done. */
private class LiftTime(val exercise: WorkoutExercise, val workout: Workout, val sets: List<WorkoutSet>) {
    private val goals = exercise.sets.filter { it.type == SetType.WORKING }.map { it.plan?.repsMin to it.plan?.repsMax }.distinct()

    /** Every set got all the reps the program asks for. Staying there is a choice, not being stuck. */
    val reachedAll = sets.all { set -> (set.plan?.repsMax ?: set.plan?.repsMin)?.let { set.reps!! >= it } == true }

    fun top(count: Int = sets.size) = sets.take(count).maxOf { it.weightG ?: 0 }

    /** The same weight can be harder on another gym's machine. */
    fun sameGymAs(other: LiftTime) = setOfNotNull(workout.gymId, other.workout.gymId).size < 2

    fun sameGoalsAs(other: LiftTime) = goals == other.goals

    /**
     * More weight is better, and then more reps, as in the usual way to progress: right after going up in weight, the
     * reps are always lower. Only sets that both have count, so that skipping the last one isn't a drop.
     */
    fun compareTo(other: LiftTime): Int {
        val both = minOf(sets.size, other.sets.size)
        val (mine, theirs) = sets.take(both) to other.sets.take(both)
        val inReserve = (mine + theirs).all { it.rirTenths != null }
        return compareValuesBy(this to mine, other to theirs, { it.first.top(both) }, { (_, sets) -> sets.sumOf { it.reps!! } }, { (_, sets) -> sets.sumOf { it.weightG ?: 0 } }, { (_, sets) ->
            if (inReserve) sets.sumOf { it.rirTenths!! } else 0L
        })
    }
}

/** `null` for what has no reps to compare, such as a plank or a run. */
private fun timeOf(exercise: WorkoutExercise, workout: Workout): LiftTime? {
    if (exercise.exercise.tracking != Tracking.WEIGHT_REPS && exercise.exercise.tracking != Tracking.BODYWEIGHT_REPS) return null
    val sets = exercise.sets.filter { it.type == SetType.WORKING && it.doneAt != null && it.reps != null }
    return if (sets.isEmpty()) null else LiftTime(exercise, workout, sets)
}

/** [goesUp] is also true where the owner holds on to the most reps. */
private class Trend(val goesUp: Boolean, val stuck: StuckLift?)

/** The latest [times] that can be compared with each other, newest first. `null` when there are too few to tell. */
private fun comparable(times: List<LiftTime>, today: LocalDate, pauses: List<LifePause>): List<LiftTime>? {
    val now = times.first()
    if (ChronoUnit.DAYS.between(now.workout.day, today) > PAUSE_DAYS) return null
    val here = times.filter { it.sameGymAs(now) }
    val inARow = here.filterIndexed { i, time ->
        // Everything before the first change of goal or the first pause is another story.
        here.take(i + 1).zipWithNext().all { (newer, older) ->
            ChronoUnit.DAYS.between(older.workout.day, newer.workout.day) <= PAUSE_DAYS && pauses.none { it.day <= newer.workout.day && (it.lastDay ?: today) >= older.workout.day }
        } && here.take(i + 1).all { it.sameGoalsAs(now) }
    }
    if (inARow.size < 3) return null
    // Much lighter all of a sudden is done on purpose.
    if (now.top() > 0 && now.top() * 10 < inARow[1].top() * 9) return null
    return inARow
}

/** How a lift went in one place of the program, from its [times], newest first. `null` when there are too few to tell. */
private fun trend(times: List<LiftTime>, today: LocalDate, pauses: List<LifePause>): Trend? {
    val inARow = comparable(times, today, pauses) ?: return null
    val now = inARow.first()
    val steps = inARow.zipWithNext { newer, older -> newer.compareTo(older) }
    val flat = steps.takeWhile { it <= 0 }
    if (now.reachedAll || flat.isEmpty()) return Trend(goesUp = true, stuck = null)
    val dropped = flat.any { it < 0 }
    if (flat.size < 2 || flat.size == 2 && !dropped) return Trend(goesUp = false, stuck = null)
    return Trend(
        goesUp = false,
        stuck = stuck(now, inARow[flat.size], dropped, workouts = flat.size + 1),
    )
}

/** This many workouts without a better one, over this many days, is more than a few bad ones. */
private const val STALLED_WORKOUTS = 3
private const val STALLED_DAYS = 14L

/** A step down of at least 5% is done to build up again, which deserves a chance. */
private const val BACK_OFF_PERCENT = 95

/**
 * Lifts that haven't been better than some weeks ago, one entry for each place in the program. [checkLifts] looks at the
 * last few steps, because it is about being tired now. This compares with the best time instead, so it also finds a lift
 * that goes a little up and down, or fails again at the weight it was built back up to.
 */
fun Reader.stalledLifts(today: LocalDate): List<StuckLift> {
    val pauses = lifePauses()
    return liftPlaces(today).map { places -> places.mapNotNull { progress(it, today, pauses) } }
        .filter { places -> places.none(Progress::moves) }
        .flatMap { places -> places.mapNotNull { it.stalled } }
}

private class Progress(val moves: Boolean, val stalled: StuckLift?)

/** Like [trend], but against the best of the [times]. */
private fun progress(times: List<LiftTime>, today: LocalDate, pauses: List<LifePause>): Progress? {
    val inARow = comparable(times, today, pauses) ?: return null
    val now = inARow.first()
    val previous = inARow[1]
    val best = inARow.asReversed().reduce { best, time -> if (time.compareTo(best) > 0) time else best }
    val since = inARow.indexOf(best)
    if (now.reachedAll || since == 0) return Progress(moves = true, stalled = null)
    val builtUp = now.compareTo(previous) > 0 || now.top() * 100 <= previous.top() * BACK_OFF_PERCENT
    if (now.top() < best.top() && builtUp) return Progress(moves = false, stalled = null)
    if (since < STALLED_WORKOUTS || ChronoUnit.DAYS.between(best.workout.day, now.workout.day) < STALLED_DAYS) return Progress(moves = false, stalled = null)
    return Progress(moves = false, stalled = stuck(now, best, dropped = now.compareTo(best) < 0, workouts = since + 1))
}

private fun stuck(now: LiftTime, before: LiftTime, dropped: Boolean, workouts: Int) = StuckLift(
    now.exercise.exerciseId, now.exercise.planId, now.exercise.exercise.name, now.exercise.exercise.tracking, dropped, workouts,
    now.sets, now.workout.day, before.sets, before.workout.day,
)
