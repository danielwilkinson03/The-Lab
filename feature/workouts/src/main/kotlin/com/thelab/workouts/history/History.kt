package com.thelab.workouts.history

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.Best
import com.thelab.core.data.BestSet
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.finishedWorkouts
import com.thelab.core.data.shown
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.Saved
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.workouts.PastWorkout
import com.thelab.workouts.WorkoutHistory
import com.thelab.workouts.session.distanceText
import com.thelab.workouts.session.doneText
import com.thelab.workouts.session.lengthText
import com.thelab.workouts.session.loadText
import com.thelab.workouts.session.timeText
import java.time.LocalDate

val ESTIMATED_MAX_PART = FeaturePart("workouts.estimated_max", "Estimated one-rep max", "Worked out from your sets, for records and charts")
val WEEKLY_SETS_PART = FeaturePart("workouts.weekly_sets", "Weekly sets per muscle")

/** L7: past workouts and records. See docs/WORKOUTS.md. The sums are in `LiftRecords.kt`. */
internal fun EntryProviderScope<NavKey>.historyScreens(navigator: Navigator) {
    entry<WorkoutHistory> { WorkoutHistoryScreen(navigator) }
    entry<PastWorkout> { PastWorkoutScreen(it, navigator) }
    entry<Records> { RecordsScreen(navigator) }
    entry<WeeklySets> { WeeklySetsScreen(navigator) }
}

/** The last workout, and the way to all of them. */
@Composable
internal fun HistoryCard(navigator: Navigator) {
    // In a list, because "no workout yet" is an answer too.
    val saved = rememberSaved { finishedWorkouts(1).map { it.data } }
    HistoryCard(saved, rememberToday(), onClick = { navigator.open(WorkoutHistory) })
}

@Composable
internal fun HistoryCard(saved: Saved<List<Workout>>, today: LocalDate, onClick: () -> Unit) {
    LabCard(title = "History and records", icon = LabIcons.history, onClick = onClick) {
        if (saved.unreadable) return@LabCard LabUnreadable()
        val last = saved.value?.firstOrNull()
        // Always two lines, also while loading, so that the cards below don't move away from under a tap.
        Text(if (last != null) "Last: ${last.name}" else if (saved.value != null) "No finished workouts yet" else "", maxLines = 1, overflow = TextOverflow.Ellipsis)
        LabHint(last?.summary(today) ?: if (saved.value != null) "Your records and weekly sets show up here too." else "")
    }
}

/** Such as "Yesterday · 52 min · 18 sets". */
internal fun Workout.summary(today: LocalDate): String =
    listOfNotNull(day.text(today), lengthText(), doneText()).joinToString(" · ")

internal fun setsText(sets: Int) = if (sets == 1) "1 set" else "$sets sets"

/** What a record is called next to its number. */
internal fun BestSet.label(): String = when (best) {
    Best.ESTIMATED_MAX -> "Estimated max"
    Best.WEIGHT -> when {
        tracking != Tracking.BODYWEIGHT_REPS -> "Heaviest"
        value > 0 -> "Most added"
        else -> "Least help"
    }
    Best.REPS -> "Most reps"
    Best.TIME -> "Longest"
    Best.DISTANCE -> "Farthest"
}

internal fun BestSet.valueText(unit: WeightUnit): String = when (best) {
    Best.ESTIMATED_MAX -> unit.estimateText(value)
    Best.WEIGHT -> if (tracking == Tracking.BODYWEIGHT_REPS) (if (value == 0L) "Bodyweight" else unit.loadText(value, bodyweight = true)) else unit.loadText(value, bodyweight = false)
    Best.REPS -> "$value"
    Best.TIME -> timeText(value)
    Best.DISTANCE -> distanceText(value, unit)
}

/** An estimate, so no more than one decimal. */
private fun WeightUnit.estimateText(grams: Long) = "${shown(grams).toPlainString()} ${name.lowercase()}"
