package com.thelab.food.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.food.FoodOn
import com.thelab.food.log.FoodLog
import com.thelab.food.log.LocalNow
import com.thelab.food.log.Meal
import com.thelab.food.log.UndoLine
import com.thelab.food.log.hourName
import com.thelab.food.log.kcalText
import com.thelab.food.log.lineIn
import com.thelab.food.log.rememberFoodLog
import com.thelab.food.log.rememberNow
import com.thelab.food.log.shortName
import com.thelab.food.log.summary
import com.thelab.food.log.total
import com.thelab.food.log.totalLines
import com.thelab.food.log.watch
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.targets.inBrackets
import com.thelab.food.targets.label
import com.thelab.food.targets.shiftText
import java.time.LocalDate
import java.time.ZonedDateTime

/** The next seven days: what is planned, and what that leaves of each day's targets. */
@Composable
internal fun WeekPlanScreen(navigator: Navigator) {
    val today = rememberNow().toLocalDate()
    val now = LocalNow.current
    val log = rememberFoodLog()
    val targetsShown = isShown(TARGETS_PART)
    val (days, failed) = watch("week-$today", { rev to planDays(today.plusDays(1), today.plusDays(PLAN_DAYS)) }) { (_, days) ->
        days.map { it.copy(planned = log.upToDate(it.planned)) }
    }
    LabScreen(
        title = "Next 7 days",
        onBack = navigator::back,
        actions = { AskClaudeButton(days?.takeIf { all -> all.any { !it.isEmpty } }?.let { askAboutPlan(it, targetsShown) }) },
        bottom = { UndoLine() },
    ) {
        if (failed) LabUnreadable()
        if (days == null) return@LabScreen
        val usual = rememberUsualDay(today).value
        val empty = days.filter { it.isEmpty }.map { it.day }
        if (usual != null && usual.isEmpty()) LabHint("Once you've logged the same meals a few times, you can plan them here with one tap.")
        if (!usual.isNullOrEmpty() && empty.isNotEmpty()) {
            LabSecondaryButton(
                if (empty.size == 1) "Fill the empty day with your usual meals" else "Fill ${empty.size} empty days with your usual meals",
                { log.planMeals(usual, empty, now()) },
            )
        }
        days.forEach { day -> DayCard(day, day.day.shortName(today), targetsShown) { navigator.open(FoodOn(day.day)) } }
    }
}

@Composable
private fun DayCard(day: PlanDay, name: String, targetsShown: Boolean, onClick: () -> Unit) {
    LabCard(title = name, onClick = onClick) {
        val withPlan = day.withPlan(targetsShown)
        withPlan.type?.let { LabHint(it.label.replaceFirstChar(Char::uppercase)) }
        shiftText(withPlan.shiftCal)?.let { LabHint(it) }
        if (day.food.entries > 0) Line("Already logged", day.food.totals.kcalText())
        day.planned.forEach { meal ->
            Line("${hourName(meal.hour)}  ${meal.entries.joinToString(", ") { it.name }}", meal.entries.map { it.nutrients }.total().kcalText())
        }
        if (day.isEmpty) LabHint("Nothing planned yet.") else OpenText(withPlan)
    }
}

@Composable
private fun Line(text: String, amount: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), Arrangement.spacedBy(12.dp)) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(amount, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Plans each of [meals] on each of [days], at its usual time. */
internal fun FoodLog.planMeals(meals: List<Meal>, days: List<LocalDate>, now: ZonedDateTime) {
    val foods = meals.flatMap { it.entries }
    planOn(days, foods, now, if (days.size > 1) "Planned your usual meals for ${days.size} days" else "Planned ${foods.summary()}")
}

/** The page for Claude. */
internal fun askAboutPlan(days: List<PlanDay>, targetsShown: Boolean): String = askClaudeText(
    "My meal plan. None of the planned food has been eaten yet.",
    *days.flatMap { day ->
        val withPlan = day.withPlan(targetsShown)
        val type = day.targets?.takeIf { targetsShown }?.inBrackets().orEmpty()
        listOf("", "${day.day.inFull()}$type") + when {
            day.isEmpty -> listOf("Nothing planned yet.")
            else -> listOfNotNull(day.food.totals.takeIf { day.food.entries > 0 }?.let { "Already logged: ${it.kcalText()}" }) +
                day.planned.flatMap { it.entries }.map { it.lineIn(day.day) } +
                (if (withPlan.targets == null) "In all:" else "In all / daily target:") + withPlan.food.totalLines(withPlan.targets).map { it.text }
        }
    }.toTypedArray(),
)
