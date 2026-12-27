package com.thelab.weight

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.preferences
import com.thelab.core.data.trendNow
import com.thelab.core.data.weightDays
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday

/** Before today's weigh-in, one tap opens the number pad. After it, the card opens the trend. */
@Composable
internal fun WeightTodayCard(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) {
        Triple(preferences().weightUnit, trendNow(today), between(WEIGH_IN, today, today).firstOrNull()?.data)
    }
    val (unit, trend, weighIn) = saved.value ?: Triple(null, null, null)
    val open = if (saved.value == null || weighIn != null) WeightHome else LogWeight(today.toString())
    LabCard(title = WeightFeature.label, icon = R.drawable.ic_weight, onClick = { navigator.open(open) }) {
        if (saved.unreadable) LabUnreadable()
        if (unit == null) return@LabCard
        if (trend != null) Text("${unit.text(trend.weightG)} trend", style = MaterialTheme.typography.titleLarge)
        LabHint(if (weighIn == null) "No weigh-in yet today. Tap to log it." else "Weighed in at ${unit.text(weighIn.weightG)} today")
    }
}

private const val CHART_DAYS = 30L

/** The chart of the Weight tab, for the last month. */
@Composable
internal fun WeightChartCard(navigator: Navigator) {
    val today = rememberToday()
    val from = today.minusDays(CHART_DAYS - 1)
    val saved = rememberSaved(today) { preferences().weightUnit to weightDays(from, today) }
    LabCard(title = "Weight over time", icon = LabIcons.chart, wide = true, onClick = { navigator.open(WeightHome) }) {
        if (saved.unreadable) return@LabCard LabUnreadable()
        val (unit, days) = saved.value ?: return@LabCard Spacer(Modifier.height(LOADING_HEIGHT))
        if (days.none { it.trendG != null }) LabHint("Your weigh-ins of the last $CHART_DAYS days show up here.")
        else WeightChart(days, from, today, unit)
    }
}

/** About what the chart needs, so that the cards below hardly move once it is there. */
private val LOADING_HEIGHT = 264.dp
