package com.thelab.workouts.timer

import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Reader
import com.thelab.core.data.SetType
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.doneSets
import com.thelab.core.data.isReady
import com.thelab.core.data.nextSet
import com.thelab.core.data.preferences
import com.thelab.core.data.workoutInProgress
import com.thelab.core.data.shownLoad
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
}

/** What the owner did to one rest. [endsAt] is `null` when it was skipped. */
internal data class RestChange(val restId: String, val endsAt: Instant?)

/** The rest in the workout that is going on. `null` before its first set, after its last one, and without a workout. */
internal fun Reader.currentRest(change: RestChange?): Rest? = workoutInProgress()?.let { rest(it.id, it.data, change) }

internal fun Reader.rest(workoutId: String, workout: Workout, change: RestChange?): Rest? {
    // Times are saved to the second, so of two sets ticked in the same second the later one in the workout counts.
    val (exercise, set) = workout.doneSets.reduceOrNull { a, b -> if (b.second.doneAt!! >= a.second.doneAt!!) b else a } ?: return null
    val (next, nextSet) = workout.nextSet ?: return null
    val doneAt: OffsetDateTime = set.doneAt!!
    val started = doneAt.toInstant()
    val id = "${set.id}@${started.epochSecond}"
    val seconds = secondsBetween(workout, exercise, set, next, nextSet, restLength(exercise))
    val ends = if (change?.restId == id) change.endsAt else started.plusSeconds(seconds).takeIf { seconds > 0 }
    return Rest(id, workoutId, exercise, started, ends, next, nextSet, workout.isReady(nextSet), preferences().weightUnit)
}

/** What the program says, then what the owner chose for the exercise, then the app's own. Zero is no timer. */
internal fun Reader.restLength(exercise: WorkoutExercise): Long =
    exercise.restS ?: get(EXERCISE_SETTINGS, exercise.exerciseId)?.data?.restS ?: USUAL_REST_S

private fun secondsBetween(
    workout: Workout, exercise: WorkoutExercise, set: WorkoutSet, next: WorkoutExercise, nextSet: WorkoutSet, usual: Long,
): Long {
    if (next.id == exercise.id) {
        if (nextSet.type == SetType.DROP) return 0
        if (nextSet.type == SetType.REST_PAUSE) return minOf(usual, REST_PAUSE_S)
    }
    // In a superset, the rest comes once everything in it had its turn.
    val sameRound = exercise.superset != null && next.superset == exercise.superset &&
        workout.exercises.indexOfFirst { it.id == next.id } > workout.exercises.indexOfFirst { it.id == exercise.id }
    if (sameRound) return 0
    return if (set.type == SetType.WARM_UP) minOf(usual, WARM_UP_REST_S) else usual
}

/** Such as "Set 3 of 4 · 80 kg × 8". Numbers that aren't filled in are left out. */
internal fun Rest.nextText(): String = listOfNotNull(place(), amount()).joinToString(" · ")

private fun Rest.place(): String {
    val alike = next.sets.filter { it.type == nextSet.type }
    val place = "${alike.indexOfFirst { it.id == nextSet.id } + 1} of ${alike.size}"
    return when (nextSet.type) {
        SetType.WORKING -> "Set $place"
        SetType.WARM_UP -> "Warm-up $place"
        SetType.DROP -> "Drop set"
        SetType.REST_PAUSE -> "Rest-pause"
    }
}

private fun Rest.amount(): String? {
    val weight = nextSet.weightG?.takeIf { it != 0L }?.let { "${unit.shownLoad(it).toPlainString()} ${unit.name.lowercase()}" }
    val work = nextSet.reps?.let { if (weight == null) "$it reps" else "$it" } ?: nextSet.seconds?.let(::clock)
    return listOfNotNull(weight, work).joinToString(" × ").ifEmpty { null }
}

/** Seconds as people read them on a timer: 90 is 1:30. */
internal fun clock(seconds: Long): String = "%d:%02d".format(seconds / 60, seconds % 60)

/** Rounded up, so that a timer shows 0:00 only once it is over. */
internal fun secondsLeft(endsAt: Instant, now: Instant): Long = ceil((endsAt.toEpochMilli() - now.toEpochMilli()) / 1000.0).toLong().coerceAtLeast(0)
