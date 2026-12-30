package com.thelab.workouts.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.Best
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.doneSets
import com.thelab.core.data.finishedWorkouts
import com.thelab.core.data.isLighter
import com.thelab.core.data.newRecords
import com.thelab.core.data.preferences
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.SEND_TO_FRIENDS
import com.thelab.core.ui.SHARE_CARDS_PART
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.PastWorkout
import com.thelab.workouts.clubs.CLUBS_PART
import com.thelab.workouts.clubs.PlateClubs
import com.thelab.workouts.easier.EASIER_HINT
import com.thelab.workouts.goals.StrengthGoals
import com.thelab.workouts.goals.goalsShown
import com.thelab.workouts.session.REPS_IN_RESERVE
import com.thelab.workouts.session.askAbout
import com.thelab.workouts.session.rirText
import com.thelab.workouts.session.text
import com.thelab.workouts.share.ShareWorkout

private const val PAGE = 20

@Composable
internal fun WorkoutHistoryScreen(navigator: Navigator) {
    val today = rememberToday()
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    // One more than is shown, to know whether there are earlier ones.
    val saved = rememberSaved(shown) { finishedWorkouts(shown + 1) }
    LabScreen(title = "History", onBack = navigator::back) {
        if (saved.unreadable) LabUnreadable()
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LabSecondaryButton("Records", { navigator.open(Records) }, Modifier.weight(1f), icon = LabIcons.record)
            if (isShown(WEEKLY_SETS_PART)) LabSecondaryButton("Weekly sets", { navigator.open(WeeklySets) }, Modifier.weight(1f), icon = LabIcons.bars)
        }
        if (goalsShown() || isShown(CLUBS_PART)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (goalsShown()) LabSecondaryButton("Strength goals", { navigator.open(StrengthGoals) }, Modifier.weight(1f), icon = LabIcons.goal)
                if (isShown(CLUBS_PART)) LabSecondaryButton("Plate clubs", { navigator.open(PlateClubs) }, Modifier.weight(1f), icon = LabIcons.lift)
            }
        }
        val workouts = saved.value ?: return@LabScreen
        if (workouts.isEmpty()) LabHint("No finished workouts yet. Each one shows up here with everything you did.")
        for ((id, _, workout) in workouts.take(shown)) {
            LabCard(title = workout.name, onClick = { navigator.open(PastWorkout(id)) }) {
                LabHint(workout.summary(today))
                val names = workout.doneSets.map { (exercise, _) -> exercise.exercise.name }.distinct()
                if (names.isNotEmpty()) Text(names.joinToString(), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (workouts.size > shown) LabSecondaryButton("Show earlier workouts", onClick = { shown += PAGE })
    }
}

/** [workout] is `null` once it was deleted. */
private data class Past(val workout: Workout?, val records: Map<String, List<Best>>, val unit: WeightUnit, val lighter: Boolean)

@Composable
internal fun PastWorkoutScreen(key: PastWorkout, navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(key) {
        val workout = get(WORKOUT, key.workoutId)?.data
        Past(workout, workout?.let { newRecords(key.workoutId, it) }.orEmpty(), preferences().weightUnit, workout != null && isLighter(workout.day))
    }
    val past = saved.value
    LabScreen(
        title = when {
            past == null -> "Workout"
            past.workout == null -> "Workout deleted"
            else -> past.workout.name
        },
        onBack = navigator::back,
        actions = {
            if (past?.workout?.doneSets?.isNotEmpty() == true && isShown(SHARE_CARDS_PART)) LabIconButton(LabIcons.share, SEND_TO_FRIENDS) { navigator.open(ShareWorkout(key.workoutId)) }
            AskClaudeButton(past?.workout?.let { askAbout(it, emptyMap(), past.unit, today) })
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        val workout = past?.workout ?: return@LabScreen
        LabHint(workout.summary(today))
        if (workout.easier) LabHint(EASIER_HINT)
        if (past.lighter) LabHint("Part of a lighter week, with half the sets.")
        workout.note?.let { Text(it) }
        val done = workout.exercises.map { it to it.sets.filter { set -> set.doneAt != null } }.filter { (_, sets) -> sets.isNotEmpty() }
        if (done.isEmpty()) LabHint("No sets were done in this workout.")
        val maxShown = isShown(ESTIMATED_MAX_PART)
        for ((exercise, sets) in done) {
            LabCard(title = exercise.exercise.name, onClick = { navigator.open(ExerciseInfo(exercise.exerciseId)) }) {
                exercise.note?.let { LabHint(it) }
                SetLines(exercise, sets, past.unit) { set -> past.records[set.id].orEmpty().filter { maxShown || it != Best.ESTIMATED_MAX } }
            }
        }
        LabSecondaryButton("Change this workout", onClick = { navigator.open(DoWorkout(key.workoutId)) }, icon = LabIcons.edit)
    }
}

/** One line for each set, numbered the way a lifter counts: warm-ups and drop sets have no number of their own. */
@Composable
internal fun SetLines(exercise: WorkoutExercise, sets: List<WorkoutSet>, unit: WeightUnit, records: (WorkoutSet) -> List<Best> = { emptyList() }) {
    var number = 0
    val rirShown = isShown(REPS_IN_RESERVE)
    for (set in sets) {
        val label = when (set.type) {
            SetType.WORKING -> "Set ${++number}"
            SetType.WARM_UP -> "Warm-up"
            SetType.DROP -> "Drop set"
            SetType.REST_PAUSE -> "Rest-pause"
        }
        Line(label, set.text(exercise.exercise.tracking, unit), hint = set.rirTenths?.takeIf { rirShown }?.let { "${rirText(it)} in reserve" })
        for (best in records(set)) {
            Text(
                "Record: ${best.recordText(exercise.exercise.tracking, set)}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

internal fun Best.recordText(tracking: Tracking, set: WorkoutSet) = when (this) {
    Best.ESTIMATED_MAX -> "highest estimated max"
    Best.WEIGHT -> if (tracking == Tracking.BODYWEIGHT_REPS && (set.weightG ?: 0) <= 0) "least help" else "heaviest weight"
    Best.REPS -> "most reps"
    Best.TIME -> "longest"
    Best.DISTANCE -> "farthest"
}

/** A label with a number at the end of the line, and an optional [hint] below the label. */
@Composable
internal fun Line(label: String, value: String, hint: String? = null) =
    Line(label, hint) { Text(value, style = MaterialTheme.typography.titleMedium) }

/** Like the other [Line], with anything at its [end]. */
@Composable
internal fun Line(label: String, hint: String?, onClick: (() -> Unit)? = null, end: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick).heightIn(min = 48.dp))
            .semantics(mergeDescendants = true) {}
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) LabHint(hint)
        }
        end()
    }
}
