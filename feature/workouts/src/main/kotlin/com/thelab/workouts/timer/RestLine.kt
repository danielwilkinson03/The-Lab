package com.thelab.workouts.timer

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thelab.core.data.LabStore
import com.thelab.core.data.Record
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.isShown
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.rememberSaved
import com.thelab.workouts.library.changeSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

/** The time, for pictures and tests that need a made-up one. */
internal val LocalRestClock = staticCompositionLocalOf<() -> Instant> { Instant::now }

/** In seconds. Zero is no timer. */
private val LENGTHS = listOf(0L, 30, 45, 60, 90, 120, 150, 180, 240, 300)

/** What to show about the rest. */
private data class Shown(val rest: Rest?, val lengthNow: Long, val fromProgram: Boolean)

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
    var now by remember { mutableStateOf(clock()) }
    LaunchedEffect(rest) {
        while (true) {
            now = clock()
            delay(200)
        }
    }

    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClickLabel = "Change how long to rest") { choosing = true }.heightIn(min = 52.dp), Arrangement.Center) {
                val ends = rest.endsAt
                if (ends == null || rest.isOver(now)) {
                    Text(if (ends == null) "No rest" else "Rest over", style = MaterialTheme.typography.titleLarge)
                    LabHint("Last set ${clock((now.epochSecond - rest.startedAt.epochSecond).coerceAtLeast(0))} ago")
                } else {
                    Text("Rest ${clock(secondsLeft(ends, now))}", style = MaterialTheme.typography.headlineMedium)
                    LabHint("Tap to change")
                }
            }
            FilledTonalButton({ scope.launch { timer.addTime(rest, clock()) } }, Modifier.heightIn(min = 52.dp)) { Text("+${RestTimer.MORE_S} s") }
            if (!rest.isOver(now)) {
                FilledTonalButton({ scope.launch { timer.skip(rest, clock()) } }, Modifier.heightIn(min = 52.dp)) { Text("Skip") }
            }
        }
        val ends = rest.endsAt
        if (ends != null && !rest.isOver(now)) {
            val whole = (ends.toEpochMilli() - rest.startedAt.toEpochMilli()).toFloat()
            LabBar((ends.toEpochMilli() - now.toEpochMilli()) / whole)
        }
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
                            LabStore.of(context).edit {
                                // Read again: the notification may have changed the workout since this was drawn.
                                val now = get(WORKOUT, workout.id)?.data ?: return@edit
                                if (now.exercises.any { it.id == rest.exercise.id && it.restS != null }) {
                                    change(WORKOUT, workout.id, now.copy(exercises = now.exercises.map { if (it.id == rest.exercise.id) it.copy(restS = seconds) else it }))
                                } else {
                                    changeSettings(rest.exercise.exerciseId) { copy(restS = seconds) }
                                }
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

/** On an exercise's own page. [saved] is `null` while the app decides. */
@Composable
internal fun RestCard(saved: Long?, onChange: (Long) -> Unit) {
    if (!isShown(REST_TIMER_PART)) return
    LabCard(title = "Rest after a set") {
        LengthChips(saved ?: USUAL_REST_S, onChange)
        LabHint("A program that sets its own rest goes first.")
    }
}

@Composable
private fun LengthChips(selected: Long, onPick: (Long) -> Unit) {
    // One that isn't in the list, such as from a program, still shows as chosen.
    val lengths = (LENGTHS + selected).distinct().sorted()
    LabChips(lengths, listOf(selected), { if (it == 0L) "No timer" else clock(it) }, onPick)
}

/** Android shows notifications only after the owner says yes. After two times no, it stops asking, and only its settings help. */
@Composable
private fun AskForLockScreen() {
    val context = LocalContext.current
    val notifications = context.getSystemService(NotificationManager::class.java)
    var allowed by remember { mutableStateOf(notifications.areNotificationsEnabled()) }
    LifecycleResumeEffect(Unit) {
        allowed = notifications.areNotificationsEnabled()
        onPauseOrDispose {}
    }
    val scope = rememberCoroutineScope()
    var askedAt by remember { mutableLongStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        allowed = yes
        if (yes) {
            scope.launch { RestTimer.of(context).update() }
        } else if (SystemClock.elapsedRealtime() - askedAt < 500) { // Too quick for a person: Android didn't ask.
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
    }
    if (!allowed) {
        TextButton({
            askedAt = SystemClock.elapsedRealtime()
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        }, Modifier.fillMaxWidth()) { Text("Show the timer on the lock screen") }
    }
}
