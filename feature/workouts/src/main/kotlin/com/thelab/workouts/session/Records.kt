package com.thelab.workouts.session

import android.content.Context
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thelab.core.FeaturePart
import com.thelab.core.OnePerApp
import com.thelab.core.data.Best
import com.thelab.core.data.BestSet
import com.thelab.core.data.NewRecord
import com.thelab.core.data.Reader
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.bestsIn
import com.thelab.core.data.doneSets
import com.thelab.core.data.isReady
import com.thelab.core.data.nextSet
import com.thelab.core.data.recordsIn
import com.thelab.core.data.shown
import com.thelab.core.data.shownLoad
import com.thelab.core.data.toBeat
import com.thelab.core.isShown
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.SEND_TO_FRIENDS
import com.thelab.core.ui.SHARE_CARDS_PART
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.stampsOn
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import com.thelab.workouts.history.label
import com.thelab.workouts.history.valueText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap

val RECORDS_LIVE_PART = FeaturePart("workouts.records_live", "Records as they happen", "Says before a set that it would be a record. Then a stamp and a buzz when you log it.")
val RECORD_SOUND_PART = FeaturePart(
    "workouts.record_sound", "Sound for a record", "The clunk of a plate, as loud as your music. Needs records as they happen.", startsOn = false, sample = { playClunk() },
)

/** How soon after a set the phone still celebrates it, such as when it was logged on the lock screen. */
private const val JUST_NOW_S = 60L

/**
 * @property ahead the next set would be a record with the numbers it has now.
 * @property set the last set was one.
 */
internal class RecordNews(val ahead: NewRecord? = null, val set: RecordSet? = null)

internal class RecordSet(val exercise: String, val record: NewRecord)

/** What there is to beat in each exercise of one workout. Read once, because the past doesn't change while the owner trains. */
internal class PastBests(private val workoutId: String, private val on: Boolean, private val estimates: Boolean) {
    private val read = ConcurrentHashMap<String, List<BestSet>>()

    /** Without the past the workout still works, so damaged history only leaves records out. */
    fun Reader.news(workout: Workout?): RecordNews {
        if (!on || workout == null || workout.endedAt != null) return RecordNews()
        return runCatching {
            RecordNews(
                workout.nextSet?.let { (exercise, set) -> if (exercise.isReady(set)) ahead(workout, exercise.exerciseId, set.id) else null },
                // The later one of two in the same second, like nextSet does.
                workout.doneSets.asReversed().maxByOrNull { (_, set) -> set.doneAt!!.toInstant() }?.let { (exercise, set) ->
                    records(workout, exercise.exerciseId, set.id)?.let { RecordSet(exercise.exercise.name, it) }
                },
            )
        }.getOrDefault(RecordNews())
    }

    /** Compares with today's earlier sets too, which may have been records themselves. */
    private fun Reader.ahead(workout: Workout, exerciseId: String, setId: String): NewRecord? {
        val record = records(workout.tick(setId, now()), exerciseId, setId) ?: return null
        val today = workout.bestsIn(exerciseId).firstOrNull { it.best == record.now.best } ?: return record
        return if (today.value > record.before.value) record.copy(before = today) else record
    }

    /** The first kind of record this set is, in the order of [Best]: an estimated max says more than a heavy single. */
    private fun Reader.records(workout: Workout, exerciseId: String, setId: String): NewRecord? =
        workout.recordsIn(exerciseId, read.getOrPut(exerciseId) { toBeat(workoutId, workout, exerciseId) })
            .firstOrNull { it.now.set.id == setId && (estimates || it.now.best != Best.ESTIMATED_MAX) }
}

@Composable
internal fun rememberPastBests(workoutId: String): PastBests {
    val on = isShown(RECORDS_LIVE_PART)
    val estimates = isShown(ESTIMATED_MAX_PART)
    return remember(workoutId, on, estimates) { PastBests(workoutId, on, estimates) }
}

/** Such as "Estimated max 236 lb, up 6 lb since Nov 12" or "Most reps 12, was 11 on Nov 12". */
internal fun NewRecord.text(unit: WeightUnit, today: LocalDate): String {
    val day = before.day.shortText(today)
    val up = when {
        now.best == Best.ESTIMATED_MAX -> unit.shown(now.value) - unit.shown(before.value)
        now.best == Best.WEIGHT && now.tracking != Tracking.BODYWEIGHT_REPS -> unit.shownLoad(now.value) - unit.shownLoad(before.value)
        else -> null
    }
    val than = when {
        up == null -> "was ${before.valueText(unit).replaceFirstChar(Char::lowercase)} ${if (before.day < today.minusDays(1)) "on $day" else day}"
        up.signum() > 0 -> "up ${up.stripTrailingZeros().toPlainString()} ${unit.label} since ${if (before.day == today) "earlier today" else day}"
        // It only shows in the digits that are left out.
        else -> "just above the one from $day"
    }
    return "${now.label()} ${now.valueText(unit)}, $than"
}

/** Says that the next set would be a record, and what it has to beat unless it is [brief], next to a stamp. */
@Composable
internal fun WouldBeRecord(ahead: NewRecord?, unit: WeightUnit, large: Boolean = false, brief: Boolean = false) {
    if (ahead == null) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(LabIcons.record), contentDescription = null, Modifier.size(if (large) 32.dp else 24.dp), tint = LabTheme.hue)
        Column {
            Text("This set would be a record", style = MaterialTheme.typography.run { if (large) headlineSmall else titleMedium })
            if (!brief) LabHint("Your best: ${ahead.before.set.text(ahead.before.tracking, unit)}")
        }
    }
}

/**
 * The stamp for the set that was just done, with a buzz at the moment it is logged. It stays until the next set.
 *
 * @param onShare makes a picture of it. Leave it out where a tap anywhere logs a set.
 */
@Composable
internal fun RecordStamp(set: RecordSet?, unit: WeightUnit, onShare: ((RecordSet) -> Unit)? = null) {
    if (set == null) return
    val now = set.record.now
    val moment = "${now.set.id} ${now.set.doneAt}"
    val moments = Moments.of(LocalContext.current)
    val haptics = LocalHapticFeedback.current
    val withSound = isShown(RECORD_SOUND_PART)
    LaunchedEffect(moment) {
        if (!moments.isNew(moment, now.set.doneAt!!, now())) return@LaunchedEffect
        if (withSound) launch { playClunk() }
        // Two beats, to tell it from the buzz of a key.
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        delay(150)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Column(
            Modifier.stampsOn(moment).border(3.dp, LabTheme.hue, MaterialTheme.shapes.small).padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("New record", style = MaterialTheme.typography.titleLarge)
            Text(now.set.text(now.tracking, unit), style = MaterialTheme.typography.titleMedium)
        }
        Column(Modifier.weight(1f)) {
            Text(set.exercise, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LabHint(set.record.text(unit, rememberToday()))
        }
        if (onShare != null && isShown(SHARE_CARDS_PART)) LabIconButton(LabIcons.share, SEND_TO_FRIENDS) { onShare(set) }
    }
}

/** Which record was celebrated last, so that going to prop-up mode or turning the phone doesn't do it again. */
internal class Moments {
    private var last: String? = null

    @Synchronized
    fun isNew(moment: String, doneAt: OffsetDateTime, now: OffsetDateTime): Boolean {
        val isNew = moment != last && Duration.between(doneAt, now).abs().seconds <= JUST_NOW_S
        if (isNew) last = moment
        return isNew
    }

    companion object {
        private val one = OnePerApp { Moments() }

        fun of(context: Context) = one.of(context)
    }
}
