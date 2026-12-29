package com.thelab.workouts.timer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thelab.core.data.LabStore
import com.thelab.core.data.Record
import com.thelab.core.data.Workout
import com.thelab.core.data.undoAutomatic
import com.thelab.core.isShown
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.rememberNotificationPermission
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.library.changeSettings
import com.thelab.workouts.session.WorkoutLog
import com.thelab.workouts.session.now
import com.thelab.workouts.session.timeText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

/** The time, for pictures and tests that need a made-up one. */
internal val LocalRestClock = staticCompositionLocalOf<() -> Instant> { Instant::now }

/** In seconds. Zero is no timer. */
internal val LENGTHS = listOf(0L, 30, 45, 60, 90, 120, 150, 180, 240, 300)

/** What to show about the rest. */
private data class Shown(val rest: Rest?, val lengthNow: Long, val fromProgram: Boolean)

/** Of [rest], counting down. Zero without one. */
@Composable
internal fun rememberSecondsLeft(rest: Rest?): Long = rememberSeconds(rest) { rest?.secondsLeft(it) ?: 0 }

/** Whole seconds, so that the screen is drawn once a second and not on every look at the clock. */
@Composable
private fun rememberSeconds(rest: Rest?, count: (Instant) -> Long): Long {
    val clock = LocalRestClock.current
    var seconds by remember(rest) { mutableLongStateOf(count(clock())) }
    if (rest != null) LaunchedEffect(rest) {
        while (true) {
            seconds = count(clock())
            delay(100)
        }
    }
    return seconds
}

/** The countdown at the bottom of the workout screen. Takes no room before the first set and after the last. */
@Composable
internal fun RestLine(workout: Record<Workout>) {
    if (!isShown(REST_TIMER_PART)) return
    val context = LocalContext.current
    val timer = RestTimer.of(context)
    val scope = rememberCoroutineScope()
    val change by timer.change.collectAsStateWithLifecycle()
    val shown = rememberSaved(workout, change) {
        val rest = rest(workout.id, workout.data, change)
        Shown(rest, rest?.let { restLength(it.exercise) } ?: 0, rest?.exercise?.restS != null)
    }.value
    val rest = shown?.rest ?: return
    var choosing by rememberSaveable { mutableStateOf(false) }

    val clock = LocalRestClock.current
    val left = rememberSecondsLeft(rest)
    val ago = rememberSeconds(rest) { rest.secondsSince(it) }

    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClickLabel = "Change how long to rest") { choosing = true }.heightIn(min = 52.dp), Arrangement.Center) {
                if (left > 0) {
                    Text("Rest ${timeText(left)}", style = MaterialTheme.typography.headlineMedium)
                    LabHint("Tap to change")
                } else {
                    Text(if (rest.endsAt == null) "No rest" else "Rest over", style = MaterialTheme.typography.titleLarge)
                    LabHint("Last set ${timeText(ago)} ago")
                }
            }
            FilledTonalButton({ scope.launch { timer.addTime(rest, clock()) } }, Modifier.heightIn(min = 52.dp), shape = MaterialTheme.shapes.small) { Text("+${RestTimer.MORE_S} s") }
            if (left > 0) {
                FilledTonalButton({ scope.launch { timer.skip(rest, clock()) } }, Modifier.heightIn(min = 52.dp), shape = MaterialTheme.shapes.small) { Text("Skip") }
            }
        }
        if (left > 0) LabBar(left.toFloat() / rest.secondsLeft(rest.startedAt))
        AskForLockScreen()
    }

    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            confirmButton = { TextButton({ choosing = false }) { Text("Cancel") } },
            title = { Text("Rest after ${rest.exercise.exercise.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LengthChips(shown.lengthNow) { seconds ->
                        choosing = false
                        scope.launch {
                            if (shown.fromProgram) {
                                WorkoutLog.of(context).change(workout.id, "Changed the rest") { it.withRest(rest.exercise.id, seconds) }.join()
                            } else {
                                LabStore.of(context).edit { changeSettings(rest.exercise.exerciseId) { copy(restS = seconds) } }
                            }
                            timer.forgetChange()
                        }
                    }
                    LabHint(if (shown.fromProgram) "Your program sets this one. A change here is only for this workout." else "Used for this exercise from now on.")
                }
            },
        )
    }
}

private fun Workout.withRest(exerciseId: String, seconds: Long) =
    copy(exercises = exercises.map { if (it.id == exerciseId) it.copy(restS = seconds) else it })

/** On an exercise's own page. [saved] is `null` while the app decides. */
@Composable
internal fun RestCard(exerciseId: String, saved: Long?, onChange: (Long) -> Unit) {
    if (!isShown(REST_TIMER_PART)) return
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    val today = rememberToday()
    val learned = rememberSaved(exerciseId, saved, today) { listOfNotNull(learnedRest(exerciseId, saved, today)) }.value?.firstOrNull()
    LabCard(title = "Rest after a set") {
        LengthChips(saved ?: USUAL_REST_S, onChange)
        LabHint("A program that sets its own rest goes first.")
        if (learned != null) {
            LabHint("The app changed this from ${timeText(learned.from)} to ${timeText(learned.to)}. ${learned.change.data.why}")
            if (learned.change.canUndo) {
                TextButton({ scope.launch { runCatching { store.edit { undoAutomatic(learned.change.id, now()) } } } }, Modifier.heightIn(min = 48.dp)) { Text("Undo") }
            }
        }
    }
}

@Composable
private fun LengthChips(selected: Long, onPick: (Long) -> Unit) {
    // One that isn't in the list, such as from a program, still shows as chosen.
    val lengths = (LENGTHS + selected).distinct().sorted()
    LabChips(lengths, listOf(selected), { if (it == 0L) "No timer" else timeText(it) }, onPick)
}

@Composable
private fun AskForLockScreen() {
    val permission = rememberNotificationPermission()
    val timer = RestTimer.of(LocalContext.current)
    // The rest that is already running shows up too, however the owner said yes.
    LaunchedEffect(permission.allowed) {
        if (permission.allowed) timer.update()
    }
    if (!permission.allowed) {
        TextButton(permission.ask, Modifier.fillMaxWidth()) { Text("Show the timer on the lock screen") }
    }
}
