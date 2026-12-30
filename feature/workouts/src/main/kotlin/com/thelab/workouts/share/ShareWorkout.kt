package com.thelab.workouts.share

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.Best
import com.thelab.core.data.NewRecord
import com.thelab.core.data.Reader
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.bestsIn
import com.thelab.core.data.doneSets
import com.thelab.core.data.goesOn
import com.thelab.core.data.preferences
import com.thelab.core.data.recordsIn
import com.thelab.core.data.toBeat
import com.thelab.core.isShown
import com.thelab.core.ui.ShareCard
import com.thelab.core.ui.ShareCardScreen
import com.thelab.core.ui.ShareExtra
import com.thelab.core.ui.ShareSubject
import com.thelab.core.ui.percentUp
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import com.thelab.workouts.session.endOf
import com.thelab.workouts.session.lengthText
import com.thelab.workouts.session.now
import com.thelab.workouts.session.shortText
import com.thelab.workouts.session.text
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** A workout as a picture for friends, or first the record that was set with [setId]. It can still be going on. */
@Serializable
internal data class ShareWorkout(val workoutId: String, val setId: String? = null) : NavKey

internal fun EntryProviderScope<NavKey>.shareScreens(navigator: Navigator) {
    entry<ShareWorkout> { ShareWorkoutScreen(it, navigator) }
}

@Composable
private fun ShareWorkoutScreen(key: ShareWorkout, navigator: Navigator) {
    val today = rememberToday()
    val estimates = isShown(ESTIMATED_MAX_PART)
    val saved = rememberSaved(key, today, estimates) {
        get(WORKOUT, key.workoutId)?.data?.let { workout -> workout.toShare(recordsOf(key.workoutId, workout, estimates), preferences().weightUnit, today) }.orEmpty()
    }
    ShareCardScreen(saved.value, key.setId ?: WHOLE, navigator::back, saved.unreadable)
}

private const val WHOLE = "workout"

/** One for each set that is a record, the same one as on its stamp, by the id of the exercise. */
private fun Reader.recordsOf(id: String, workout: Workout, estimates: Boolean): Map<String, List<NewRecord>> =
    workout.doneSets.map { (exercise, _) -> exercise.exerciseId }.distinct().associateWith { exerciseId ->
        workout.recordsIn(exerciseId, toBeat(id, workout, exerciseId)).filter { estimates || it.now.best != Best.ESTIMATED_MAX }.distinctBy { it.now.set.id }
    }.filterValues { it.isNotEmpty() }

/** The whole workout and each of its [records], by the id of the exercise. Notes stay out of it. Empty when no set was done. */
internal fun Workout.toShare(records: Map<String, List<NewRecord>>, unit: WeightUnit, today: LocalDate): List<ShareSubject> {
    val done = doneSets.groupBy({ (exercise, _) -> exercise.exerciseId }, { it })
    if (done.isEmpty()) return emptyList()
    val names = done.mapValues { (_, sets) -> sets.first().first.exercise.name }
    val tops = done.map { (id, sets) -> Top(names.getValue(id), bestsIn(id).firstOrNull()?.set ?: sets.last().second, sets.first().first.exercise.tracking, sets.count { !it.second.type.goesOn }) }

    fun whole(weights: Boolean): ShareCard {
        val length = listOfNotNull(ShareExtra("Time", listOf("Done in ${lengthText() ?: lengthText(at, endOf(this, now()))}")).takeIf { endedAt == null || lengthText() != null })
        val only = tops.singleOrNull()
        // One exercise, such as a run, says more than the number of sets.
        if (only != null) return ShareCard(name, only.text(unit, weights), only.name.takeIf { it != name }, length)
        val sets = tops.sumOf { it.sets }
        return ShareCard(
            name, "$sets", if (sets == 1) "set done" else "sets done",
            listOfNotNull(
                ShareExtra("Records", listOf("New ${if (records.size == 1) "record" else "records"}: ${records.keys.joinToString { names.getValue(it) }}")).takeIf { records.isNotEmpty() },
                ShareExtra("Exercises", rows = tops.map { it.name to it.text(unit, weights) }),
            ) + length,
        )
    }

    val whole = whole(weights = true)
    return listOf(ShareSubject(WHOLE, "Whole workout", whole, whole(weights = false).takeIf { it != whole })) +
        records.flatMap { (id, all) ->
            // An exercise can have two: the highest estimated max, and the heaviest weight.
            all.map { it.toShare(names.getValue(id), if (all.size == 1) "record" else it.now.set.text(it.now.tracking, unit), unit, today) }
        }
}

/** The best set of an exercise. */
private class Top(val name: String, val set: WorkoutSet, val tracking: Tracking, val sets: Int) {
    fun text(unit: WeightUnit, weights: Boolean) = when {
        weights -> set.text(tracking, unit)
        // The reps alone would look like all there was to it.
        tracking == Tracking.WEIGHT_REPS -> if (sets == 1) "1 set" else "$sets sets"
        else -> set.copy(weightG = null).text(tracking, unit)
    }
}

private fun NewRecord.toShare(exercise: String, label: String, unit: WeightUnit, today: LocalDate): ShareSubject {
    val card = ShareCard("New record", now.set.text(now.tracking, unit), exercise, listOf(ShareExtra("What it beat", listOf(text(unit, today)))))
    val inWeight = now.best == Best.ESTIMATED_MAX || now.best == Best.WEIGHT
    val up = if (now.tracking == Tracking.WEIGHT_REPS) percentUp(before.value, now.value) else null
    val withoutWeights = when {
        !inWeight -> card.copy(big = now.set.copy(weightG = null).text(now.tracking, unit))
        up != null -> ShareCard(
            "New record", "+$up", exercise,
            listOf(ShareExtra("What it beat", listOf("${if (now.best == Best.ESTIMATED_MAX) "Estimated max" else "Heaviest"}, compared with ${before.day.shortText(today)}"))),
        )
        else -> ShareCard("New record", exercise, null)
    }
    return ShareSubject(now.set.id, "$exercise $label", card, withoutWeights.takeIf { it != card })
}
