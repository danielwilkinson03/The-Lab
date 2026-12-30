package com.thelab.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.Outcome
import com.thelab.core.data.Pattern
import com.thelab.core.data.PatternParts
import com.thelab.core.data.Times
import com.thelab.core.data.patterns
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import kotlinx.serialization.Serializable

/** What the better workouts and days have in common. */
@Serializable
data object Patterns : NavKey

/** It covers every tab and belongs to none, so Settings lists it by itself. */
val PATTERNS_PART = FeaturePart("review.patterns", "What works for me", "What came before your better workouts, and when you hit your calories")

/** What the owner shows. Without lifting and calorie targets there is nothing to compare. */
@Composable
private fun shownParts(): PatternParts? = Shown(LocalFeatureVisibility.current).run {
    PatternParts(food = food, targets = targets, weight = weight, workouts = workouts, habits = habits, feeling = feeling)
}.takeIf { it.workouts || it.targets }

/** On Today, below the weekly review. */
@Composable
fun PatternsCard(navigator: Navigator) {
    if (!isShown(PATTERNS_PART)) return
    val parts = shownParts() ?: return
    val today = rememberToday()
    val saved = rememberSaved(today, parts) { patterns(today, parts) }
    LabCard(title = "What works for me", icon = R.drawable.ic_patterns, onClick = { navigator.open(Patterns) }) {
        if (saved.unreadable) LabUnreadable()
        saved.value?.let { LabHint(it.highlight()) }
    }
}

@Composable
internal fun PatternsScreen(navigator: Navigator) {
    val today = rememberToday()
    val parts = shownParts()
    val saved = rememberSaved(today, parts) { parts?.let { patterns(today, it) }.orEmpty() }
    LabScreen(
        title = "What works for me",
        onBack = navigator::back,
        actions = { AskClaudeButton(saved.value?.let { askAbout(it, today) }) },
    ) {
        if (saved.unreadable) LabUnreadable()
        val patterns = saved.value ?: return@LabScreen
        for ((outcome, found) in patterns) {
            Text(outcome.title, Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            found.found.forEach { PatternCard(outcome, it) }
            val rest = listOfNotNull(found.nothing(outcome), found.unclearText, found.waitingText)
            if (rest.isNotEmpty()) LabCard(title = if (found.found.isEmpty()) "No pattern yet" else "Also looked at") { rest.forEach { LabHint(it) } }
        }
        if (experimentsShown()) {
            LabCard(title = "Be more sure", icon = LabIcons.test, onClick = { navigator.open(Experiments) }) { LabHint("A pattern can't tell cause from chance. Run an experiment to find out.") }
        }
        LabCard(title = "How this works") { HOW_IT_WORKS.forEach { LabHint(it) } }
    }
}

@Composable
private fun PatternCard(outcome: Outcome, pattern: Pattern) = LabCard(title = pattern.title) {
    Side(outcome.good.replaceFirstChar(Char::uppercase), outcome, pattern.better)
    Side("Otherwise", outcome, pattern.other)
    LabHint(pattern.size(outcome))
    Line("How sure", pattern.sureness)
    LabHint(pattern.doubt)
    pattern.overlap?.let { LabHint(it) }
}

@Composable
private fun Side(label: String, outcome: Outcome, times: Times) = Column(
    Modifier.padding(vertical = 4.dp).semantics(mergeDescendants = true) {},
    verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    Line(label, outcome.text(times))
    LabBar(times.good.toFloat() / times.of)
}

@Composable
private fun Line(label: String, value: String) = Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(16.dp)) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    Text(value, style = MaterialTheme.typography.titleMedium)
}
