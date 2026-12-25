package com.thelab.workouts.advice

import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Progression
import com.thelab.core.data.Reader
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.estimatedMaxG
import com.thelab.core.data.isLighter
import com.thelab.core.data.lighterWeeks
import com.thelab.core.data.preferences
import com.thelab.core.data.programs
import com.thelab.core.data.shownLoad
import com.thelab.core.data.toGrams
import com.thelab.core.data.withoutEasier
import com.thelab.core.data.withoutLighter
import com.thelab.core.data.workoutsWith
import com.thelab.workouts.adjust.isWellOver
import com.thelab.workouts.adjust.isWellUnder
import com.thelab.workouts.easeback.Easing
import com.thelab.workouts.easeback.lengthText
import com.thelab.workouts.easeback.numbers
import com.thelab.workouts.easeback.wayBack
import com.thelab.workouts.easier.REPS_FEWER
import com.thelab.workouts.easier.easier
import com.thelab.workouts.gym.Loads
import com.thelab.workouts.gym.loadsIn
import com.thelab.workouts.gym.percentOf
import com.thelab.workouts.gym.text
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/*
 * What to lift next, from the owner's own rule. Plain functions of saved data: they only suggest, and save nothing.
 * docs/WORKOUTS.md explains the rules.
 */

/**
 * What to aim for in one set. A number that is `null` isn't suggested, so whatever the set had can stay.
 *
 * @property reason why, in one or two short sentences.
 */
data class Suggestion(val weightG: Long?, val reps: Long?, val reason: String)

/** After this many days without an exercise, start again where it stopped instead of going up. */
private const val LONG_BREAK_DAYS = 28L

/** In a lighter week, stop at least this many reps before the last time. */
private const val REPS_TO_SPARE = 2L

/** How many past workouts to look through for one that had the same goal. */
private const val LOOK_BACK = 30

/** What a program has for [exercise], or `null` when it was added by hand or planned for one day. */
internal fun Reader.inProgram(exercise: WorkoutExercise, day: LocalDate): PlannedExercise? = exercise.planId?.let { id ->
    programs(day).firstNotNullOfOrNull { program -> program.data.routines.firstNotNullOfOrNull { it.exercises.firstOrNull { planned -> planned.id == id } } }
}

/**
 * One entry for each set of [exercise] in [workout], in the same order. An entry is `null` where there is nothing to
 * suggest: warm-ups, drop sets, timed sets, sets without a rep goal, and everything when the owner turned it off.
 */
fun Reader.suggestions(exercise: WorkoutExercise, workout: Workout): List<Suggestion?> {
    val none = exercise.sets.map { null }
    val settings = get(EXERCISE_SETTINGS, exercise.exerciseId)?.data ?: ExerciseSettings()
    val tracking = exercise.exercise.tracking
    if (!settings.suggest || tracking == Tracking.TIME || tracking == Tracking.DISTANCE_TIME) return none
    val unit = preferences().weightUnit
    val planned = inProgram(exercise, workout.day)
    // A day that was made easier says nothing about what the owner can lift.
    val everyTime = workoutsWith(exercise.exerciseId, LOOK_BACK).map { it.data }.filter { it.at < workout.at }.withoutEasier()
    // The time before a lighter week, or before easing back in, is where the program goes on.
    val wayBack = wayBack(exercise, workout, everyTime.withoutLighter(lighterWeeks()))
    val easing = wayBack.easing
    val loads = loadsIn(exercise, workout.gymId)
    val advisor = Advisor(
        // An exercise swapped in for today keeps the plan's id, but not a rule that was made for the other one.
        rule = planned?.takeIf { it.exerciseId == exercise.exerciseId }?.progression ?: settings.progression ?: Progression(),
        maxG = settings.maxG,
        bodyweight = tracking == Tracking.BODYWEIGHT_REPS,
        loads = loads,
        unit = unit,
        planId = exercise.planId,
        history = wayBack.usual.flatMap { past -> past.exercises.filter { it.exerciseId == exercise.exerciseId }.asReversed().map { past to it } },
        longBreak = everyTime.firstOrNull { past -> past.exercises.any { it.exerciseId == exercise.exerciseId && it.sets.any(WorkoutSet::counts) } }
            ?.let { ChronoUnit.DAYS.between(it.day, workout.day) > LONG_BREAK_DAYS } == true,
        lighter = isLighter(workout.day),
        easingBack = easing != null,
    )
    // Sets with the same goal belong together, such as three back-off sets after one top set.
    val places = mutableMapOf<Goal, Int>()
    val today = exercise.sets.filter { it.type == SetType.WORKING }.groupBy { it.plan?.goal }
    return exercise.sets.map { set ->
        val plan = set.plan?.takeIf { set.type == SetType.WORKING }
        val goal = plan?.goal
        when {
            plan == null -> null
            plan.isFixed -> advisor.fixed(plan)
            goal == null -> null
            else -> {
                val place = places.getOrDefault(goal, 0).also { places[goal] = it + 1 }
                advisor.next(goal, place, today.getValue(goal).map { it.plan?.rirTenths })
            }
            // A weight that was chosen for this one day stays.
        }?.let { if (easing == null || planned == null && plan?.isFixed == true) it else it.eased(easing, loads, tracking, unit, workout.day) }
            ?.let { if (workout.easier) it.madeEasier(loads, tracking, unit) else it }
    }
}

private fun Suggestion.eased(easing: Easing, loads: Loads, tracking: Tracking, unit: WeightUnit, today: LocalDate): Suggestion {
    val (weight, fewer) = easing.numbers(weightG, reps, loads, tracking)
    val start = "Easing back in after ${easing.lengthText(today)} off"
    return when {
        weight != weightG -> Suggestion(weight, fewer, "$start: ${unit.text(weight!!)} instead of ${unit.text(weightG!!)}.")
        fewer != reps -> Suggestion(weight, fewer, "$start: $fewer reps instead of $reps.")
        else -> this
    }
}

private fun Suggestion.madeEasier(loads: Loads, tracking: Tracking, unit: WeightUnit): Suggestion {
    val (weight, fewer) = loads.easier(weightG, reps, tracking)
    return when {
        weight != weightG -> Suggestion(weight, fewer, "Easier today: ${unit.text(weight!!)} instead of ${unit.text(weightG!!)}.")
        fewer != reps -> Suggestion(weight, fewer, "Easier today: stop $REPS_FEWER reps early.")
        else -> this
    }
}

internal val WeightUnit.usualStepG get() = if (this == WeightUnit.LB) toGrams(BigDecimal(5)) else 2_500

/** How many reps a set asks for. */
private data class Goal(val least: Long?, val most: Long) {
    val text = if (least == null) "up to $most reps" else if (least == most) "$least reps" else "$least to $most reps"

    /** What is enough: the least, or the only number there is. */
    val enough = least ?: most

    fun within(reps: Long) = reps.coerceIn(least ?: 1, maxOf(most, 1))
}

/** `null` without a number of reps, and when the program names the weight. "5 or more" is a goal of 5. */
private val PlannedSet.goal: Goal?
    get() = (repsMax ?: repsMin)?.takeIf { !isFixed }?.let { Goal(repsMin, it) }

private val PlannedSet.isFixed get() = weightG != null || percentTenths != null

private val WorkoutSet.counts get() = type == SetType.WORKING && doneAt != null && reps != null

/** The sets with one goal, the last time or an earlier one. */
private class Attempt(val workout: Workout, val planId: String?, val sets: List<WorkoutSet>) {
    val done = sets.filter { it.counts }
    val finished = done.size == sets.size

    /** The set that says most about the one at [place]. */
    fun at(place: Int) = done.getOrElse(place) { done.last() }

    /**
     * The set to go on from at [place]. Where the weight was changed halfway to fit that day, all sets go on from one:
     * the one that turned out too heavy, because one bad day is no reason to go down, or else the heaviest that went well.
     */
    fun goOnFrom(goal: Goal, place: Int): WorkoutSet {
        done.forEachIndexed { i, set ->
            val weight = set.weightG ?: return@forEachIndexed
            val next = done.drop(i + 1).mapNotNull { it.weightG }
            if (set.isWellUnder && next.any { it < weight }) return set
            if (set.isWellOver && next.any { it > weight }) return done.filter { it.weightG != null && it.reps!! >= (goal.least ?: 1) }.maxBy { it.weightG!! }
        }
        return at(place)
    }

    fun missed(goal: Goal) = goal.least != null && done.any { it.reps!! < goal.least }

    fun sameWeightAs(other: Attempt) = done.first().weightG == other.done.first().weightG

    /** Clearly lighter on purpose: a deload, or a bad day. */
    fun muchLighterThan(other: Attempt): Boolean {
        val (mine, theirs) = listOf(this, other).map { attempt -> attempt.done.maxOf { it.weightG ?: 0 } }
        return mine > 0 && mine * 10 < theirs * 9
    }

    fun longAfter(other: Attempt) = ChronoUnit.DAYS.between(other.workout.day, workout.day) > LONG_BREAK_DAYS
}

/** Reps this set was good for with [rirTenths] in reserve, in tenths. Without both numbers, the reps that were done. */
private fun WorkoutSet.repsWith(rirTenths: Long?): Long {
    val left = this.rirTenths ?: plan?.rirTenths
    return reps!! * 10 + if (left == null || rirTenths == null) 0 else left - rirTenths
}

/** With the reps in reserve that were planned, where the owner didn't write any down, as in [repsWith]. */
private fun WorkoutSet.maxNow(): Long? {
    val weight = weightG?.takeIf { it > 0 } ?: return null
    val done = reps ?: return null
    return estimatedMaxG(weight, done, rirTenths ?: plan?.rirTenths) ?: estimatedMaxG(weight, done, rirTenths)
}

private class Advisor(
    private val rule: Progression,
    private val maxG: Long?,
    private val bodyweight: Boolean,
    private val loads: Loads,
    private val unit: WeightUnit,
    private val planId: String?,
    /** Each past time, newest first. */
    private val history: List<Pair<Workout, WorkoutExercise>>,
    private val longBreak: Boolean,
    /** True in a lighter week. */
    private val lighter: Boolean,
    /** True until the first workout at the usual weight after time off. */
    private val easingBack: Boolean,
) {
    private val stepG = rule.stepG ?: unit.usualStepG

    private fun text(grams: Long) = unit.text(grams)

    /** The program names the weight, so the rule doesn't matter. */
    fun fixed(plan: PlannedSet): Suggestion {
        val reps = plan.repsMin ?: plan.repsMax
        val named = plan.weightG
        val percent = plan.percentTenths
        return when {
            named != null -> (if (loads.known) loads.nearest(named) else named).let { Suggestion(it, reps, "Your program says ${text(named)}." + changed(named, it)) }
            maxG == null -> Suggestion(null, null, "Your program takes a percentage of your max. Add your max on this exercise's page.")
            else -> {
                val share = BigDecimal(percent!!).movePointLeft(1).stripTrailingZeros().toPlainString()
                Suggestion(loads.percentOf(maxG, percent), reps, "$share% of your max of ${text(maxG)}, as your program says.")
            }
        }
    }

    /** @param rirToday the reps in reserve that each set of this goal asks for today. */
    fun next(goal: Goal, place: Int, rirToday: List<Long?>): Suggestion {
        fun attempts(counts: (WorkoutSet) -> Boolean) = history
            .map { (workout, past) -> Attempt(workout, past.planId, past.sets.filter { it.type == SetType.WORKING && counts(it) }) }
            .filter { it.done.isNotEmpty() }
        val anywhere = attempts { it.plan?.goal == goal }.ifEmpty {
            // Without a program, about the same number of reps is as good as the same goal.
            attempts { it.plan?.goal == null && it.plan?.isFixed != true }.takeIf { free -> free.isNotEmpty() && free[0].done.all { it.reps!! in (goal.least ?: 1) - 2..goal.most + 2 } }.orEmpty()
        }
        // An exercise that comes up twice in a program goes up in both places at once, unless one is a light day.
        val (here, elsewhere) = anywhere.partition { it.planId == planId }
        val apart = here.isNotEmpty() && elsewhere.isNotEmpty() && (here[0].muchLighterThan(elsewhere[0]) || elsewhere[0].muchLighterThan(here[0]))
        val attempts = if (apart) here else anywhere
        if (attempts.isEmpty()) return withoutHistory(goal, rirToday[place])
        // Going on from a light workout would take weeks to get back. After two of them, or a long break, it is
        // the new normal.
        val wasLight = attempts.size > 1 && attempts[0].muchLighterThan(attempts[1]) && !attempts[1].missed(goal) && !attempts[0].longAfter(attempts[1])
        val recent = if (wasLight) attempts.drop(1) else attempts
        val suggestion = goOn(goal, place, rirToday, recent)
        return if (wasLight && !lighter && !easingBack) suggestion.copy(reason = "Last time was lighter than usual, so this looks at the time before. ${suggestion.reason}") else suggestion
    }

    private fun goOn(goal: Goal, place: Int, rirToday: List<Long?>, attempts: List<Attempt>): Suggestion {
        val last = attempts.first()
        val set = last.goOnFrom(goal, place)
        val byReps = rule.method == Progression.Method.REPS_THEN_WEIGHT
        val target = if (byReps) goal.most else goal.enough
        fun reached(attempt: Attempt) =
            attempt.finished && attempt.done.withIndex().all { (i, done) -> done.repsWith(rirToday.getOrElse(i) { rirToday.last() }) >= target * 10 }

        // By workout, because an exercise can come up twice in one.
        val atThisWeight = attempts.takeWhile { it.sameWeightAs(last) }.groupBy { it.workout.at }.values
        val good = atThisWeight.takeWhile { it.all(::reached) }.size
        val bad = atThisWeight.takeWhile { workout -> workout.any { it.missed(goal) } }.size
        val oneMore = Math.floorDiv(set.repsWith(rirToday[place]), 10L).coerceAtLeast(0) + 1
        val counted = if (last.done.all { it.reps!! >= target }) "You did $target reps on every set" else "You had $target reps in you on every set"

        return when {
            lighter -> stay(set, minOf(goal.enough, set.reps!! - REPS_TO_SPARE).coerceAtLeast(1), "Lighter week: your usual weight with reps to spare.")
            easingBack -> stay(set, goal.within(set.reps!!), "Back at your usual weight after easing in.")
            longBreak -> stay(set, goal.within(set.reps!!), "It's been more than ${LONG_BREAK_DAYS / 7} weeks, so this starts where you stopped.")
            good >= rule.goodWorkouts -> up(goal, set, rirToday[place], oneMore, counted)
            good > 0 -> stay(set, target, "$counted. Do that ${times(rule.goodWorkouts - good)} more before adding weight.")
            bad >= (rule.badWorkouts ?: Int.MAX_VALUE) -> down(goal, set, rirToday[place], bad)
            else -> {
                val reps = if (byReps) goal.within(oneMore) else target
                stay(
                    set, reps,
                    when {
                        !last.finished -> "You did ${last.done.size} of ${last.sets.size} sets last time. Finish them all before adding weight."
                        last.done.all { it.reps!! >= target } && !reached(last) -> "You did $target reps on every set, but with less in reserve than planned. Once more at this weight."
                        else -> "Stay at this weight until every set has $target reps."
                    },
                )
            }
        }
    }

    private fun times(count: Int) = if (count == 1) "once" else "$count times"

    private fun stay(set: WorkoutSet, reps: Long, reason: String): Suggestion {
        val weight = set.weightG?.let(::again)
        return Suggestion(weight, reps, reason + if (weight == null) "" else changed(set.weightG!!, weight))
    }

    private fun up(goal: Goal, set: WorkoutSet, rirToday: Long?, oneMore: Long, counted: String): Suggestion {
        val old = set.weightG?.takeIf { !bodyweight || it != 0L }
            // Many people never load a push-up, so weight starts only once the owner says how much.
            ?: if (bodyweight && rule.stepG != null) 0 else return Suggestion(set.weightG, oneMore, "$counted. Add weight if you can, or go for one more rep.")
        val new = heavier(old) ?: return Suggestion(again(old), oneMore, "$counted, but this is the heaviest weight here. Go for one more rep.")
        return Suggestion(new, repsAt(goal, set, rirToday, old, new), "$counted, so this is ${text(new - old)} ${if (old < 0) "less help" else "heavier"}.")
    }

    private fun down(goal: Goal, set: WorkoutSet, rirToday: Long?, bad: Int): Suggestion {
        val old = set.weightG
        val wanted = when {
            old == null -> null
            // A percentage of only the added weight would mean little.
            bodyweight -> old - stepG
            else -> old - Math.round(old * rule.backOffTenths / 1000.0)
        }
        val new = wanted?.let { loads.nearest(it).takeIf { near -> near < old!! } ?: loads.below(old!!) }?.takeIf { bodyweight || it > 0 }
        val missed = if (bad == 1) "You got fewer than ${goal.least} reps last time" else "You got fewer than ${goal.least} reps $bad workouts in a row"
        if (old == null || new == null) return Suggestion(old, goal.enough, "$missed. Try something a little easier.")
        return Suggestion(new, repsAt(goal, set, rirToday, old, new), "$missed, so this is ${text(old - new)} ${if (new < 0) "easier" else "lighter"}. Build up again from here.")
    }

    /** The weight closest to one step up. A stack or a rack can make the smallest step larger than the owner's. */
    private fun heavier(old: Long): Long? {
        // Added up in the owner's unit, because 1 lb is not a whole number of grams and the difference would grow.
        val wanted = unit.toGrams(unit.shownLoad(old) + unit.shownLoad(stepG))
        // The app's steps of 2.5 kg are only a guess, so they never overrule a smaller step of the owner's.
        if (!loads.known) return wanted
        return loads.nearest(wanted).takeIf { it > old } ?: loads.above(old)
    }

    /** What to expect at another weight, by the same formula as the estimated one-rep max, within the goal. */
    private fun repsAt(goal: Goal, set: WorkoutSet, rirToday: Long?, old: Long, new: Long): Long {
        if (rule.method == Progression.Method.WEIGHT || bodyweight || old <= 0) return goal.enough
        val left = (rirToday ?: 0) / 10.0
        val toFailure = set.repsWith(rirToday) / 10.0 + left
        return (37 - (37 - toFailure) * new / old - left).toLong().let(goal::within)
    }

    private fun withoutHistory(goal: Goal, rirToday: Long?): Suggestion {
        val last = history.map { (_, past) -> past.sets.filter { it.counts } }.firstOrNull { it.isNotEmpty() }
            ?: return Suggestion(null, goal.enough, "First time. Pick a weight you can do for ${goal.text}.")
        val known = if (bodyweight) null else last.mapNotNull { set -> set.maxNow()?.let { it to set } }.maxByOrNull { it.first }
        if (known == null) return Suggestion(last.first().weightG?.let(::again), goal.enough, "The number of reps is new, so this starts from the weight you used last.")
        val (max, best) = known
        val reps = (goal.enough + goal.most + 1) / 2
        val toFailure = (reps + (rirToday ?: 20) / 10.0).coerceAtMost(30.0)
        return Suggestion(notAbove((max * (37 - toFailure) / 36).toLong()), reps, "The number of reps is new, so this is an estimate from ${text(best.weightG!!)} for ${best.reps} last time.")
    }

    /** This weight, or the closest one below it that can be loaded. */
    private fun notAbove(grams: Long): Long {
        if (loads.has(grams)) return grams
        val near = loads.below(grams) ?: loads.nearest(grams)
        // The app's own steps go through zero, for help on a pull-up.
        return if (bodyweight || near > 0) near else loads.above(near) ?: grams
    }

    /** A weight that was used or written down before. Only a gym that says what it has can rule it out. */
    private fun again(grams: Long) = if (loads.known) notAbove(grams) else grams

    private fun changed(wanted: Long, got: Long) = if (text(wanted) == text(got)) "" else " This gym can't load ${text(wanted)}, so this is the closest."
}
