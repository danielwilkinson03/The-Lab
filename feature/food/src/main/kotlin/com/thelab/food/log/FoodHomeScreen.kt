package com.thelab.food.log

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.isShown
import com.thelab.core.data.AutoMode
import com.thelab.core.data.DayStatus
import com.thelab.core.data.DayTargets
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodDay
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.NutritionDay
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.dayTargets
import com.thelab.core.data.foodDays
import com.thelab.core.data.modeOf
import com.thelab.core.data.setMode
import com.thelab.core.data.withPlanned
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabProgress
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabSwitchRow
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberNotificationPermission
import com.thelab.core.ui.rememberSaved
import com.thelab.food.AddFood
import com.thelab.food.ChangeEntry
import com.thelab.food.FinishDay
import com.thelab.food.R
import com.thelab.food.plan.CopyPlanDialog
import com.thelab.food.plan.OpenText
import com.thelab.food.plan.PLAN_PART
import com.thelab.food.plan.PlanAheadCard
import com.thelab.food.plan.PlannedMeal
import com.thelab.food.plan.PlannedMealCard
import com.thelab.food.plan.UsualMealsToPlan
import com.thelab.food.plan.openHour
import com.thelab.food.plan.plannedMeals
import com.thelab.food.plan.rememberUsualDay
import com.thelab.food.plan.upToDate
import com.thelab.food.targets.BIG_DAY_PART
import com.thelab.food.targets.PlanBigDay
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.targets.TargetsCard
import com.thelab.food.targets.notes
import com.thelab.food.today.DayFood
import com.thelab.food.today.canFinish
import com.thelab.food.usual.USUAL_MEALS
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZonedDateTime

/** What a day's page shows, all read at the same moment. */
data class DayLog(
    val food: FoodDay,
    val entries: List<Record<FoodEntry>>,
    val before: List<FoodEntry>,
    val targets: DayTargets?,
    /** Never part of [food]: it wasn't eaten. */
    val planned: List<PlannedMeal>,
    val plannedBefore: List<PlannedMeal>,
)

fun Reader.dayLog(day: LocalDate) = DayLog(
    food = foodDays(day, day).single(),
    entries = between(FOOD_ENTRY, day, day),
    before = day.minusDays(1).let { between(FOOD_ENTRY, it, it) }.map { it.data },
    targets = dayTargets(day),
    planned = plannedMeals(day),
    plannedBefore = plannedMeals(day.minusDays(1)),
)

/**
 * The day's log, hour by hour, and what is planned for it.
 *
 * @param start the day to begin with instead of today, with [onBack] to the page that opened it.
 */
@Composable
fun FoodHomeScreen(navigator: Navigator, start: LocalDate? = null, onBack: (() -> Unit)? = null) {
    val today = rememberNow().toLocalDate()
    // Saved as text, and null for today, so that a page left open overnight moves on to the new day.
    var chosen by rememberSaveable { mutableStateOf(start?.toString()) }
    val day = chosen?.let(LocalDate::parse) ?: today
    fun show(other: LocalDate) {
        chosen = other.takeIf { it != today }?.toString()
    }
    val log = rememberFoodLog()
    val planShown = isShown(PLAN_PART)
    // The number of the last save makes a changed recipe count in the plan at once.
    val (shown, failed) = watch("day-$day-$planShown", { rev to dayLog(day) }) { (_, read) ->
        if (planShown) read.copy(planned = log.upToDate(read.planned), plannedBefore = log.upToDate(read.plannedBefore))
        else read.copy(planned = emptyList(), plannedBefore = emptyList())
    }
    val isAhead = planShown && day > today
    val usual = if (isAhead) rememberUsualDay(today).value else null
    val now = LocalNow.current

    val targetsShown = isShown(TARGETS_PART)
    LabScreen(
        title = "Food",
        onBack = onBack,
        actions = { AskClaudeButton(shown?.let { askAbout(it, today, targetsShown) }) },
        bottom = {
            UndoLine()
            if (isAhead) LabButton("Plan food", onClick = { navigator.open(AddFood(Slot(day, openHour(day, shown?.planned.orEmpty(), usual.orEmpty(), now()), plan = true))) })
            else LabButton("Add food", onClick = { navigator.open(AddFood(Slot(day.takeIf { it != today }))) })
        },
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LabIconButton(R.drawable.ic_earlier, "Day before") { show(day.minusDays(1)) }
            Text(day.shortName(today), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
            LabIconButton(R.drawable.ic_later, "Day after") { show(day.plusDays(1)) }
        }
        if (failed) LabUnreadable()
        if (shown == null) return@LabScreen
        val targets = shown.targets.takeIf { targetsShown }
        val withPlan = DayFood(shown.food.withPlanned(shown.planned.flatMap { it.entries }), targets?.nutrients, targets?.type, targets?.shiftCal ?: 0)
        LabCard(title = if (isAhead) "Planned" else "Eaten") {
            targets?.notes(isToday = day == today)?.forEach { LabHint(it) }
            if (isAhead && withPlan.food.status == DayStatus.MISSING) LabHint("Nothing planned yet.")
            DayTotals(if (isAhead) withPlan.food else shown.food, targets?.nutrients, sayWhyEmpty = !isAhead)
            if (isAhead && withPlan.food.entries > 0 && targets != null) OpenText(withPlan)
            if (day <= today) DayMark(shown.food)
        }
        if (day == today && canFinish(withPlan)) LabSecondaryButton("Finish my day", { navigator.openFresh(FinishDay.now()) })
        if (day == today && shown.planned.isNotEmpty()) LabCard(title = "After the rest of your plan") { OpenText(withPlan) }
        shown.planned.forEach { meal -> key("${meal.day} ${meal.afterMidnight} ${meal.hour}") { PlannedMealCard(meal, navigator) } }
        if (day == today) UsualMealCard(shown.entries.map { it.data }, shown.planned, today)
        if (isAhead) UsualMealsToPlan(day, shown.planned, usual.orEmpty())
        shown.entries.hours().forEach { (hour, entries) -> HourCard(hour, entries, day, today, navigator) }
        DayOptions(shown, day, today, isAhead)
        if (targets != null && day > today && day <= today.plusDays(7) && isShown(BIG_DAY_PART)) {
            LabSecondaryButton(if (targets.shiftCal > 0) "Change this big day" else "Save calories for this day", { navigator.open(PlanBigDay(day.toString())) })
        }
        if (day == today && planShown) PlanAheadCard(shown.planned, today, navigator)
        if (day == today && targetsShown) TargetsCard(navigator)
    }
}

/** Calories and macros against the targets. Totals that miss something say so. */
@Composable
fun DayTotals(day: FoodDay, targets: Nutrients?, sayWhyEmpty: Boolean = true) {
    if (sayWhyEmpty) day.statusText?.let { LabHint(it) }
    val macros = LabTheme.macros
    for ((total, color) in day.totalLines(targets).zip(listOf(macros.calories, macros.protein, macros.carbs, macros.fat))) {
        if (total.amount == null) LabHint(total.text)
        else LabProgress(total.label, total.amount, total.target, total.unit, total.decimals, color = color)
    }
    day.warnings.forEach { LabHint(it) }
}

/** The meal usually eaten around now, logged with one tap. Gone once any of it is logged, or when something else is planned. */
@Composable
private fun UsualMealCard(entries: List<FoodEntry>, planned: List<PlannedMeal>, today: LocalDate) {
    val now = LocalNow.current
    val meal = rememberUsuals(Slot(), rememberNow()).value?.meals?.firstOrNull() ?: return
    if (!meal.isStillOpen(now().toLocalTime(), entries, planned)) return
    val log = rememberFoodLog()
    LabCard(title = "Usual around now") {
        MealSummary(meal)
        LabSecondaryButton("Log this meal", onClick = { log.addNow(meal.entries, Slot().at(now())) }, Modifier.padding(top = 8.dp))
        AskAtItsTime()
    }
}

/** Offers the notification for usual meals until Android may show it, or the owner turns it down. */
@Composable
private fun AskAtItsTime() {
    val permission = rememberNotificationPermission()
    if (permission.allowed || rememberSaved { modeOf(USUAL_MEALS) }.value != AutoMode.ASK) return
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    LabHint("A notification can bring up your usual meals at their time, to log with one tap.", Modifier.padding(top = 8.dp))
    Row {
        TextButton(onClick = permission.ask) { Text("Allow notifications") }
        // A choice that didn't save leaves the question here.
        TextButton(onClick = { scope.launch { runCatching { store.edit { setMode(USUAL_MEALS, AutoMode.OFF) } } } }) { Text("No thanks") }
    }
}

@Composable
fun MealSummary(meal: Meal) {
    meal.entries.forEach { Text(listOfNotNull(it.name, it.amountText).joinToString(", "), style = MaterialTheme.typography.bodyLarge) }
    LabHint(meal.entries.map { it.nutrients }.total().let { "${it.kcalText()}  ·  ${it.macroText()}" })
}

/** Logs or plans copies of [entries] together at [time]. */
fun FoodLog.addNow(entries: List<FoodEntry>, time: LogTime, plan: Boolean = false, then: (List<String>) -> Unit = {}) =
    add(entries.map { it.copy(day = time.day, at = time.at) }, plan, then = then)

/** Logs or plans copies of [entries] on another day, at the same times. */
private fun FoodLog.copyDay(entries: List<FoodEntry>, from: LocalDate, to: LocalDate, now: ZonedDateTime, plan: Boolean = false) =
    add(entries.map { it.copy(day = to, at = it.at.moved(from, to, now)) }, plan, "Copied ${entries.summary()} to ${to.shortName(now.toLocalDate()).inSentence()}")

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
                if (day == today) log.addNow(entries, Slot().at(now())) else log.copyDay(entries, day, today, now())
            }
            if (!afterMidnight) {
                LabIconButton(R.drawable.ic_add, "Add food at ${hourName(hour)}") { navigator.open(AddFood(Slot(day.takeIf { it != today }, hour))) }
            }
        }
        records.forEach { EntryRow(it.data, onClick = { navigator.open(ChangeEntry(it.id)) }) }
    }
}

@Composable
private fun DayOptions(shown: DayLog, day: LocalDate, today: LocalDate, isAhead: Boolean) {
    val log = rememberFoodLog()
    val now = LocalNow.current
    // A day ahead can also take what is only planned the day before. A day in the log takes only what was eaten.
    val before = if (isAhead) shown.before + shown.plannedBefore.flatMap { it.entries } else shown.before
    if (shown.entries.isEmpty() && (!isAhead || shown.planned.isEmpty()) && before.isNotEmpty()) {
        val from = day.minusDays(1)
        LabSecondaryButton("Copy everything from ${from.shortName(today).inSentence()}", { log.copyDay(before, from, day, now(), plan = isAhead) })
    }
    if (isAhead && shown.planned.isNotEmpty()) {
        var copying by rememberSaveable { mutableStateOf(false) }
        LabSecondaryButton("Copy this plan to other days", { copying = true })
        if (copying) CopyPlanDialog(day, shown.planned.flatMap { it.entries }) { copying = false }
    }
    if (shown.entries.isNotEmpty() && day != today) {
        LabSecondaryButton("Copy this day to today", { log.copyDay(shown.entries.map { it.data }, day, today, now()) })
    }
}

/** Says how a day in the log counts: an empty one as fasted, one with food as partially logged. */
@Composable
private fun DayMark(food: FoodDay) {
    val log = rememberFoodLog()
    val (label, status, description) = if (food.entries == 0) {
        Triple("I fasted", NutritionDay.Status.FASTED, "Counts as zero. Otherwise an empty day counts as not logged.")
    } else {
        Triple("Partially logged", NutritionDay.Status.PARTIAL, "Keeps the food, but leaves this day out of your averages and calories burned.")
    }
    val isMarked = food.status == if (status == NutritionDay.Status.FASTED) DayStatus.FASTED else DayStatus.PARTIAL
    LabSwitchRow(label, isMarked, { log.mark(food.day, if (it) status else null) }, description = description)
}
