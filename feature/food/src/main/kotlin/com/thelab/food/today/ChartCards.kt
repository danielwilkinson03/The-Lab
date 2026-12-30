package com.thelab.food.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.TodayCard
import com.thelab.core.TodayCard.Type
import com.thelab.core.data.DayStatus
import com.thelab.core.data.DayTargetsLookup
import com.thelab.core.data.FoodDay
import com.thelab.core.data.Nutrient
import com.thelab.core.data.average
import com.thelab.core.data.dayTargets
import com.thelab.core.data.foodDays
import com.thelab.core.data.weightDays
import com.thelab.core.isShown
import com.thelab.core.ui.ChartPoint
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChart
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.text
import com.thelab.core.ui.textWithin
import com.thelab.food.AddFood
import com.thelab.food.FoodHome
import com.thelab.food.R
import com.thelab.food.ScanBarcode
import com.thelab.food.log.Slot
import com.thelab.food.log.WayToLog
import com.thelab.food.log.WaysToLog
import com.thelab.food.log.rememberNow
import com.thelab.food.log.watch
import com.thelab.food.log.waysToLog
import com.thelab.food.photo.TypeMeal
import com.thelab.food.restaurants.WhatToOrder
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.targets.TargetsHome
import com.thelab.food.water.WATER_PART
import com.thelab.food.water.WaterTodayCard
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

internal val FOOD_TODAY_CARDS = listOf(
    TodayCard("food.today", "Food", "Calories, protein, carbs and fat left today", Type.TRACKER, R.drawable.ic_food, startsOn = true, whenOff = { FoodNews(it) }) { FoodTodayCards(it) },
    TodayCard("food.water.today", "Water", "What you drank today, and your cups to log with one tap", Type.TRACKER, LabIcons.water, startsOn = true, part = WATER_PART) { WaterTodayCard(it) },
    TodayCard("food.calories.today", "Calories over time", "The last 30 days, next to your target", Type.CHART, LabIcons.chart) { EatenCard(Nutrient.ENERGY, it) },
    TodayCard("food.protein.today", "Protein over time", "The last 30 days, next to your target", Type.CHART, LabIcons.chart) { EatenCard(Nutrient.PROTEIN, it) },
    TodayCard("food.burned.today", "Calories burned over time", "The app's estimate for the last 90 days", Type.CHART, LabIcons.burned, part = TARGETS_PART) { BurnedCard(it) },
    TodayCard("food.log.today", "Log food", "A button for each way to log: search, scan, photo and more", Type.TOOL, LabIcons.add) { LogCard(it) },
)

private const val EATEN_DAYS = 30L
private const val BURNED_DAYS = 90L

/** About what a chart needs, so that the cards below hardly move once it is there. */
private val LOADING_HEIGHT = 264.dp

/** Nearly every way to log now: the ones left out are on the Add food page. The food log goes underneath, because that is where a new entry shows up and can be undone. */
@Composable
private fun LogCard(navigator: Navigator) = LabCard(title = "Log food", icon = LabIcons.add) {
    val ways = listOf(WayToLog("Search", LabIcons.search, AddFood())) + waysToLog(Slot()).filter { it.screen !is WhatToOrder && it.screen !is TypeMeal }
    Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
        // A card is too narrow for three long names.
        WaysToLog(ways, inARow = 2) { screen ->
            navigator.open(FoodHome)
            navigator.openFresh(
                when (screen) {
                    is AddFood -> AddFood.now()
                    is ScanBarcode -> ScanBarcode.now()
                    else -> screen
                },
            )
        }
    }
}

/** A dot for each day with food, and a line through the days that are over and fully logged. A missing day breaks it. */
@Composable
private fun EatenCard(nutrient: Nutrient, navigator: Navigator) {
    val today = rememberNow().toLocalDate()
    val from = today.minusDays(EATEN_DAYS - 1)
    val (read, failed) = watch("eaten-$today", { foodDays(from, today) to dayTargets(from, today) })
    val targetsShown = isShown(TARGETS_PART)
    var picked by remember(today) { mutableStateOf<LocalDate?>(null) }
    val name = if (nutrient == Nutrient.ENERGY) "Calories" else nutrient.name.lowercase().replaceFirstChar(Char::uppercase)
    LabCard(title = "$name over time", icon = LabIcons.chart, wide = true, onClick = { navigator.open(FoodHome) }) {
        if (failed) return@LabCard LabUnreadable()
        val (days, targets) = read ?: return@LabCard Spacer(Modifier.height(LOADING_HEIGHT))
        val known = days.filter { it.status != DayStatus.MISSING && nutrient.of(it.totals) != null }
        if (known.isEmpty()) return@LabCard LabHint("The days you log food show up here.")
        val goals = targets.takeIf { targetsShown }
        LabHint(picked?.let { day -> days.first { it.day == day }.describe(nutrient, goals, today) } ?: summary(days, nutrient, today))
        LabChart(
            dots = remember(known) { known.map { it.point(nutrient) } },
            lines = remember(known, today) { known.filter { it.day < today && it.status != DayStatus.PARTIAL }.runs { it.day }.map { run -> run.map { it.point(nutrient) } } },
            from = from,
            today = today,
            description = "Chart of ${known.size} days with food, from ${from.textWithin(today)} to today",
            picked = picked,
            onPick = { picked = it },
            goal = goals?.on(today)?.nutrients?.let(nutrient.of)?.let { nutrient.shown(it).toDouble() },
        )
    }
}

private fun FoodDay.point(nutrient: Nutrient) = ChartPoint(day, nutrient.shown(nutrient.of(totals)!!).toDouble())

/** Splits days in order wherever one is missing in between. */
internal fun <T> List<T>.runs(day: (T) -> LocalDate): List<List<T>> = buildList<MutableList<T>> {
    for (one in this@runs) if (lastOrNull()?.last()?.let(day) == day(one).minusDays(1)) last() += one else add(mutableListOf(one))
}

private fun Nutrient.text(amount: BigDecimal) = "%,.${amount.scale()}f ${if (this == Nutrient.ENERGY) "kcal" else "g"}".format(Locale.US, amount)

private fun summary(days: List<FoodDay>, nutrient: Nutrient, today: LocalDate): String {
    val average = days.average(today)
    val perDay = average.perDay[nutrient]
    val count = if (average.daysCounted == 1) "1 full day" else "${average.daysCounted} full days"
    return listOfNotNull(perDay?.let { "${nutrient.text(it)} a day on average, over $count." }, "Touch a day to read it.").joinToString(" ")
}

/** Such as "Apr 4: 2,310 kcal, target 2,500 kcal". */
private fun FoodDay.describe(nutrient: Nutrient, targets: DayTargetsLookup?, today: LocalDate): String {
    val amount = nutrient.of(totals)?.let { nutrient.text(nutrient.shown(it)) }
    val eaten = when {
        status == DayStatus.MISSING -> "nothing logged"
        status == DayStatus.FASTED -> "fasted"
        amount == null -> "not known"
        status == DayStatus.PARTIAL -> "at least $amount, partly logged"
        nutrient in unknown -> "at least $amount"
        day == today -> "$amount so far"
        else -> amount
    }
    val target = targets?.on(day)?.nutrients?.let(nutrient.of)?.let { ", target ${nutrient.text(nutrient.shown(it))}" }.orEmpty()
    return "${day.text(today)}: $eaten$target"
}

/** The estimate of each day, which the weekly targets go by. */
@Composable
private fun BurnedCard(navigator: Navigator) {
    val today = rememberNow().toLocalDate()
    val from = today.minusDays(BURNED_DAYS - 1)
    val (days, failed) = watch("burned-$today", { weightDays(from, today).mapNotNull { day -> day.burnedCal?.let { day.day to it } } })
    var picked by remember(today) { mutableStateOf<LocalDate?>(null) }
    LabCard(title = "Calories burned over time", icon = LabIcons.burned, wide = true, onClick = { navigator.open(TargetsHome) }) {
        if (failed) return@LabCard LabUnreadable()
        if (days == null) return@LabCard Spacer(Modifier.height(LOADING_HEIGHT))
        if (days.isEmpty()) return@LabCard LabHint("It takes about three weeks of food and weigh-ins to work out what you burn.")
        fun text(cal: Long) = "about ${Nutrient.ENERGY.text(Nutrient.ENERGY.shown(cal))} a day"
        LabHint(
            picked?.let { day -> "${day.text(today)}: ${days.firstOrNull { it.first == day }?.let { text(it.second) } ?: "no estimate"}" }
                ?: "You burn ${text(days.last().second)}. Touch a day to read it.",
        )
        LabChart(
            dots = emptyList(),
            lines = remember(days) {
                val points = days.map { (day, cal) -> ChartPoint(day, Nutrient.ENERGY.shown(cal).toDouble()) }
                buildList<MutableList<ChartPoint>> { for (point in points) if (lastOrNull()?.last()?.day == point.day.minusDays(1)) last() += point else add(mutableListOf(point)) }
            },
            from = from,
            today = today,
            description = "Chart of the calories you burn, from ${from.textWithin(today)} to today",
            picked = picked,
            onPick = { picked = it },
        )
    }
}
