package com.thelab.workouts.easier

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thelab.core.FeaturePart
import com.thelab.core.data.Record
import com.thelab.core.data.Routine
import com.thelab.core.data.Workout
import com.thelab.core.data.nextSet
import com.thelab.core.isShown
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.workouts.session.rememberWorkoutLog

val NOT_FEELING_IT_PART = FeaturePart("workouts.not_feeling_it", "Not feeling it", "One tap makes today's workout easier. Your next weights don't go down because of it.")

/** What the pages of a workout say about one that was made easier. */
internal const val EASIER_HINT = "Made easier for the day, so your next weights don't go by it."

/** On the Workouts tab, next to the button for a short workout: starts [routine] with fewer sets and less weight. */
@Composable
internal fun NotFeelingItButton(programId: String?, routine: Routine, onStart: (String) -> Unit, modifier: Modifier = Modifier) {
    if (!isShown(NOT_FEELING_IT_PART) || programId == null || routine.exercises.isEmpty()) return
    val log = rememberWorkoutLog()
    val befores = Befores.of(LocalContext.current)
    LabSecondaryButton("Not feeling it", onClick = {
        var change: Pair<Workout, Workout>? = null
        log.start(programId, routine, shape = { full -> madeEasier(full).also { change = full to it } }) { id ->
            // Without it, another workout was still going on and is opened instead.
            change?.let { (full, easier) -> befores.set(before(id, full, easier)) }
            onStart(id)
        }
    }, modifier, icon = LabIcons.easier)
}

/** In a workout: makes what is left easier, or says that it is, with the way back. [onTap] saves what is being typed first. */
@Composable
internal fun EasierLine(record: Record<Workout>, onTap: () -> Unit) {
    val workout = record.data
    if (workout.endedAt != null) return
    val log = rememberWorkoutLog()
    val befores = Befores.of(LocalContext.current)
    val latest by befores.before.collectAsStateWithLifecycle()
    // It always says so when it is easier, also when the owner hid the button since.
    if (workout.easier) {
        val before = latest?.takeIf { it.workoutId == record.id && it.canGoBack(workout) }
        return Line("Easier today: fewer sets, less weight", "Back to full".takeIf { before != null }) {
            onTap()
            log.change(record.id, "Back to the full workout") { madeFull(it, before!!) }
        }
    }
    if (!isShown(NOT_FEELING_IT_PART) || workout.nextSet == null) return
    Line("Rough day?", "Not feeling it") {
        onTap()
        log.change(record.id, "Made the rest easier") { full ->
            madeEasier(full).also { if (it != full) befores.set(before(record.id, full, it)) }
        }
    }
}

@Composable
private fun Line(text: String, action: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        LabHint(text, Modifier.weight(1f))
        if (action != null) TextButton(onClick) { Text(action) }
    }
}
