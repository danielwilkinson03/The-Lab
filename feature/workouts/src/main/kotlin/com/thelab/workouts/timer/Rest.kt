package com.thelab.workouts.timer

import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Reader
import com.thelab.core.data.SetType
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.blocks
import com.thelab.core.data.isReady
import com.thelab.core.data.nextSet
import com.thelab.core.data.preferences
import com.thelab.core.data.workoutInProgress
import com.thelab.core.data.setsInOrder
import com.thelab.workouts.session.nameOf
import com.thelab.workouts.session.text
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.math.ceil

/* How long to rest, worked out from what is saved. The notification and the workout screen both use it. */

/** Used until the owner picks a length for an exercise. */
internal const val USUAL_REST_S = 120L

/** Warm-up sets are light, so they never need longer than this. */
private const val WARM_UP_REST_S = 60L

/** The few breaths before going on with a rest-pause or myo-rep set. */
private const val REST_PAUSE_S = 15L

/**
 * The time between the last set that was done and [next].
 *
 * @property id names this one rest. Doing the same set again after an undo is another one.
 * @property exercise the one that was just done, whose rest it is.
 * @property canTick whether [nextSet] has its numbers, so that one tap can mark it done.
 * @property endsAt `null` when the next set follows right away, or the owner skipped the rest.
 */
internal data class Rest(
    val id: String,
    val workoutId: String,
    val exercise: WorkoutExercise,
    val startedAt: Instant,
    val endsAt: Instant?,
    val next: WorkoutExercise,
    val nextSet: WorkoutSet,
    val canTick: Boolean,
    val unit: WeightUnit,
) {
    fun isOver(now: Instant) = endsAt == null || endsAt <= now

    /** Rounded up, so that it is zero only once the rest is over. */
    fun secondsLeft(now: Instant): Long =
        if (isOver(now)) 0 else ceil((endsAt!!.toEpochMilli() - now.toEpochMilli()) / 1000.0).toLong()

    fun secondsSince(now: Instant): Long = (now.epochSecond - startedAt.epochSecond).coerceAtLeast(0)
}

/** What the owner did to one rest. [endsAt] is `null` when it was skipped. */
internal data class RestChange(val restId: String, val endsAt: Instant?)

/** The rest in the workout that is going on. `null` before its first set, after its last one, and without a workout. */
internal fun Reader.currentRest(change: RestChange?): Rest? = workoutInProgress()?.let { rest(it.id, it.data, change) }

internal fun Reader.rest(workoutId: String, workout: Workout, change: RestChange?): Rest? {
    // Times are saved to the second. Of two sets logged in the same second, the later one in the workout counts.
    val (exercise, set) = workout.setsInOrder.filter { (_, set) -> set.doneAt != null }
        .reduceOrNull { a, b -> if (b.second.doneAt!!.toInstant() >= a.second.doneAt!!.toInstant()) b else a } ?: return null
    val (next, nextSet) = workout.nextSet ?: return null
    val doneAt: OffsetDateTime = set.doneAt!!
    val started = doneAt.toInstant()
    val id = "${set.id}@${started.epochSecond}"
    val seconds = secondsBetween(workout, exercise, set, next, nextSet, restLength(exercise))
    val ends = if (change?.restId == id) change.endsAt else started.plusSeconds(seconds).takeIf { seconds > 0 }
    return Rest(id, workoutId, exercise, started, ends, next, nextSet, next.isReady(nextSet), preferences().weightUnit)
}

/** What the program says, then what the owner chose for the exercise, then the app's own. Zero is no timer. */
internal fun Reader.restLength(exercise: WorkoutExercise): Long =
    exercise.restS ?: get(EXERCISE_SETTINGS, exercise.exerciseId)?.data?.restS ?: USUAL_REST_S

/** How long to rest between a set and the one after it, when [usual] is the rest of [exercise]. */
internal fun secondsBetween(
    workout: Workout, exercise: WorkoutExercise, set: WorkoutSet, next: WorkoutExercise, nextSet: WorkoutSet, usual: Long,
): Long {
    if (next.id == exercise.id) {
        if (nextSet.type == SetType.DROP) return 0
        if (nextSet.type == SetType.REST_PAUSE) return minOf(usual, REST_PAUSE_S)
    }
    // In a superset, the rest comes once everything in it had its turn.
    val block = workout.blocks.first { block -> block.any { it.id == exercise.id } }.map { it.id }
    if (block.indexOf(next.id) > block.indexOf(exercise.id)) return 0
    return if (set.type == SetType.WARM_UP) minOf(usual, WARM_UP_REST_S) else usual
}

/** Such as "Set 3 · 80 kg × 8". */
internal fun Rest.nextText(): String {
    val numbers = nextSet.text(next.exercise.tracking, unit).takeIf { canTick }
    return listOfNotNull(next.nameOf(nextSet).replaceFirstChar(Char::uppercase), numbers).joinToString(" · ")
}
