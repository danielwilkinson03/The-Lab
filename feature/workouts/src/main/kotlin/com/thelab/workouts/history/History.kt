package com.thelab.workouts.history

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.Best
import com.thelab.core.data.BestSet
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.doneSets
import com.thelab.core.data.finishedWorkouts
import com.thelab.core.data.shown
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.workouts.PastWorkout
import com.thelab.workouts.WorkoutHistory
import com.thelab.workouts.addedText
import com.thelab.workouts.distanceText
import com.thelab.workouts.loadText
import com.thelab.workouts.timeText
import java.time.Duration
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
    val today = rememberToday()
    // In a list, because "no workout yet" is an answer too.
    val saved = rememberSaved { finishedWorkouts(1).map { it.data } }
    LabCard(title = "History and records", onClick = { navigator.open(WorkoutHistory) }) {
        if (saved.unreadable) LabUnreadable()
        val last = (saved.value ?: return@LabCard).firstOrNull()
        if (last == null) {
            LabHint("Your finished workouts, records and weekly sets show up here.")
        } else {
            Text("Last: ${last.name}")
            LabHint(last.summary(today))
        }
    }
}

/** Such as "Yesterday · 52 min · 18 sets". Warm-ups aren't counted, and a drop set belongs to the set before it. */
internal fun Workout.summary(today: LocalDate): String {
    val minutes = endedAt?.let { Duration.between(at, it).toMinutes() }?.takeIf { it > 0 }
    val time = minutes?.let { if (it < 60) "$it min" else "${it / 60} h ${it % 60} min" }
    return listOfNotNull(day.text(today), time, setsText(workingSets)).joinToString(" · ")
}

internal val Workout.workingSets get() = doneSets.count { (_, set) -> set.type == SetType.WORKING }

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
    Best.WEIGHT -> if (tracking == Tracking.BODYWEIGHT_REPS) unit.addedText(value) else unit.loadText(value)
    Best.REPS -> "$value"
    Best.TIME -> timeText(value)
    Best.DISTANCE -> unit.distanceText(value)
}

/** An estimate, so no more than one decimal. */
private fun WeightUnit.estimateText(grams: Long) = "${shown(grams).toPlainString()} ${name.lowercase()}"
