package com.thelab.app

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.Editor
import com.thelab.core.data.LabStore
import com.thelab.core.data.LifePause
import com.thelab.core.data.Nutrient
import com.thelab.core.data.endLifePause
import com.thelab.core.data.lifePause
import com.thelab.core.data.maintenance
import com.thelab.core.data.startLifePause
import com.thelab.core.data.whileText
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.core.ui.progressText
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.textWithin
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Puts habits, targets and the program on hold, or brings them back. */
@Serializable
data object LifePausePage : NavKey

/** It covers every tab and belongs to none, so Settings lists it by itself. */
val LIFE_PAUSE_PART = FeaturePart("life.pause", "Sick, traveling or swamped", "A switch on Today that puts habits, targets and your program on hold")

private class HoldNow(val pause: LifePause?, val maintenanceCal: Long?)

private class Switch(val message: String?, val save: (Editor.() -> Unit) -> Unit)

@Composable
private fun rememberSwitch(): Switch {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    return Switch(message) { change ->
        scope.launch { message = if (runCatching { store.edit(change) }.isSuccess) null else "That didn't save. Nothing was changed. Try again." }
    }
}

@Composable
private fun Message(text: String?) {
    if (text != null) Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

/** At the top of Today while things are on hold, also when the owner hid the switch: it explains the rest of the page. */
@Composable
internal fun OnHoldCard(navigator: Navigator) {
    val today = rememberToday()
    val pause = rememberSaved { HoldNow(lifePause(), null) }.value?.pause ?: return
    val shown = Shown(LocalFeatureVisibility.current)
    val switch = rememberSwitch()
    LabCard(title = pause.title(), icon = LabIcons.hold, wide = true, onClick = { navigator.open(LifePausePage) }) {
        LabHint(pause.sinceText(today) + shown.onHold()?.let { " $it" }.orEmpty())
        Message(switch.message)
        LabSecondaryButton("I'm back", onClick = { switch.save { endLifePause(LocalDate.now()) } }, icon = LabIcons.start)
    }
}

/** The way in, at the end of Today, while nothing is on hold. */
@Composable
internal fun PutOnHoldCard(navigator: Navigator) {
    if (!isShown(LIFE_PAUSE_PART)) return
    val saved = rememberSaved { HoldNow(lifePause(), null) }
    if (saved.value?.pause != null) return
    LabCard(title = "Sick, traveling or swamped?", icon = LabIcons.hold, onClick = { navigator.open(LifePausePage) }) {
        LabHint("Put everything on hold until you're back.")
    }
}

@Composable
internal fun LifePauseScreen(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { HoldNow(lifePause(), maintenance(today)) }
    val shown = Shown(LocalFeatureVisibility.current)
    val switch = rememberSwitch()
    val loaded = saved.value
    val pause = loaded?.pause
    val changes = loaded?.let { shown.changes(if (pause == null) it.maintenanceCal else pause.energyCal) }.orEmpty()
    LabScreen(
        title = "On hold",
        onBack = navigator::back,
        actions = { AskClaudeButton(pause?.forClaude(changes)) },
        bottom = {
            Message(switch.message)
            when {
                loaded == null -> {}
                // The day is asked again on a tap, in case midnight has passed since the screen opened.
                pause != null -> LabButton("I'm back", onClick = { switch.save { endLifePause(LocalDate.now()) } }, icon = LabIcons.start)
                else -> for (reason in LifePause.Reason.entries) {
                    LabSecondaryButton(reason.startText, onClick = { switch.save { startLifePause(reason, LocalDate.now()) } })
                }
            }
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (loaded == null) return@LabScreen
        if (pause == null) {
            LabCard(title = "Is life in the way?") { LabHint("Tap what fits below. It starts today, and lasts until you say you're back.") }
        } else {
            LabCard(title = pause.title()) { Text(pause.sinceText(today)) }
        }
        LabCard(title = if (pause == null) "What goes on hold" else "What's on hold", icon = LabIcons.hold) { changes.forEach { LabHint(it) } }
        LabCard(title = "What stays", icon = LabIcons.check) {
            LabHint("Everything you logged, and your own targets, habits and program. You can still log food, tick habits and train.")
        }
        if (pause != null) LabCard(title = "When you're back", icon = LabIcons.start) { LabHint("It all goes on where it was, from that day.") }
    }
}

private val LifePause.Reason.startText: String
    get() = when (this) {
        LifePause.Reason.SICK -> "I'm sick"
        LifePause.Reason.TRAVELING -> "I'm traveling"
        LifePause.Reason.SWAMPED -> "I'm swamped"
    }

private fun LifePause.title() = "On hold ${reason.whileText}"

/** Such as "Since yesterday, day 2." */
private fun LifePause.sinceText(today: LocalDate): String {
    val number = maxOf(0, ChronoUnit.DAYS.between(day, today)) + 1
    return if (number == 1L) "Since today." else "Since ${day.textWithin(today)}, day $number."
}

/** Such as "Habits, calories and your program wait." `null` when everything it touches is hidden. */
private fun Shown.onHold(): String? {
    val names = listOfNotNull("habits".takeIf { habits }, "your phase".takeIf { targets }, "your program".takeIf { workouts })
    val text = if (names.size < 2) names.firstOrNull() ?: return null else names.dropLast(1).joinToString() + " and " + names.last()
    return "${text.replaceFirstChar(Char::uppercase)} ${if (names == listOf("habits") || names.size > 1) "wait" else "waits"} for you."
}

private fun Shown.changes(maintenanceCal: Long?): List<String> = listOfNotNull(
    "Habits: none are planned or missed, and reminders stay quiet. One you do anyway still counts.".takeIf { habits },
    if (!targets || maintenanceCal == null) null
    else "Calories: ${progressText(Nutrient.ENERGY.shown(maintenanceCal), null, "kcal", 0)} a day, about what holds your weight. The weekly update waits too.",
    "Program: it holds its place. In a program with week A and week B, a week mostly on hold is taken again.".takeIf { workouts },
)

/** The page for Claude. */
private fun LifePause.forClaude(changes: List<String>): String =
    askClaudeText("The Lab has things on hold ${reason.whileText.replace("you're", "I'm")}, since ${day.inFull()}. The app wrote this, so \"you\" is me.", *changes.map { "- $it" }.toTypedArray())
