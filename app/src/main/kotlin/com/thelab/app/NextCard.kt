package com.thelab.app

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.thelab.core.FeaturePart
import com.thelab.core.LabFeature
import com.thelab.core.Navigator
import com.thelab.core.NextStep
import com.thelab.core.isShown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.comesIn
import com.thelab.food.log.rememberNow
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime

/** It covers every tab and belongs to none, so Settings lists it by itself. */
val NEXT_PART = FeaturePart("today.next", "What's next", "Today starts with your most likely next step, from the times you usually do things")

/** Anything less likely than this isn't worth the space. */
private const val LIKELY_ENOUGH = 0.2

/**
 * The one step to suggest, or `null` when nothing fits. Of those that are about as likely as the best one, the earliest
 * comes first: weighing in goes before breakfast, even if breakfast is never skipped.
 */
internal fun List<NextStep>.next(): NextStep? {
    val best = maxOfOrNull { it.fit } ?: return null
    return filter { it.fit >= LIKELY_ENOUGH && it.fit >= best / 2 }.minByOrNull { it.at }
}

/** At the top of Today: what the owner most likely does next, one tap away. [features] are the ones that aren't hidden. */
@Composable
fun NextCard(features: List<LabFeature>, navigator: Navigator) {
    if (!isShown(NEXT_PART) || features.isEmpty()) return
    val now = rememberNow()
    val today = now.toLocalDate()
    val offered = features.map { key(it.id) { it.nextSteps(navigator, now) } }
    val notNow = rememberNotNow()
    // While something is read again, the last suggestion stays instead of flashing away.
    val last = remember { arrayOfNulls<NextStep>(1) }
    val loading = offered.any { it.steps == null }
    if (!loading) last[0] = offered.flatMap { it.steps.orEmpty() }.filter { it.id !in notNow.on(today) }.next()
    val step = last[0]
    val justDone = offered.mapNotNull { it.justDone }

    // The next suggestion takes the place of the one that was just tapped. A double tap must not do that one as well.
    var ready by remember(step?.id) { mutableStateOf(false) }
    LaunchedEffect(step?.id) {
        delay(DOUBLE_TAP)
        ready = true
    }
    when {
        step != null -> LabCard(title = "Next", icon = LabIcons.next, actions = { TextButton(onClick = { if (ready) notNow.add(today, step.id) }) { Text("Not now") } }) {
            StepContent(step, Modifier.comesIn(step.id)) { if (ready && !loading) step.act() }
            justDone.forEach { it() }
        }
        justDone.isNotEmpty() -> LabCard(title = "Done", icon = LabIcons.check) { justDone.forEach { it() } }
        // Keeps the space while loading, so that the cards below don't move away from under a tap.
        loading -> LabCard(title = "Next", icon = LabIcons.next, actions = { TextButton(onClick = {}, Modifier.alpha(0f).clearAndSetSemantics {}, enabled = false) { Text("Not now") } }) {
            StepContent(NextStep("", "", listOf("", ""), "", 0.0, LocalTime.MIDNIGHT) {}, Modifier.alpha(0f).clearAndSetSemantics {}) {}
        }
    }
}

@Composable
private fun StepContent(step: NextStep, modifier: Modifier = Modifier, onTap: () -> Unit) {
    Text(step.title, modifier, style = MaterialTheme.typography.titleLarge)
    step.details.forEach { LabHint(it, modifier) }
    LabButton(step.action, onTap, modifier.padding(top = 8.dp))
}

internal const val DOUBLE_TAP = 500L

/** What the owner said "Not now" to, until the day is over. Kept in the app's settings, and no part of the history. */
private class NotNow(app: Context) {
    private val saved = app.getSharedPreferences("not_now", Context.MODE_PRIVATE)
    private var all by mutableStateOf(saved.getString("day", null) to saved.getStringSet("steps", null).orEmpty().toSet())

    fun on(day: LocalDate): Set<String> = if (all.first == day.toString()) all.second else emptySet()

    fun add(day: LocalDate, step: String) {
        all = day.toString() to on(day) + step
        saved.edit().putString("day", all.first).putStringSet("steps", all.second).apply()
    }
}

@Composable
private fun rememberNotNow(): NotNow {
    val app = LocalContext.current.applicationContext
    return remember(app) { NotNow(app) }
}
