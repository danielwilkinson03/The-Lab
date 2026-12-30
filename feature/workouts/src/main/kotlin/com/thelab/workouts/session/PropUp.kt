package com.thelab.workouts.session

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.R as CoreR
import com.thelab.core.WholeScreen
import com.thelab.core.data.Record
import com.thelab.core.data.SetType
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.isReady
import com.thelab.core.data.nextSet
import com.thelab.core.data.preferences
import com.thelab.core.isShown
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabGiant
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabPaper
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.workouts.adjust.AdjustLine
import com.thelab.workouts.gym.PLATES_PART
import com.thelab.workouts.gym.PlatePicture
import com.thelab.workouts.gym.PlateSetup
import com.thelab.workouts.gym.loadsIn
import com.thelab.workouts.gym.textOf
import com.thelab.workouts.timer.LocalRestClock
import com.thelab.workouts.timer.REST_TIMER_PART
import com.thelab.workouts.timer.Rest
import com.thelab.workouts.timer.RestChange
import com.thelab.workouts.timer.RestTimer
import com.thelab.workouts.timer.rememberSecondsLeft
import com.thelab.workouts.timer.rest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

val PROP_UP_PART = FeaturePart("workouts.prop_up", "Prop-up mode", "The next set in huge type for a phone that stands by the rack. A tap anywhere logs it.")

/** The workout that is going on, to be read from the rack. */
@Serializable
internal data class PropUp(val workoutId: String) : WholeScreen

/** After this long without a set, the workout was forgotten, and the screen may go off to save the battery. A long run still fits. */
private const val FORGOTTEN_MS = 60 * 60_000L

/** Everything is read at once, so that the next set never shows for a moment before the rest that comes first. */
private class PropUpShown(val workout: Record<Workout>?, val rest: Rest?, val plates: PlateSetup?, val platesText: String?, val unit: WeightUnit, val records: RecordNews)

/**
 * The next set in huge type, and the countdown before it. The large part of the screen is one button. The strips above
 * and below it do nothing by themselves, so that missing "Undo" can't log another set.
 */
@Composable
internal fun PropUpScreen(key: PropUp, navigator: Navigator) {
    val log = rememberWorkoutLog()
    val timer = RestTimer.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    val clock = LocalRestClock.current
    val id = key.workoutId
    val change by timer.change.collectAsStateWithLifecycle()
    val showsRest = isShown(REST_TIMER_PART)
    val showsPlates = isShown(PLATES_PART)
    val bests = rememberPastBests(id)
    val saved = rememberSaved(id, change, showsRest, showsPlates, bests) {
        val workout = get(WORKOUT, id)?.takeIf { it.data.endedAt == null }
        val next = workout?.data?.nextSet
        val weight = next?.second?.weightG?.takeIf { showsPlates }
        val loads = if (weight == null) null else loadsIn(next.first, workout.data.gymId)
        val plates = weight?.let { loads?.plates(it) }
        PropUpShown(workout, if (showsRest && workout != null) rest(id, workout.data, change) else null, plates, plates?.let { loads?.textOf(it, weight) }, preferences().weightUnit, with(bests) { news(workout?.data) })
    }
    val shown = saved.value
    val workout = shown?.workout
    val next = workout?.data?.nextSet
    val left = rememberSecondsLeft(shown?.rest)
    val resting = next != null && left > 0

    // It was finished or deleted, such as on another page that is still open below this one.
    if (shown != null && workout == null) LaunchedEffect(Unit) { navigator.close(key) }

    var awake by remember { mutableStateOf(true) }
    LaunchedEffect(next?.second?.id) {
        awake = true
        delay(FORGOTTEN_MS)
        awake = false
    }

    // A tap is only for what the owner saw. Right after that changed, it was meant for what was there before.
    var ready by remember { mutableStateOf(false) }
    var taps by remember { mutableIntStateOf(0) }
    LaunchedEffect(next?.second?.id, next?.second?.numbers, resting, taps) {
        ready = false
        delay(DOUBLE_TAP)
        ready = true
    }
    var skipped by remember { mutableStateOf<Rest?>(null) }

    fun tap() {
        if (!ready || shown == null || workout == null) return
        ready = false
        taps++
        val rest = shown.rest
        when {
            next == null -> {
                navigator.close(key)
                navigator.open(FinishWorkout(id))
            }
            resting && rest != null -> {
                skipped = rest
                scope.launch { timer.skip(rest, clock()) }
            }
            next.first.isReady(next.second) -> log.change(id, "Logged ${next.second.text(next.first.exercise.tracking, shown.unit)}") { it.tick(next.second.id, now()) }
            // The number pad is on the page below this one.
            else -> navigator.close(key)
        }
    }

    LabPaper {
        Column(Modifier.fillMaxSize().then(if (awake) Modifier.keepScreenOn() else Modifier).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                LabIconButton(CoreR.drawable.ic_back, "Back", navigator::back)
                workout?.let { LabHint(it.data.progressText()) }
            }
            val action = when {
                next == null -> "Finish workout"
                resting -> "End the rest"
                next.first.isReady(next.second) -> "Log this set"
                else -> "Type the numbers"
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clickable(enabled = workout != null, onClickLabel = action, role = Role.Button) { tap() }) {
                val wide = maxWidth > maxHeight
                // On its side there is only room for the last record or the next one. After the rest it's about the next.
                val stamp = shown?.records?.set?.takeUnless { wide && !resting && next != null && shown.rest?.endsAt != null }
                when {
                    saved.unreadable -> LabUnreadable()
                    shown == null || workout == null -> Unit
                    next == null -> Sides(wide, "Done".asGiant(wide)) {
                        RecordStamp(stamp, shown.unit)
                        Line("All sets are done", "Tap anywhere to finish the workout.", large = !wide)
                    }
                    resting -> Sides(wide, timeText(left)) {
                        RecordStamp(stamp, shown.unit)
                        LabBar(left.toFloat() / shown.rest!!.run { secondsLeft(startedAt) }, LabTheme.hue)
                        Text("Next: ${next.numbersText(shown.unit)}", style = MaterialTheme.typography.headlineLarge)
                        NextSet(next, shown, wide, brief = wide && stamp != null)
                        if (!wide) LabHint("Resting. Tap anywhere to go on now.")
                    }
                    else -> Sides(wide, next.numbersText(shown.unit).asGiant(wide)) {
                        RecordStamp(stamp, shown.unit)
                        NextSet(next, shown, wide, brief = wide && stamp != null)
                        LabHint(if (next.first.isReady(next.second)) "Tap anywhere when it's done." else "Tap anywhere to type the numbers.")
                    }
                }
            }
            Column(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.spacedBy(4.dp)) {
                if (workout == null) return@Column
                if (resting || !showsRest) LastSetRir(workout)
                if (next != null) AdjustLine(workout, next.first)
                val gone = skipped?.takeIf { it.id == shown.rest?.id && shown.rest.endsAt == null }
                if (gone != null && rememberSecondsLeft(gone) > 0) {
                    UndoRow("Rest ended early", gone) { scope.launch { timer.change(RestChange(gone.id, gone.endsAt), clock()) } }
                } else {
                    UndoLine(id, stays = true)
                }
            }
        }
    }
}

/** The giant [text] with the rest below it, or beside it when the phone lies on its side. */
@Composable
private fun Sides(wide: Boolean, text: String, about: @Composable ColumnScope.() -> Unit) {
    if (wide) {
        Row(Modifier.fillMaxSize(), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) {
            LabGiant(text, Modifier.weight(1.3f).fillMaxHeight())
            Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp), content = about)
        }
    } else {
        Column(Modifier.fillMaxSize(), Arrangement.spacedBy(8.dp)) {
            LabGiant(text, Modifier.weight(1f).fillMaxWidth())
            about()
        }
    }
}

@Composable
private fun NextSet(next: Pair<WorkoutExercise, WorkoutSet>, shown: PropUpShown, wide: Boolean, brief: Boolean) {
    val (exercise, set) = next
    val of = if (set.type == SetType.WORKING) " of ${exercise.sets.count { it.type == SetType.WORKING }}" else ""
    Line(exercise.exercise.name, exercise.nameOf(set).replaceFirstChar(Char::uppercase) + of, large = !wide)
    if (shown.plates != null && shown.platesText != null) {
        Text(shown.platesText, style = MaterialTheme.typography.run { if (wide) headlineSmall else headlineLarge })
        if (shown.plates.plates.isNotEmpty() && !brief) PlatePicture(shown.plates, large = !wide)
    }
    if (!brief) WouldBeRecord(shown.records.ahead, shown.unit, large = true)
}

@Composable
private fun Line(title: String, below: String, large: Boolean) {
    Text(title, style = MaterialTheme.typography.run { if (large) headlineLarge else headlineMedium }, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(below, style = MaterialTheme.typography.run { if (large) headlineMedium else headlineSmall }, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun Pair<WorkoutExercise, WorkoutSet>.numbersText(unit: WeightUnit) = second.text(first.exercise.tracking, unit)

/** Upright there is more room below than beside a number, so "80 kg × 8" takes two lines. */
private fun String.asGiant(wide: Boolean) = if (wide) this else replace(" × ", "\n× ").replace(" in ", "\nin ").replace(" · ", "\n")
