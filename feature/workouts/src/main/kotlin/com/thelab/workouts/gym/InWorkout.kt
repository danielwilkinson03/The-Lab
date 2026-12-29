package com.thelab.workouts.gym

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.GYM
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.gyms
import com.thelab.core.data.newId
import com.thelab.core.data.preferences
import com.thelab.core.data.shownLoad
import com.thelab.core.isShown
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabMenuItem
import com.thelab.core.ui.rememberSaved
import com.thelab.workouts.Gyms
import com.thelab.workouts.advice.suggestions
import com.thelab.workouts.easier.easier
import com.thelab.workouts.session.WorkoutLog
import com.thelab.workouts.session.withRestPausesLikeTheirSet
import java.math.BigDecimal

/* What gyms, plates and warm-ups add to the workout screen. */

/** What [exercise] can be done with at a gym. */
internal fun Reader.loadsIn(exercise: WorkoutExercise, gymId: String?) =
    loadsFor(gymId?.let { get(GYM, it) }?.data, exercise.exerciseId, exercise.exercise, preferences().weightUnit)

/** The weight for a set planned as a part of the most the owner can lift, such as 85%. */
internal fun Loads.percentOf(maxG: Long, percentTenths: Long): Long = nearest(maxG * percentTenths / 1000)

/** The same, for a [workout] that can be an easier one. */
private fun Loads.percentOf(maxG: Long, percentTenths: Long, workout: Workout, exercise: WorkoutExercise): Long =
    percentOf(maxG, percentTenths).let { if (workout.easier) easier(it, null, exercise.exercise.tracking).first ?: it else it }

/** Goes on at another gym. Percentages and suggestions are worked out again for what it has, unless the owner changed the weight. */
internal fun Reader.movedTo(workout: Workout, gymId: String): Workout = workout.copy(
    gymId = gymId,
    exercises = workout.exercises.map { exercise ->
        val before = suggestions(exercise, workout)
        val after = suggestions(exercise, workout.copy(gymId = gymId))
        val max = get(EXERCISE_SETTINGS, exercise.exerciseId)?.data?.maxG
        val old = loadsIn(exercise, workout.gymId)
        val new = loadsIn(exercise, gymId)
        exercise.copy(
            sets = exercise.sets.mapIndexed { i, set ->
                val percent = set.plan?.takeIf { it.weightG == null }?.percentTenths
                val (was, now) = before[i] to after[i]
                when {
                    set.doneAt != null || set.weightG == null -> set
                    was?.weightG != null && now?.weightG != null ->
                        if (set.weightG == was.weightG) set.copy(weightG = now.weightG, reps = if (set.reps == was.reps) now.reps else set.reps) else set
                    max != null && percent != null && set.weightG == old.percentOf(max, percent, workout, exercise) ->
                        set.copy(weightG = new.percentOf(max, percent, workout, exercise))
                    else -> set
                }
            }.withRestPausesLikeTheirSet { main, i -> exercise.sets[i].weightG == exercise.sets[main].weightG },
        )
    },
)

/** Which gym [workout] is in, under its title. Tapping it picks another. [onMenu] saves what is being typed first. */
@Composable
internal fun GymLine(workout: Record<Workout>, navigator: Navigator, onMenu: () -> Unit) {
    if (!isShown(PLATES_PART)) return
    val gyms = rememberSaved { gyms() }.value ?: return
    // Without any gym there is nothing to pick. The Workouts tab offers to add one.
    if (gyms.isEmpty()) return
    val log = WorkoutLog.of(LocalContext.current)
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = {
            onMenu()
            open = true
        }, Modifier.heightIn(min = 48.dp)) {
            Text("Gym: ${gyms.firstOrNull { it.id == workout.data.gymId }?.data?.name ?: "none"}")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((id, _, gym) in gyms) {
                LabMenuItem(gym.name, if (id == workout.data.gymId) LabIcons.check else LabIcons.place, onClick = {
                    open = false
                    log.moveTo(workout.id, id)
                })
            }
            LabMenuItem("Change or add a gym", LabIcons.edit, onClick = {
                open = false
                navigator.open(Gyms)
            })
        }
    }
}

/** What to put on for the set that is next, or that is being typed. Shows nothing for an exercise without plates. */
@Composable
internal fun PlatesLine(exercise: WorkoutExercise, weightG: Long?, gymId: String?) {
    if (weightG == null || !isShown(PLATES_PART)) return
    val loads = rememberSaved(exercise.exerciseId, exercise.exercise, gymId) { loadsIn(exercise, gymId) }.value ?: return
    val plates = remember(loads, weightG) { loads.plates(weightG) } ?: return
    LabHint(loads.textOf(plates, weightG))
}

/** What to put on for [weightG], which says so when this gym can only come close to it. */
internal fun Loads.textOf(plates: PlateSetup, weightG: Long): String =
    if (has(weightG)) plates.text else "Closest here: ${plates.unit.text(plates.weightG)}, ${plates.text}"

/** How far the next heavier and lighter weight are. `null` when there is none, or the gym doesn't say. */
internal class WeightSteps(val up: BigDecimal?, val down: BigDecimal?)

/** The steps from [weightG], so that the plus and minus keys only land on weights this gym has. */
@Composable
internal fun rememberWeightSteps(exercise: WorkoutExercise, weightG: Long?, unit: WeightUnit, gymId: String?): WeightSteps? {
    val loads = rememberSaved(exercise.exerciseId, exercise.exercise, gymId) { loadsIn(exercise, gymId) }.value
    return remember(loads, weightG, unit) {
        if (loads == null || !loads.known || weightG == null || weightG < 0) return@remember null
        val now = unit.shownLoad(weightG)
        fun away(next: Long?) = next?.takeIf { it >= 0 }?.let { (unit.shownLoad(it) - now).abs() }?.takeIf { it.signum() > 0 }
        WeightSteps(away(loads.above(weightG)), away(loads.below(weightG)))
    }
}

/** Worked-out warm-ups for [exercise], or none when it already has some, was started, or needs none. */
private fun Reader.warmUpsFor(workout: Workout, exercise: WorkoutExercise): List<WarmUpSet> {
    if (exercise.sets.any { it.type == SetType.WARM_UP || it.doneAt != null }) return emptyList()
    if (exercise.exercise.tracking !in listOf(Tracking.WEIGHT_REPS, Tracking.BODYWEIGHT_REPS)) return emptyList()
    val working = exercise.sets.firstOrNull { it.type == SetType.WORKING }?.weightG ?: return emptyList()
    val earlier = workout.exercises.takeWhile { it.id != exercise.id }
    return warmUps(working, loadsIn(exercise, workout.gymId), alreadyWarm = earlier.any { it.exercise.mainMuscle == exercise.exercise.mainMuscle })
}

/** Puts the worked-out warm-ups before the first set. */
internal fun Reader.withWarmUps(workout: Workout, exerciseId: String): Workout = workout.copy(
    exercises = workout.exercises.map { exercise ->
        if (exercise.id != exerciseId) return@map exercise
        val body = exercise.exercise.tracking == Tracking.BODYWEIGHT_REPS
        val sets = warmUpsFor(workout, exercise).map {
            WorkoutSet(newId(), SetType.WARM_UP, null, null, it.weightG.takeIf { weight -> !body || weight != 0L }, it.reps, null, null, null)
        }
        exercise.copy(sets = sets + exercise.sets)
    },
)

/** The weights of the warm-ups that [withWarmUps] would add, such as "45, 115, 155 lb", or `null` when there are none. */
@Composable
internal fun rememberWarmUps(exercise: WorkoutExercise, workout: Record<Workout>): String? {
    if (!isShown(PLATES_PART)) return null
    return rememberSaved(workout, exercise) {
        val unit = preferences().weightUnit
        val weights = warmUpsFor(workout.data, exercise).map { unit.shownLoad(it.weightG).toPlainString() }
        if (weights.isEmpty()) "" else "${weights.joinToString()} ${unit.label}"
    }.value?.ifEmpty { null }
}
