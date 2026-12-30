package com.thelab.workouts.feeling

import com.thelab.core.data.Best
import com.thelab.core.data.Feeling
import com.thelab.core.data.Feeling.Question
import com.thelab.core.data.Readiness
import com.thelab.core.data.Reader
import com.thelab.core.data.SetType
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.easeBack
import com.thelab.core.data.feeling
import com.thelab.core.data.isLighter
import com.thelab.core.data.isReady
import com.thelab.core.data.lifePause
import com.thelab.core.data.readiness
import com.thelab.core.data.recordsIn
import com.thelab.core.data.toBeat
import com.thelab.core.data.whileText
import com.thelab.workouts.session.changeExercise
import com.thelab.workouts.session.now
import com.thelab.workouts.session.text
import com.thelab.workouts.session.tick
import java.time.LocalDate

/* What to suggest for a workout by how the owner feels. Nothing here is saved or changes a workout. */

/** With this many reps more than planned, a record is still something to try on a good day. */
private const val MOST_MORE = 2L

/** A set that would be a record, with [more] reps than planned. */
internal data class RecordToTry(val exercise: WorkoutExercise, val set: WorkoutSet, val more: Long)

/**
 * @property feeling what was answered so far.
 * @property readiness `null` until everything is answered.
 * @property hold why a great day is no reason for more, such as "this is a lighter week".
 * @property record only on a day to push.
 */
internal data class FeelingAdvice(val feeling: Feeling? = null, val readiness: Readiness? = null, val hold: String? = null, val record: RecordToTry? = null)

/** [workout] is only asked for on a day to push, because it takes the whole past of its lifts to find a record. */
internal fun Reader.feelingAdvice(day: LocalDate, estimates: Boolean, workoutId: String = "", workout: () -> Workout?): FeelingAdvice {
    val feeling = feeling(day)
    val readiness = feeling?.readiness
    if (readiness != Readiness.PUSH) return FeelingAdvice(feeling, readiness)
    val hold = when {
        lifePause() != null -> "you're on hold ${lifePause()!!.reason.whileText}"
        isLighter(day) -> "this is a lighter week"
        easeBack(day) != null -> "you're still building back up after time off"
        else -> null
    }
    return if (hold != null) FeelingAdvice(feeling, Readiness.AS_PLANNED, hold) else FeelingAdvice(feeling, readiness, record = workout()?.let { recordToTry(it, workoutId, estimates) })
}

/** The closest record in [workout]: the one that takes the fewest extra reps, and of those the first lift. */
internal fun Reader.recordToTry(workout: Workout, workoutId: String, estimates: Boolean): RecordToTry? = workout.exercises.mapNotNull { exercise ->
    val set = exercise.sets.firstOrNull { it.type == SetType.WORKING && it.doneAt == null && it.reps != null && exercise.isReady(it) } ?: return@mapNotNull null
    val past = toBeat(workoutId, workout, exercise.exerciseId)
    (0..MOST_MORE).firstNotNullOfOrNull { more ->
        val tried = set.copy(reps = set.reps!! + more)
        val done = workout.changeExercise(exercise.id) { it.copy(sets = it.sets.map { one -> if (one.id == set.id) tried else one }) }.tick(set.id, now())
        RecordToTry(exercise, tried, more).takeIf { done.recordsIn(exercise.exerciseId, past).any { it.now.set.id == set.id && (estimates || it.now.best != Best.ESTIMATED_MAX) } }
    }
}.minByOrNull { it.more }

internal val Question.label get() = when (this) {
    Question.SLEEP -> "Sleep"
    Question.MUSCLES -> "Muscles"
    Question.ENERGY -> "Energy"
}

internal val Readiness.title get() = when (this) {
    Readiness.PUSH -> "Go for it"
    Readiness.AS_PLANNED -> "Train as planned"
    Readiness.EASIER -> "Take it easier"
}

/** How the workout can be made easier from where the owner reads this. */
internal enum class WayToEase { BUTTON_HERE, ONCE_STARTED, NONE, IS_EASIER }

/** The suggestion in words. `null` until everything is answered. */
internal fun FeelingAdvice.text(workoutName: String, unit: WeightUnit, ease: WayToEase): String? = when (readiness) {
    null -> null
    Readiness.PUSH -> when {
        record == null -> "No record is within reach today. Take an extra rep where a set feels good."
        record.more == 0L -> "Your plan has a record in it: ${record.text(unit)}."
        else -> "A good day to try a record: ${record.text(unit)}. That's ${if (record.more == 1L) "1 rep" else "${record.more} reps"} more than planned."
    }
    Readiness.AS_PLANNED -> if (hold == null) "$workoutName as written." else "You feel great, but $hold. Stick to the plan."
    Readiness.EASIER -> when (ease) {
        WayToEase.BUTTON_HERE -> "\"Not feeling it\" takes off a third of the sets and about 10% of the weight. It won't count as getting weaker."
        WayToEase.ONCE_STARTED -> "Start it, then tap \"Not feeling it\" for fewer sets and less weight. It won't count as getting weaker."
        WayToEase.NONE -> "Stop your sets a rep or two early, and leave out what doesn't feel right."
        WayToEase.IS_EASIER -> "This workout is the easier one already."
    }
}

private fun RecordToTry.text(unit: WeightUnit) = "${exercise.exercise.name} ${set.text(exercise.exercise.tracking, unit)}"

/** Such as "Sleep 4, muscles 3, energy 5", with only what was answered. */
internal fun Feeling.text() = Question.entries.mapNotNull { question -> this[question]?.let { "${question.label.lowercase()} $it" } }.joinToString().replaceFirstChar(Char::uppercase)
