package com.thelab.weight

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.TrendNow
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeighIn
import com.thelab.core.data.WeightDay
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.daysThrough
import com.thelab.core.data.preferences
import com.thelab.core.data.trendNow
import com.thelab.core.data.weightDays
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.core.ui.textWithin
import java.time.LocalDate

internal data class WeightHistory(
    val unit: WeightUnit,
    val trend: TrendNow?,
    val weighIns: Map<LocalDate, List<Record<WeighIn>>>,
    /** Every day from the first weigh-in through today. */
    val days: List<WeightDay>,
)

internal fun Reader.weightHistory(today: LocalDate): WeightHistory {
    val weighIns = all(WEIGH_IN).filter { it.data.day <= today }.groupBy { it.data.day }
    val days = weighIns.keys.minOrNull()?.let { weightDays(it, today) }.orEmpty()
    return WeightHistory(preferences().weightUnit, trendNow(today), weighIns, days)
}

@Composable
internal fun WeightScreen(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { weightHistory(today) }
    val history = saved.value
    val todays = history?.weighIns?.get(today)?.first()
    LabScreen(
        title = WeightFeature.label,
        actions = { AskClaudeButton(history?.let { askAbout(it, today) }) },
        bottom = {
            LabButton(
                text = if (todays == null) "Log today's weight" else "Change today's weight",
                onClick = { navigator.open(LogWeight(today.toString(), todays?.id)) },
                enabled = history != null,
            )
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (history == null) return@LabScreen
        if (history.trend == null) {
            LabCard(title = "Your trend starts with one weigh-in", icon = LabIcons.trend) {
                LabHint("Weight jumps around from day to day with water and food. The trend looks past that, and it still works when you skip days.")
            }
        } else {
            TrendCard(history.unit, history.trend, today)
            ChartCard(history, today)
        }
        WeighInsCard(history, today, onOpen = navigator::open)
    }
}

@Composable
private fun TrendCard(unit: WeightUnit, trend: TrendNow, today: LocalDate) {
    LabCard(title = "Trend", icon = LabIcons.trend) {
        Text(unit.text(trend.weightG), style = MaterialTheme.typography.displaySmall)
        LabHint(if (trend.day == today) "Estimated from your weigh-ins" else "Estimated from your weigh-ins up to ${trend.day.textWithin(today)}")
        for ((label, change) in trend.changes) Line(label, unit.changeOrWhyNot(change), quiet = change == null)
    }
}

private enum class Range(val label: String, val days: Long?) {
    MONTH("1M", 30), QUARTER("3M", 91), YEAR("1Y", 365), ALL("All", null)
}

@Composable
private fun ChartCard(history: WeightHistory, today: LocalDate) {
    var range by rememberSaveable { mutableStateOf(Range.MONTH) }
    LabCard(title = "Over time", icon = LabIcons.chart) {
        val from = range.days?.let { today.minusDays(it - 1) } ?: minOf(history.days.first().day, today.minusDays(6))
        WeightChart(history.days.filter { it.day >= from }, from, today, history.unit)
        LabChoice(Range.entries, range, { it.label }, { range = it }, Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun WeighInsCard(history: WeightHistory, today: LocalDate, onOpen: (LogWeight) -> Unit) {
    var shown by rememberSaveable { mutableIntStateOf(DAYS_LISTED) }
    // A week back at least, so that days from before the first weigh-in can be filled in too.
    val first = minOf(history.days.firstOrNull()?.day ?: today, today.minusDays(6))
    val from = maxOf(first, today.minusDays(shown - 1L))
    LabCard(title = "Weigh-ins", icon = LabIcons.list) {
        LabHint("Tap a day to add or correct its weight.")
        for (day in from.daysThrough(today).asReversed()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val weighIns = history.weighIns[day].orEmpty()
            if (weighIns.isEmpty()) Line(day.text(today), NO_WEIGH_IN, quiet = true) { onOpen(LogWeight("$day")) }
            for (weighIn in weighIns) {
                Line(day.text(today), history.unit.text(weighIn.data.weightG)) { onOpen(LogWeight("$day", weighIn.id)) }
            }
        }
        if (from > first) LabSecondaryButton("Show earlier days", onClick = { shown += 28 })
    }
}

@Composable
private fun Line(label: String, value: String, quiet: Boolean = false, onClick: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick).heightIn(min = 48.dp)),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (quiet) LabHint(value) else Text(value, style = MaterialTheme.typography.titleMedium)
    }
}
