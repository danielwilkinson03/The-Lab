package com.thelab.food.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.isShown
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.food.AddFood
import com.thelab.food.ChangeEntry
import com.thelab.food.R
import com.thelab.food.WeekPlan
import com.thelab.food.log.AddButton
import com.thelab.food.log.EntryRow
import com.thelab.food.log.HISTORY_DAYS
import com.thelab.food.log.IconAction
import com.thelab.food.log.LocalNow
import com.thelab.food.log.Meal
import com.thelab.food.log.MealSummary
import com.thelab.food.log.Slot
import com.thelab.food.log.Watched
import com.thelab.food.log.hourName
import com.thelab.food.log.inSentence
import com.thelab.food.log.kcalText
import com.thelab.food.log.macroText
import com.thelab.food.log.rememberFoodLog
import com.thelab.food.log.rememberNow
import com.thelab.food.log.shortName
import com.thelab.food.log.summary
import com.thelab.food.log.total
import com.thelab.food.log.usualDay
import com.thelab.food.log.watch
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.today.DayFood
import java.time.LocalDate

/** The usual meals of a whole day, with the foods' current numbers. */
@Composable
internal fun rememberUsualDay(today: LocalDate): Watched<List<Meal>> {
    val log = rememberFoodLog()
    return watch("usual-day-$today", { rev to between(FOOD_ENTRY, today.minusDays(HISTORY_DAYS), today) }) { (_, history) ->
        usualDay(history.map { it.data }, today).map { meal -> Meal(meal.entries.map { log.current(it) }) }
    }
}

/** What is left of the targets once the plan is eaten. */
@Composable
internal fun OpenText(day: DayFood) {
    val (calories, macros) = day.openText()
    Text(calories.replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.titleMedium)
    if (macros.isNotEmpty()) LabHint(macros)
}

/** A planned meal. One tap logs it, and until then it counts nowhere. */
@Composable
internal fun PlannedMealCard(meal: PlannedMeal, navigator: Navigator) {
    val log = rememberFoodLog()
    val now = LocalNow.current
    val shownNow = rememberNow()
    val today = shownNow.toLocalDate()
    val canBeLogged = meal.canBeLogged(shownNow)
    val name = hourName(meal.hour)
    var copying by rememberSaveable { mutableStateOf(false) }
    val late = if (meal.afterMidnight) ", after midnight" else ""
    LabCard(title = "$name$late, planned" + if (meal.day < today) " but not logged" else "") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LabHint(meal.entries.map { it.nutrients }.total().let { "${it.kcalText()}  ·  ${it.macroText()}" }, Modifier.weight(1f))
            LabIconButton(R.drawable.ic_copy, "Copy the plan for $name to other days") { copying = true }
            LabIconButton(R.drawable.ic_clear, "Remove $name from the plan") { log.delete(meal.foods, plan = true) }
        }
        meal.foods.forEach { food ->
            EntryRow(food.data, onClick = { navigator.open(ChangeEntry(food.id, planned = true)) }) {
                if (canBeLogged && meal.foods.size > 1) IconAction(R.drawable.ic_add, "Log ${food.data.name}") { log.log(meal, now(), listOf(food)) }
            }
        }
        if (canBeLogged) {
            val time = if (meal.isLoggedNow(shownNow)) "now" else "at $name"
            LabSecondaryButton(if (meal.foods.size > 1) "Log all $time" else "Log $time", { log.log(meal, now()) }, Modifier.padding(top = 8.dp))
        }
    }
    if (copying) CopyPlanDialog(meal.day, meal.entries) { copying = false }
}

/** Asks which days get a copy of [entries] in their plan. */
@Composable
internal fun CopyPlanDialog(from: LocalDate, entries: List<FoodEntry>, onDone: () -> Unit) {
    val log = rememberFoodLog()
    val now = LocalNow.current
    val today = rememberNow().toLocalDate()
    var chosen by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val days = (0L..PLAN_DAYS).map(today::plusDays) - from
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Copy to which days?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LabHint("It is added to the plan for each day you pick.")
                LabChips(days, days.filter { it.toString() in chosen }, { it.shortName(today) }, { day ->
                    chosen = ArrayList(if (day.toString() in chosen) chosen - day.toString() else chosen + day.toString())
                })
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val to = days.filter { it.toString() in chosen }
                    log.planOn(to, entries, now(), "Copied ${entries.summary()} to ${if (to.size == 1) to.single().shortName(today).inSentence() else "${to.size} days"}")
                    onDone()
                },
                enabled = chosen.isNotEmpty(),
            ) { Text("Copy") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

/** The usual meals that a day ahead has nothing planned around yet, each planned with one tap. */
@Composable
internal fun UsualMealsToPlan(day: LocalDate, planned: List<PlannedMeal>, usual: List<Meal>) {
    val log = rememberFoodLog()
    val now = LocalNow.current
    val open = usual.filter { meal -> planned.none { it.isAround(meal.entries.first().at.toLocalTime()) } }
    if (open.isEmpty()) return
    LabCard(title = "Your usual meals", icon = LabIcons.usual) {
        open.forEach { meal ->
            val hour = hourName(meal.entries.first().at.hour)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                Column(Modifier.weight(1f)) {
                    LabHint(hour)
                    MealSummary(meal)
                }
                AddButton("your usual $hour meal", done = false) { log.planMeals(listOf(meal), listOf(day), now()) }
            }
        }
        if (open.size > 1) LabSecondaryButton("Plan all ${open.size}", { log.planMeals(open, listOf(day), now()) }, Modifier.padding(top = 8.dp))
    }
}

/** On today's page: more food for later today, or the days ahead. */
@Composable
internal fun PlanAheadCard(planned: List<PlannedMeal>, today: LocalDate, navigator: Navigator) {
    val now = LocalNow.current
    val log = rememberFoodLog()
    val targetsShown = isShown(TARGETS_PART)
    val tomorrow = today.plusDays(1)
    val next = watch("ahead-$today", { rev to planDays(tomorrow, tomorrow).single() }) { (_, day) -> day.copy(planned = log.upToDate(day.planned)) }.value
    LabCard(title = "Plan ahead", icon = LabIcons.plan) {
        LabHint(
            when {
                next == null -> ""
                next.planned.isEmpty() -> "Nothing planned for tomorrow yet."
                else -> "Tomorrow after your plan: ${next.withPlan(targetsShown).openText().first}"
            },
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            LabSecondaryButton("Later today", { navigator.open(AddFood(Slot(hour = openHour(today, planned, emptyList(), now()), plan = true))) }, Modifier.weight(1f), icon = LabIcons.later)
            LabSecondaryButton("Next 7 days", { navigator.open(WeekPlan) }, Modifier.weight(1f), icon = LabIcons.season)
        }
    }
}
