package com.thelab.workouts.adjust

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thelab.core.data.AutoMode
import com.thelab.core.data.Record
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.modeOf
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.rememberSaved
import com.thelab.workouts.session.rememberWorkoutLog

/**
 * Says that the sets left of the [exercise] that is next got another weight, with the way back. When the owner wants to
 * be asked, it asks. Takes no room when the last set went about as planned.
 */
@Composable
internal fun AdjustLine(record: Record<Workout>, exercise: WorkoutExercise) {
    val log = rememberWorkoutLog()
    val latest by Adjustments.of(LocalContext.current).latest.collectAsStateWithLifecycle()
    val adjusted = latest?.takeIf { it.workoutId == record.id } ?: Adjusted(record.id)
    // A change that was undone somewhere else, or typed over, is no longer there to talk about.
    val made = adjusted.of(exercise)?.takeIf { change -> exercise.sets.any { it.doneAt == null && it.id in change.sets && it.load == change.sets.getValue(it.id).after } }
    val offered = rememberSaved(record, exercise.id, adjusted) {
        listOfNotNull(if (made != null || modeOf(SETS_LEFT) != AutoMode.ASK || isRefused(adjusted, exercise.id)) null else adjustment(record.data, exercise.id))
    }.value?.firstOrNull()
    val shown = made ?: offered ?: return
    val keep = @Composable { TextButton({ log.keepWeight(record.id, exercise.id) }, Modifier.heightIn(min = 48.dp)) { Text("Keep ${shown.from}") } }

    if (made != null) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text("Now ${shown.to} instead of ${shown.from}")
                LabHint(shown.why)
            }
            keep()
        }
    } else {
        Column(Modifier.fillMaxWidth()) {
            LabHint(shown.why)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ log.adjust(record.id, exercise.id) }, Modifier.weight(1f).heightIn(min = 52.dp), shape = MaterialTheme.shapes.small) { Text("Go on with ${shown.to}") }
                keep()
            }
        }
    }
}
