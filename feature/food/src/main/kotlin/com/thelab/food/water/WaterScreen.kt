package com.thelab.food.water

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thelab.core.Navigator
import com.thelab.core.data.WaterDay
import com.thelab.core.data.shown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.ChartPoint
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChart
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabRing
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.LabTurn
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.text
import com.thelab.core.ui.textWithin
import com.thelab.food.R
import com.thelab.food.log.LocalNow
import com.thelab.food.log.UndoLine
import com.thelab.food.log.rememberFoodLog
import com.thelab.food.log.rememberNow
import com.thelab.food.log.shortName
import com.thelab.food.log.watch
import com.thelab.food.today.runs
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun WaterScreen(key: Water, navigator: Navigator) {
    val today = rememberNow().toLocalDate()
    // Saved as text, and null for today, so that a page left open overnight moves on to the new day.
    var chosen by rememberSaveable { mutableStateOf(key.day?.toString()) }
    val day = chosen?.let(LocalDate::parse) ?: today
    fun show(other: LocalDate) {
        chosen = other.takeIf { it < today }?.toString()
    }
    val (shown, failed) = watch("water-page-$day", { waterLog(day, WATER_DAYS - 1) })
    LabScreen(
        title = "Water",
        onBack = navigator::back,
        actions = { AskClaudeButton(shown?.let { askAbout(it, today) }) },
        bottom = { UndoLine(ofWater = true) },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LabIconButton(R.drawable.ic_earlier, "Day before") { show(day.minusDays(1)) }
            LabTurn(day.toEpochDay(), Modifier.weight(1f)) {
                Text(LocalDate.ofEpochDay(it).shortName(today), Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
            }
            // Water that wasn't drunk yet can't be logged.
            if (day < today) LabIconButton(R.drawable.ic_later, "Day after") { show(day.plusDays(1)) } else Spacer(Modifier.size(48.dp))
        }
        if (failed) LabUnreadable()
        if (shown == null) return@LabScreen
        Amount(shown)
        AddWater(shown, day.takeIf { it != today }, navigator)
        if (shown.drinks.isNotEmpty()) Drinks(shown, navigator)
        LabSecondaryButton(shown.today.goalUl?.let { "Goal: ${shown.unit.text(it)} a day" } ?: "Set a daily goal", { navigator.open(SetWaterGoal) }, icon = LabIcons.goal)
        LabSecondaryButton("Change your cups and bottles", { navigator.open(WaterCups) }, icon = LabIcons.cup)
        if (shown.days.any { it.drinks > 0 }) OverTime(shown, day, today)
    }
}

@Composable
private fun Amount(log: WaterLog) {
    val water = log.today
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
        LabRing(water.share, Modifier.fillMaxWidth().wrapContentWidth(), LabTheme.hue) {
            val style = MaterialTheme.typography.displaySmall
            Text(log.unit.number(water.totalUl), style = style, autoSize = TextAutoSize.StepBased(16.sp, style.fontSize), maxLines = 1)
            LabHint(water.goalUl?.let { "of ${log.unit.text(it)}" } ?: log.unit.label)
        }
        water.leftText(log.unit)?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
private fun AddWater(shown: WaterLog, day: LocalDate?, navigator: Navigator) {
    val log = rememberFoodLog()
    val now = LocalNow.current
    LabCard(title = "Add water", icon = LabIcons.add) {
        Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            for (row in shown.settings.cupsToShow.chunked(CUPS_IN_A_ROW)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (cup in row) key(cup.id) { CupTile(cup, shown.unit, Modifier.weight(1f)) { log.addCup(cup, day, now(), shown.unit) } }
                    repeat(CUPS_IN_A_ROW - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            LabSecondaryButton("Other amount", { navigator.open(OtherWater(day)) }, icon = LabIcons.edit)
        }
    }
}

/** Newest first, because that is the one to correct. */
@Composable
private fun Drinks(log: WaterLog, navigator: Navigator) = LabCard(title = "Logged", icon = LabIcons.list) {
    for (drink in log.drinks.asReversed()) key(drink.id) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = "Change") { navigator.open(ChangeWater(drink.id)) }.heightIn(min = 48.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Text(drink.data.name ?: "Water", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            LabHint(drink.data.at.format(CLOCK))
            Text(log.unit.text(drink.data.volumeUl), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** A dot for each day with water, and a line through those that are over. A day without any breaks it. */
@Composable
private fun OverTime(log: WaterLog, day: LocalDate, today: LocalDate) = LabCard(title = "Over time", icon = LabIcons.chart) {
    var picked by remember(day) { mutableStateOf<LocalDate?>(null) }
    val logged = log.days.filter { it.drinks > 0 }
    fun WaterDay.point() = ChartPoint(this.day, log.unit.shown(totalUl).toDouble())
    LabHint(
        picked?.let { date -> log.days.firstOrNull { it.day == date } }?.let { "${it.day.text(today)}: ${if (it.drinks == 0) "nothing logged" else it.amountText(log.unit)}" }
            ?: listOfNotNull(average(log.days, today, log.unit), "Touch a day to read it.").joinToString(" "),
    )
    LabChart(
        dots = remember(log) { logged.map { it.point() } },
        lines = remember(log, today) { logged.filter { it.day < today }.runs { it.day }.map { run -> run.map { it.point() } } },
        from = log.days.first().day,
        today = day,
        description = "Chart of ${logged.size} days with water, up to ${day.textWithin(today)}",
        picked = picked,
        onPick = { picked = it },
        goal = log.today.goalUl?.let { log.unit.shown(it).toDouble() },
    )
}

private val CLOCK = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
