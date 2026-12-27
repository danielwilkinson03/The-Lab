package com.thelab.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.thelab.core.LabFeature
import com.thelab.core.data.AutoMode
import com.thelab.core.data.Automation
import com.thelab.core.data.LabStore
import com.thelab.core.data.PastChange
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.modeOf
import com.thelab.core.data.setMode
import com.thelab.core.data.undoAutomatic
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One page for everything the app does by itself: a choice for each, and what they changed. */
@Serializable
data object Automatic : NavKey

private const val CHANGES_AT_FIRST = 10

private const val NOT_SAVED = "That didn't save. Nothing was changed. Try again."

@Composable
internal fun AutomaticScreen(features: List<LabFeature>, onBack: () -> Unit) {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    val today = rememberToday()
    var limit by rememberSaveable { mutableIntStateOf(CHANGES_AT_FIRST) }
    var message by remember { mutableStateOf<String?>(null) }
    // One more than is shown, to know whether there are any more.
    val changes = rememberSaved(today, limit) { automaticChanges(today, limit + 1) }
    val modes = rememberSaved { features.flatMap { it.automations }.associate { it.id to modeOf(it) } }

    fun save(block: suspend () -> String?) {
        scope.launch {
            message = try {
                block()
            } catch (_: Exception) {
                NOT_SAVED
            }
        }
    }

    LabScreen(
        title = "Automatic changes",
        onBack = onBack,
        bottom = message?.let { { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
    ) {
        if (modes.unreadable) LabUnreadable()
        modes.value?.let { chosen ->
            for (feature in features.filter { it.automations.isNotEmpty() }) {
                LabHued(feature.hue) {
                    LabCard(title = feature.label, icon = feature.icon) {
                        for (automation in feature.automations) {
                            ModeChoice(automation, chosen.getValue(automation.id)) { mode ->
                                save {
                                    store.edit { setMode(automation, mode) }
                                    null
                                }
                            }
                        }
                    }
                }
            }
        }
        changes.value?.let { list ->
            LabCard(title = "What changed", icon = LabIcons.history) {
                if (list.isEmpty()) LabHint("Nothing yet. Every change the app makes for you is listed here, with the reason.")
                for (change in list.take(limit)) {
                    ChangeRow(change, today) {
                        save { if (store.edit { undoAutomatic(change.id, OffsetDateTime.now()) }) "Undone." else "That can't be undone anymore. Nothing was changed." }
                    }
                }
                if (list.size > limit) LabSecondaryButton("Show more", onClick = { limit += 50 }, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun ModeChoice(automation: Automation, mode: AutoMode, onChange: (AutoMode) -> Unit) {
    Column(modifier = Modifier.padding(vertical = 8.dp)) {
        Text(automation.label, style = MaterialTheme.typography.bodyLarge)
        LabHint(automation.description, modifier = Modifier.padding(bottom = 8.dp))
        LabChoice(automation.modes, mode, { it.label }, onChange)
    }
}

@Composable
private fun ChangeRow(change: PastChange, today: LocalDate, onUndo: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
            Text(change.data.title, style = MaterialTheme.typography.bodyLarge)
            LabHint(change.data.why)
            LabHint(change.about(today))
        }
        if (change.canUndo) {
            LabSecondaryButton(
                "Undo",
                onClick = onUndo,
                modifier = Modifier.padding(top = 8.dp).semantics { contentDescription = "Undo: ${change.data.title}" },
            )
        }
    }
}

/** Such as "Today, 7:05 AM. You said yes." */
private fun PastChange.about(today: LocalDate): String {
    val state = when {
        data.undoneAt != null -> " Undone."
        !canUndo -> " It can't be undone now."
        else -> ""
    }
    return "${data.day.text(today)}, ${data.at.format(TIME)}. ${if (data.byItself) "Done by itself." else "You said yes."}$state"
}

private val TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
