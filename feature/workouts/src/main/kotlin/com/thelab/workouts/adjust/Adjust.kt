package com.thelab.workouts.adjust

import com.thelab.core.data.AutoMode
import com.thelab.core.data.Automation
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Reader
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.isLighter
import com.thelab.core.data.preferences
import com.thelab.workouts.advice.usualStepG
import com.thelab.workouts.easeback.Easing
import com.thelab.workouts.easeback.lighter
import com.thelab.workouts.easeback.wayBack
import com.thelab.workouts.easier.REPS_FEWER
import com.thelab.workouts.gym.Loads
import com.thelab.workouts.gym.loadsIn
import com.thelab.workouts.session.changeExercise
import com.thelab.workouts.session.loadText
import com.thelab.workouts.session.rirText
import com.thelab.workouts.session.withRestPausesLikeTheirSet
import kotlinx.serialization.Serializable

/*
 * Changes the weight of the sets still to do when a set was well under or over the plan. Plain functions of saved data.
 * They never touch a set that was done, nor the program. docs/WORKOUTS.md has the rules in words.
 */

/** The owner agreed that the sets change by themselves, so that is the usual choice. */
val SETS_LEFT = Automation(
    "sets-left", "Weight for the sets left",
    "When a set is well under or over your plan, changes the weight of that exercise's other sets to one that fits today. Your program stays the same.",
    usual = AutoMode.DO_IT,
)

/** The most to change at once, in percent of the weight. If that isn't enough, the next set shows it. */
private const val MOST_UP = 10
private const val MOST_DOWN = 20

/** Where the next lighter weight is a bigger step down than to this percentage, the weight stays. */
private const val LEAST_PERCENT = 75

/** Past this many reps, the formula for the estimated max gives numbers that make no sense. */
private const val MOST_REPS = 30.0

/** How far off a number of reps has to be. At 20 reps, two more or less say little. */
private fun margin(reps: Long) = maxOf(2, reps / 5)

private val PlannedSet.isFixed get() = weightG != null || percentTenths != null

/** The reps in tenths, as if there had been as many left as planned. */
private fun WorkoutSet.repsAsPlanned(plan: PlannedSet): Long? =
    reps?.let { it * 10 + if (rirTenths == null || plan.rirTenths == null) 0 else rirTenths!! - plan.rirTenths!! }

/** Done, with clearly fewer reps than the least that was planned. */
internal val WorkoutSet.isWellUnder: Boolean get() = isWellUnder(fewer = 0)

/** @param fewer how many reps less than planned were asked for today. */
private fun WorkoutSet.isWellUnder(fewer: Long): Boolean {
    val least = plan?.repsMin ?: return false
    val reps = countedReps ?: return false
    return reps <= (least - fewer - margin(least)) * 10
}

/**
 * Done, with clearly more reps than the most that was planned. Never for "5 or more", where more is the idea, and not
 * when the program names the weight, because it may be light on purpose.
 */
internal val WorkoutSet.isWellOver: Boolean
    get() {
        val most = plan?.takeIf { !it.isFixed }?.repsMax ?: return false
        val reps = countedReps ?: return false
        return reps >= (most + margin(most)) * 10
    }

/** Where nothing lighter is close enough, easing back in takes off reps instead. */
private fun WorkoutSet.repsHeldBack(easing: Easing, loads: Loads): Long {
    val least = plan?.repsMin ?: return 0
    return if (weightG?.let { easing.lighter(it, loads) } != null) 0 else least - minOf(least - 1, least * easing.percent / 100).coerceAtLeast(1)
}

private val WorkoutSet.countedReps get() = if (type != SetType.WORKING || doneAt == null) null else plan?.let(::repsAsPlanned)

/** The set that says how the exercise is going today. */
internal val WorkoutExercise.lastDone get() = sets.lastOrNull { it.type == SetType.WORKING && it.doneAt != null }

/** Weight and reps of a set. */
@Serializable
internal data class Load(val weightG: Long?, val reps: Long?)

internal val WorkoutSet.load get() = Load(weightG, reps)

/**
 * A change to the sets still to do of one exercise.
 *
 * @property exerciseId the exercise in the workout.
 * @property because the set that was well off, by its id.
 * @property sets what each changed set had [Change.before] and has now, by its id.
 * @property changeId its line on the page that lists what the app changed, once it is made.
 */
@Serializable
internal data class Adjustment(
    val exerciseId: String, val because: String, val from: String, val to: String, val title: String, val why: String,
    val sets: Map<String, Change>, val changeId: String? = null,
) {
    @Serializable
    data class Change(val before: Load, val after: Load)

    fun applyTo(workout: Workout) = workout.changing { it.before to it.after }

    /** Puts back every set that is still to do and wasn't changed since. */
    fun takenBackFrom(workout: Workout) = workout.changing { it.after to it.before }

    private fun Workout.changing(direction: (Change) -> Pair<Load, Load>) = changeExercise(exerciseId) { exercise ->
        exercise.copy(sets = exercise.sets.map { set ->
            val (old, new) = sets[set.id]?.let(direction) ?: return@map set
            // Reps that the owner typed stay.
            if (set.doneAt == null && set.weightG == old.weightG) set.copy(weightG = new.weightG, reps = if (set.reps == old.reps) new.reps else set.reps) else set
        })
    }
}

/**
 * What to change about the sets still to do of the exercise with [exerciseId], going by the set of it that was done
 * last. `null` when that one was about as planned, when nothing is left, or when there is no better weight here.
 */
internal fun Reader.adjustment(workout: Workout, exerciseId: String): Adjustment? {
    val exercise = workout.exercises.firstOrNull { it.id == exerciseId }?.takeIf { workout.endedAt == null } ?: return null
    val tracking = exercise.exercise.tracking
    if (tracking != Tracking.WEIGHT_REPS && tracking != Tracking.BODYWEIGHT_REPS) return null
    val done = exercise.lastDone ?: return null
    // On an easier day or in a lighter week, stopping early is the plan, and more reps are no reason for more weight.
    val meantToBeEasy = workout.easier || isLighter(workout.day)
    // The same goes for the way back after time off.
    val easing = wayBack(exercise, workout).easing?.takeIf { it.steps > 0 }
    val under = done.isWellUnder(maxOf(if (meantToBeEasy) REPS_FEWER else 0, easing?.let { done.repsHeldBack(it, loadsIn(exercise, workout.gymId)) } ?: 0))
    if (!under && (meantToBeEasy || easing != null || !done.isWellOver)) return null
    if (get(EXERCISE_SETTINGS, exercise.exerciseId)?.data?.suggest == false) return null
    val plan = done.plan!!
    val old = done.weightG ?: return null
    val unit = preferences().weightUnit
    val loads = loadsIn(exercise, workout.gymId)
    val today = Today(done, plan, old)
    val new = when {
        tracking == Tracking.BODYWEIGHT_REPS -> loads.oneStep(old, under, unit)
        under -> loads.lighter(today)
        else -> loads.heavier(today, unit)
    } ?: return null
    val reps = if (tracking == Tracking.BODYWEIGHT_REPS) (if (under) plan.repsMin else plan.repsMax)!! else today.repsAt(new)

    fun fits(set: WorkoutSet): Boolean {
        val weight = set.weightG
        if (set.doneAt != null || set.type != SetType.WORKING || weight == null) return false
        // One that was added on the spot is like the set it was copied from.
        if (set.plan == null) return weight == old
        return set.plan?.copy(rirTenths = null) == plan.copy(rirTenths = null) && if (under) weight > new else weight in old..<new
    }
    val changed = exercise.sets.map { if (fits(it)) it.copy(weightG = new, reps = reps) else it }
        .withRestPausesLikeTheirSet { main, i -> fits(exercise.sets[main]) && exercise.sets[i].weightG == exercise.sets[main].weightG }
        .withDropsLike(exercise.sets, loads)
    val sets = exercise.sets.zip(changed).filter { (before, after) -> before != after }.associate { (before, after) -> before.id to Adjustment.Change(before.load, after.load) }
    if (sets.isEmpty()) return null
    // What the sets left would have had, which can be another weight than the last one done.
    val first = exercise.sets.first { it.id in sets }
    fun text(grams: Long) = if (grams == 0L && tracking == Tracking.BODYWEIGHT_REPS) "no added weight" else unit.loadText(grams, tracking == Tracking.BODYWEIGHT_REPS)
    val (from, to) = text(first.weightG!!) to text(new)
    return Adjustment(exercise.id, done.id, from, to, "${exercise.exercise.name}: $to instead of $from for the sets left", done.inWords(plan), sets)
}

/** How strong the owner is today, going by one set. */
private class Today(done: WorkoutSet, plan: PlannedSet, val weightG: Long) {
    private val left = (plan.rirTenths ?: 0) / 10.0
    private val toFailure = (done.reps!! + (done.rirTenths ?: plan.rirTenths ?: 0) / 10.0).coerceAtMost(MOST_REPS)
    private val least = plan.repsMin
    private val most = plan.repsMax

    /** One rep of room where the plan has it, because the sets after this one get harder. */
    val wantedG: Long by lazy {
        val reps = if (toFailure - left < (least ?: 0)) least!! + if (most == least) 0 else 1 else maxOf(least ?: 1, most!! - 1)
        val exact = weightG * (37 - (reps + left).coerceAtMost(MOST_REPS)) / (37 - toFailure)
        exact.toLong().coerceIn(weightG * (100 - MOST_DOWN) / 100, weightG * (100 + MOST_UP) / 100)
    }

    /** What to expect at another weight, by the same formula as the estimated max. */
    private fun expectedAt(grams: Long) = (37 - (37 - toFailure) * grams / weightG - left).toLong()

    fun canDo(grams: Long) = expectedAt(grams) >= (least ?: most!!)

    fun repsAt(grams: Long) = expectedAt(grams).coerceIn(least ?: 1, maxOf(most ?: Long.MAX_VALUE, least ?: 1))
}

private fun Loads.lighter(today: Today): Long? {
    if (today.weightG <= 0) return null
    val lighter = nearest(today.wantedG).takeIf { it < today.weightG } ?: below(today.weightG)
    return lighter?.takeIf { it > 0 && it * 100 >= today.weightG * LEAST_PERCENT }
}

/** The next step of a rack or a stack can be larger than [MOST_UP]. Two usual steps are still fine if the reps stay in the plan. */
private fun Loads.heavier(today: Today, unit: WeightUnit): Long? {
    if (today.weightG <= 0) return null
    val wanted = today.wantedG
    val heavier = (if (has(wanted)) wanted else below(wanted))?.takeIf { it > today.weightG } ?: above(today.weightG)?.takeIf { it - today.weightG <= 2 * unit.usualStepG }
    return heavier?.takeIf(today::canDo)
}

/** The body is part of the weight, so a percentage of what was added would mean little. Without added weight or help, nothing changes. */
private fun Loads.oneStep(old: Long, under: Boolean, unit: WeightUnit): Long? {
    if (old == 0L) return null
    val step = unit.usualStepG
    return if (under) nearest(old - step).takeIf { it < old } ?: below(old) else nearest(old + step).takeIf { it > old } ?: above(old)
}

/** Drop sets stay as much lighter than their set as they were in [old]. A weight that the program names stays. */
private fun List<WorkoutSet>.withDropsLike(old: List<WorkoutSet>, loads: Loads): List<WorkoutSet> {
    var main = -1
    return mapIndexed { i, set ->
        if (set.type != SetType.DROP && set.type != SetType.REST_PAUSE) main = i
        val before = old.getOrNull(main)?.weightG?.takeIf { it > 0 }
        val now = getOrNull(main)?.weightG
        val weight = set.weightG?.takeIf { it > 0 }
        if (set.type != SetType.DROP || set.doneAt != null || set.plan?.isFixed == true || before == null || now == null || now == before || weight == null) return@mapIndexed set
        val drop = loads.nearest(weight * now / before)
        if (drop in 1..<now) set.copy(weightG = drop) else set
    }
}

/** Such as "You did 6 reps, and your plan is 8 to 12." */
private fun WorkoutSet.inWords(plan: PlannedSet): String {
    val (least, most) = plan.repsMin to plan.repsMax
    val goal = if (least == null) "up to $most" else if (most == null) "$least or more" else if (least == most) "$least" else "$least to $most"
    val (left, planned) = rirTenths to plan.rirTenths
    val inReserve = left != null && planned != null && left != planned
    val did = "You did ${if (reps == 1L) "1 rep" else "$reps reps"}"
    return if (inReserve) "$did with ${rirText(left!!)} in reserve, and your plan is $goal with ${rirText(planned!!)}." else "$did, and your plan is $goal."
}
