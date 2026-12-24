package com.thelab.food.log

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.DayStatus
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodDay
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.NutritionDay
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.TARGETS
import com.thelab.core.data.foodDays
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabProgress
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabSwitchRow
import com.thelab.core.ui.LabTheme
import com.thelab.food.AddFood
import com.thelab.food.ChangeEntry
import com.thelab.food.R
import java.time.LocalDate

/** What a day's page shows, all read at the same moment. */
data class DayLog(val food: FoodDay, val entries: List<Record<FoodEntry>>, val before: List<FoodEntry>, val targets: Nutrients?)

fun Reader.dayLog(day: LocalDate) = DayLog(
    food = foodDays(day, day).single(),
    entries = between(FOOD_ENTRY, day, day),
    before = day.minusDays(1).let { between(FOOD_ENTRY, it, it) }.map { it.data },
    targets = inForce(TARGETS, day)?.data?.everyDay,
)

/** The day's log, hour by hour. */
@Composable
fun FoodHomeScreen(navigator: Navigator) {
    val now = LocalNow.current
    val today = now().toLocalDate()
    // Saved as text, and null for today, so that a page left open overnight moves on to the new day.
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val day = chosen?.let(LocalDate::parse) ?: today
    fun show(other: LocalDate) {
        chosen = other.takeIf { it != today }?.toString()
    }
    val (shown, failed) = watch("day-$day", { dayLog(day) })

    LabScreen(
        title = "Food",
        bottom = {
            UndoLine()
            LabButton("Add food", onClick = { navigator.open(AddFood(Slot(day.takeIf { it != today }))) })
        },
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LabIconButton(R.drawable.ic_earlier, "Day before") { show(day.minusDays(1)) }
            Text(day.shortName(today), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
            LabIconButton(R.drawable.ic_later, "Day after") { show(day.plusDays(1)) }
        }
        if (failed) LabCard(title = "Something is wrong") { Text(CANT_READ) }
        if (shown == null) return@LabScreen
        LabCard(title = "Eaten") { DayTotals(shown.food, shown.targets) }
        if (day == today) UsualMealCard(shown.entries.map { it.data }, today)
        shown.entries.hours().forEach { (hour, entries) -> HourCard(hour, entries, day, today, navigator) }
        DayOptions(shown, day, today)
    }
}

/** Calories and macros against the targets. Totals that miss something say so. */
@Composable
fun DayTotals(day: FoodDay, targets: Nutrients?) {
    if (day.status == DayStatus.MISSING) LabHint("Nothing logged yet.")
    if (day.status == DayStatus.FASTED) LabHint("Fasted")
    val macros = LabTheme.macros
    val eaten = day.totals
    @Composable
    fun line(label: String, n: Nutrient, color: Color) {
        // A day without entries has no totals. Its bars start empty, and the line above says why.
        val amount = n.of(eaten) ?: if (day.entries == 0) 0 else return LabHint("$label: not known")
        LabProgress(label, n.shown(amount), targets?.let(n.of)?.let { n.shown(it) }, if (n == Nutrient.ENERGY) "kcal" else "g", if (n == Nutrient.ENERGY) 0 else 1, color = color)
    }
    line("Calories", Nutrient.ENERGY, macros.calories)
    line("Protein", Nutrient.PROTEIN, macros.protein)
    line("Carbs", Nutrient.CARBS, macros.carbs)
    line("Fat", Nutrient.FAT, macros.fat)
    val unknown = day.unknown.filterKeys { it != Nutrient.FIBER }
    if (unknown.isNotEmpty()) {
        val names = unknown.keys.joinToString(", ") { if (it == Nutrient.ENERGY) "calories" else it.name.lowercase() }
        LabHint("The real total may be higher. Some food has no value for: $names.")
    }
    if (day.status == DayStatus.PARTIAL) LabHint("Not everything was logged this day.")
}

/** The meal usually eaten around now, logged with one tap. Gone once any of it is logged. */
@Composable
private fun UsualMealCard(entries: List<FoodEntry>, today: LocalDate) {
    val now = LocalNow.current
    val meal = rememberUsuals(Slot()).value?.meals?.firstOrNull() ?: return
    val eaten = entries.filter { it.isAround(now().toLocalTime()) }.map { it.foodKey }
    if (meal.foods.any { it in eaten }) return
    val log = rememberFoodLog()
    LabCard(title = "Usual around now") {
        MealSummary(meal)
        LabSecondaryButton("Log this meal", onClick = { log.addNow(meal.entries, Slot().at(now())) }, Modifier.padding(top = 8.dp), enabled = !log.busy)
    }
}

@Composable
fun MealSummary(meal: Meal) {
    meal.entries.forEach { Text(listOfNotNull(it.name, it.amountText).joinToString(", "), style = MaterialTheme.typography.bodyLarge) }
    LabHint(meal.entries.map { it.nutrients }.total().let { "${it.kcalText()}  ·  ${it.macroText()}" })
}

/** Logs copies of [entries] together at [time]. */
fun FoodLog.addNow(entries: List<FoodEntry>, time: LogTime, then: (List<String>) -> Unit = {}) =
    add(entries.map { it.copy(day = time.day, at = time.at) }, then = then)

/** Entries by the hour on the clock, in the order they were eaten. */
private fun List<Record<FoodEntry>>.hours() =
    sortedBy { it.data.at }.groupBy { it.data.at.toLocalDateTime().run { toLocalDate() to hour } }.entries.map { (key, entries) -> key.second to entries }

@Composable
private fun HourCard(hour: Int, records: List<Record<FoodEntry>>, day: LocalDate, today: LocalDate, navigator: Navigator) {
    val log = rememberFoodLog()
    val now = LocalNow.current
    val entries = records.map { it.data }
    val afterMidnight = entries.first().at.toLocalDate() > day
    LabCard(title = hourName(hour) + if (afterMidnight) ", after midnight" else "") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LabHint(entries.map { it.nutrients }.total().let { "${it.kcalText()}  ·  ${it.macroText()}" }, Modifier.weight(1f))
            LabIconButton(R.drawable.ic_copy, if (day == today) "Log ${hourName(hour)} again now" else "Copy ${hourName(hour)} to today") {
                val time = Slot(hour = hour.takeIf { day != today }).at(now())
                log.addNow(entries, time)
            }
            if (!afterMidnight) {
                LabIconButton(R.drawable.ic_add, "Add food at ${hourName(hour)}") { navigator.open(AddFood(Slot(day.takeIf { it != today }, hour))) }
            }
        }
        records.forEach { FoodRow(it.data, onClick = { navigator.open(ChangeEntry(it.id)) }) }
    }
}

@Composable
private fun DayOptions(shown: DayLog, day: LocalDate, today: LocalDate) {
    val log = rememberFoodLog()
    val now = LocalNow.current
    fun copy(entries: List<FoodEntry>, from: LocalDate, to: LocalDate) =
        log.add(entries.map { it.copy(day = to, at = it.at.moved(from, to, now())) }, "Copied ${from.shortName(today)} to ${to.shortName(today)}")

    if (shown.entries.isEmpty() && shown.before.isNotEmpty()) {
        val before = day.minusDays(1)
        LabSecondaryButton("Copy everything from ${before.shortName(today).inSentence()}", { copy(shown.before, before, day) }, enabled = !log.busy)
    }
    if (shown.entries.isNotEmpty() && day != today) {
        LabSecondaryButton("Copy this day to today", { copy(shown.entries.map { it.data }, day, today) }, enabled = !log.busy)
    }
    if (day > today) return
    LabCard(title = "About this day") {
        if (shown.entries.isEmpty()) {
            LabSwitchRow(
                "I fasted", shown.food.status == DayStatus.FASTED,
                { log.mark(day, NutritionDay.Status.FASTED.takeIf { _ -> it }) },
                description = "Counts as zero. Otherwise an empty day counts as not logged.",
            )
        } else {
            LabSwitchRow(
                "I didn't log everything", shown.food.status == DayStatus.PARTIAL,
                { log.mark(day, NutritionDay.Status.PARTIAL.takeIf { _ -> it }) },
                description = "Leaves this day out of your averages.",
            )
        }
    }
}

private fun String.inSentence() = if (this == "Today" || this == "Yesterday" || this == "Tomorrow") lowercase() else this

/** Today's totals, for the Today tab. */
@Composable
fun FoodTodayCard() {
    val today = LocalNow.current().toLocalDate()
    val (shown, failed) = watch("day-$today", { dayLog(today) })
    if (failed) Text(CANT_READ)
    if (shown != null) DayTotals(shown.food, shown.targets)
}
