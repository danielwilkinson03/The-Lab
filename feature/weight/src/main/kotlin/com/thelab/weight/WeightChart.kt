package com.thelab.weight

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.thelab.core.data.WeightDay
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.shown
import com.thelab.core.ui.ChartPoint
import com.thelab.core.ui.LabChart
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.text
import com.thelab.core.ui.textWithin
import java.time.LocalDate

/** Weigh-ins as dots and the trend as a line. A day without a weigh-in has no dot, and a long gap breaks the line. [from] must be before [today]. */
@Composable
internal fun WeightChart(days: List<WeightDay>, from: LocalDate, today: LocalDate, unit: WeightUnit) {
    var picked by remember(from, today) { mutableStateOf<LocalDate?>(null) }
    LabHint(picked?.let { describe(it, days, today, unit) } ?: "Dots are weigh-ins and the line is the trend. Touch a day to read it.")
    LabChart(
        dots = remember(days, unit) { days.flatMap { day -> day.weighIns.map { ChartPoint(day.day, unit.number(it.weightG)) } } },
        lines = remember(days, unit) { trendLines(days, unit) },
        from = from,
        today = today,
        description = "Chart of ${days.count { it.weighIns.isNotEmpty() }} days with a weigh-in, from ${from.textWithin(today)} to today",
        picked = picked,
        onPick = { picked = it },
    )
}

/** One line for each run of days that all have a trend. */
private fun trendLines(days: List<WeightDay>, unit: WeightUnit): List<List<ChartPoint>> = buildList<MutableList<ChartPoint>> {
    for (day in days) {
        val point = ChartPoint(day.day, unit.number(day.trendG ?: continue))
        if (lastOrNull()?.last()?.day == day.day.minusDays(1)) last() += point else add(mutableListOf(point))
    }
}

private fun describe(picked: LocalDate, days: List<WeightDay>, today: LocalDate, unit: WeightUnit): String {
    val day = days.firstOrNull { it.day == picked }
    val weighIns = day?.weighIns.orEmpty().joinToString(" and ") { unit.text(it.weightG) }.ifEmpty { "no weigh-in" }
    val trend = day?.trendG?.let { ", trend ${unit.text(it)}" }.orEmpty()
    return "${picked.text(today)}: $weighIns$trend"
}

private fun WeightUnit.number(grams: Long) = shown(grams).toDouble()
