package com.thelab.app

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.FeaturePart
import com.thelab.core.FeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.Voice
import com.thelab.core.WeekTip
import com.thelab.core.data.Editor
import com.thelab.core.data.LabStore
import com.thelab.core.data.LowDay
import com.thelab.core.data.Reader
import com.thelab.core.data.WeekReview
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.lifePause
import com.thelab.core.data.lowDays
import com.thelab.core.data.undoAutomatic
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.food.FoodFeature
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.OffsetDateTime

/* What the weekly review asks and suggests, collected from every tab. Each tab works out its own in `weekTips`. */

/** Belongs to [WEEKLY_REVIEW_PART]. The question about low days has its choice on the page for automatic changes. */
val WEEK_TIPS_PART = FeaturePart("review.tips", "Suggestions for the week ahead", "What to change next week, from your own numbers. An ordinary week has none")

/** A longer list is a chore. The rest is one tap away. */
private const val FIRST_SHOWN = 4

/**
 * What waits for the owner in the review of one week.
 *
 * @property isAsked whether there was a full look for suggestions, so that none means that there is nothing to change.
 */
internal class CheckIn(val lowDays: List<LowDay>, val tips: List<WeekTip>, val isAsked: Boolean) {
    companion object {
        val NOTHING = CheckIn(emptyList(), emptyList(), isAsked = false)
    }
}

internal fun Reader.checkIn(review: WeekReview, now: OffsetDateTime, app: Context, visibility: FeatureVisibility): CheckIn {
    val today = now.toLocalDate()
    val low = lowDays(review, today, visibility)
    // While everything is on hold, nothing is asked of the owner.
    if (!visibility.isShown(WEEK_TIPS_PART.id) || review.isEmpty || lifePause() != null) return CheckIn(low, emptyList(), isAsked = false)
    // Trouble with one suggestion must not hide the week itself.
    val tips = FEATURES.filter { visibility.isShown(it.id) }.map { feature -> runCatching { with(feature) { weekTips(review, now, app, visibility) } } }
    // What one tap settles comes first.
    return CheckIn(low, tips.flatMap { it.getOrDefault(emptyList()) }.sortedBy { it.take == null }, isAsked = review.isOver(today) && tips.all { it.isSuccess })
}

internal fun Reader.lowDays(review: WeekReview, today: LocalDate, visibility: FeatureVisibility): List<LowDay> =
    if (visibility.isShown(FoodFeature.id)) lowDays(review.from, review.through, today) else emptyList()

@Composable
internal fun WeekAheadCard(checkIn: CheckIn, review: WeekReview, navigator: Navigator) {
    val today = rememberToday()
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    // The changes said yes to here, by their id in the list of automatic changes.
    var taken by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val done = rememberSaved(today, taken) { if (taken.isEmpty()) emptyList() else automaticChanges(today, 50).filter { it.id in taken && it.canUndo }.reversed() }.value.orEmpty()

    fun save(change: Editor.() -> String?) {
        if (busy) return
        busy = true
        scope.launch {
            problem = try {
                store.edit(change)?.let { taken += it }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "That didn't save. Nothing was changed. Try again."
            }
            // The next suggestion moves up. The second tap of a double tap must not take that one as well.
            delay(DOUBLE_TAP)
            busy = false
        }
    }
    if (checkIn.tips.isEmpty() && done.isEmpty() && !checkIn.isAsked) return
    LabCard(title = "For the week ahead", icon = LabIcons.plan) {
        problem?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        for (change in done) {
            Text("Done: ${change.data.title}", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { save { undoAutomatic(change.id, OffsetDateTime.now()); null } }, enabled = !busy) { Text("Undo") }
        }
        val shown = if (showAll) checkIn.tips else checkIn.tips.take(FIRST_SHOWN)
        for ((n, tip) in shown.withIndex()) key(tip.id) {
            Text(tip.title, Modifier.padding(top = if (n == 0 && done.isEmpty()) 0.dp else 16.dp), style = MaterialTheme.typography.titleMedium)
            LabHint(tip.why)
            val take = tip.take
            if (take != null) {
                LabSecondaryButton(
                    tip.button!!,
                    {
                        save {
                            fun newest() = automaticChanges(today, 1).firstOrNull()?.id
                            val before = newest()
                            take(OffsetDateTime.now())
                            newest().takeIf { it != before }
                        }
                    },
                    Modifier.padding(top = 8.dp), enabled = !busy,
                )
            }
            TextButton(onClick = { navigator.open(tip.open) }) { Text("See more") }
        }
        val more = checkIn.tips.size - shown.size
        if (more > 0) TextButton(onClick = { showAll = true }) { Text("Show $more more") }
        if (checkIn.tips.isEmpty() && done.isEmpty()) {
            LabHint(if (checkIn.lowDays.isEmpty()) Voice.of(LocalContext.current).nothingToChange() else "Nothing else needs to change.")
        }
    }
}
