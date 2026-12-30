package com.thelab.food.water

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thelab.core.Navigator
import com.thelab.core.data.VolumeUnit
import com.thelab.core.data.WaterCup
import com.thelab.core.data.WaterDay
import com.thelab.core.data.WaterSettings
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.LabTile
import com.thelab.core.ui.LabUnreadable
import com.thelab.food.log.LocalNow
import com.thelab.food.log.ProblemLine
import com.thelab.food.log.rememberFoodLog
import com.thelab.food.log.rememberNow
import com.thelab.food.log.watch
import kotlinx.coroutines.delay
import java.time.LocalDate

/** How many cups fit next to each other. The first ones are on Today. */
internal const val CUPS_IN_A_ROW = 3

/** What was drunk today, and the owner's first cups to log with one tap. */
@Composable
internal fun WaterTodayCard(navigator: Navigator) {
    val today = rememberNow().toLocalDate()
    val (read, failed) = watch("water-$today", { waterLog(today) })
    val log = rememberFoodLog()
    val now = LocalNow.current
    LabCard(title = "Water", icon = LabIcons.water, onClick = { navigator.open(Water()) }, wide = true) {
        if (failed) return@LabCard LabUnreadable()
        val shown = read ?: loading(today)
        // Keeps the space while loading, so that the cards below don't move away from under a tap.
        val hidden = if (read == null) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier
        Row(hidden.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            val style = MaterialTheme.typography.headlineMedium
            Text(shown.today.amountText(shown.unit), Modifier.weight(1f), style = style, autoSize = TextAutoSize.StepBased(16.sp, style.fontSize), maxLines = 1)
            // One or the other, so that long amounts in large text still fit on one line.
            if (log.lastChange?.ofWater == true) UndoWater() else LabHint(shown.today.leftText(shown.unit) ?: "today")
        }
        // About as high as each other, for the same reason.
        if (shown.today.goalUl != null) LabBar(shown.today.share, LabTheme.hue) else LabHint("Tap to set a daily goal.", hidden)
        ProblemLine(null)
        val cups = shown.settings.cupsToShow.take(CUPS_IN_A_ROW)
        Row(hidden.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            for (cup in cups) CupTile(cup, shown.unit, Modifier.weight(1f)) { if (read != null) log.addCup(cup, null, now(), shown.unit) }
            if (cups.size < CUPS_IN_A_ROW) LabTile("Other amount", LabIcons.edit, { navigator.open(OtherWater()) }, Modifier.weight(1f))
        }
    }
}

private fun loading(day: LocalDate) = WaterLog(WaterDay(day, 0, 0, null), emptyList(), emptyList(), WaterSettings(VolumeUnit.FL_OZ))

/** Beside the amount, where it takes no room of its own: the cups below stay under the finger. */
@Composable
private fun UndoWater() {
    val log = rememberFoodLog()
    val change = log.lastChange?.takeIf { it.ofWater } ?: return
    LaunchedEffect(change) {
        delay(30_000)
        log.forget(change)
    }
    TextButton(onClick = log::undo, Modifier.semantics { contentDescription = "Undo: ${change.text}" }) { Text("Undo") }
}

@Composable
internal fun CupTile(cup: WaterCup, unit: VolumeUnit, modifier: Modifier = Modifier, onClick: () -> Unit) =
    LabTile("${cup.name}\n${unit.text(cup.volumeUl)}", LabIcons.cup, onClick, modifier.semantics { contentDescription = "Add ${cup.name}, ${unit.text(cup.volumeUl)}" })

/** In the food log: the day's water in one line. The cups are a tap away, on the page it opens. */
@Composable
internal fun WaterCard(day: LocalDate, navigator: Navigator) {
    val today = rememberNow().toLocalDate()
    val (shown, failed) = watch("water-$day", { waterLog(day) })
    LabCard(title = "Water", icon = LabIcons.water, onClick = { navigator.open(Water(day.takeIf { it != today })) }) {
        if (failed) return@LabCard LabUnreadable()
        LabHint(shown?.run { this.today.amountText(unit) } ?: "")
    }
}
