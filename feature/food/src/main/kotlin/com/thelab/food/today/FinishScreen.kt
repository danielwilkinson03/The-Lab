package com.thelab.food.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.DayStatus
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.withPlanned
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.food.FinishDay
import com.thelab.food.R
import com.thelab.food.log.LocalNow
import com.thelab.food.log.ProblemLine
import com.thelab.food.log.Slot
import com.thelab.food.log.addNow
import com.thelab.food.log.amountText
import com.thelab.food.log.at
import com.thelab.food.log.foodKey
import com.thelab.food.log.hourName
import com.thelab.food.log.kcalText
import com.thelab.food.log.lineIn
import com.thelab.food.log.macroText
import com.thelab.food.log.rememberFoodLog
import com.thelab.food.log.rememberNow
import com.thelab.food.log.usualDay
import com.thelab.food.log.watch
import com.thelab.food.plan.OpenText
import com.thelab.food.plan.PLAN_PART
import com.thelab.food.plan.openHour
import com.thelab.food.plan.openText
import com.thelab.food.plan.plannedMeals
import com.thelab.food.plan.upToDate
import com.thelab.food.targets.TARGETS_PART
import java.time.LocalDate

/** What the page shows. [hour] is when an idea is planned for, or `null` this late in the day. */
private class Shown(val day: DayFood, val hasPlan: Boolean, val hour: Int?, val ideas: List<Idea>)

/** Whether to offer it at all. Without targets there is nothing to land on. */
@Composable
internal fun canFinish(day: DayFood) = isShown(FINISH_PART) && isShown(TARGETS_PART) && day.canBeFinished

/** Meals and snacks with amounts that land on what is left today, each logged or planned with one tap. */
@Composable
internal fun FinishDayScreen(key: FinishDay, navigator: Navigator) {
    val log = rememberFoodLog()
    val now = LocalNow.current
    val today = rememberNow().toLocalDate()
    // The time this page opened, so that the ideas never move under a thumb.
    val opened = remember(today) { now() }
    val planShown = isShown(PLAN_PART)
    var without by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val (shown, failed) = watch(
        "finish-$today-$planShown-${without.sorted()}",
        read = { Triple(dayFood(today), if (planShown) plannedMeals(today) else emptyList(), pantry(opened)) },
    ) { (day, meals, pantry) ->
        val planned = log.upToDate(meals)
        val withPlan = day.copy(food = day.food.withPlanned(planned.flatMap { it.entries }))
        val hour = openHour(today, planned, usualDay(pantry.history.map { it.data }, today), opened).takeIf { planShown && it > opened.hour }
        Shown(withPlan, planned.isNotEmpty(), hour, withPlan.ideas(pantry, opened, without.toSet()))
    }
    LabScreen(
        title = "Finish my day",
        onBack = navigator::back,
        actions = { AskClaudeButton(shown?.takeIf { it.ideas.isNotEmpty() }?.let { askAboutIdeas(it.day, it.ideas, today) }) },
        bottom = { ProblemLine(null) },
    ) {
        if (failed) LabUnreadable()
        if (shown == null) return@LabScreen
        LabCard(title = if (shown.hasPlan) "Left after your plan" else "Left today", icon = LabIcons.eaten) {
            OpenText(shown.day)
            if (shown.day.food.status == DayStatus.MISSING) LabHint("Nothing is logged yet, so this is the whole day.")
            if (shown.day.left().any { it.isLeast }) LabHint("Some food today isn't logged or has numbers missing, so there may be less left.")
        }
        shown.ideas.forEach { idea ->
            key(idea.foods.map { it.foodKey }) {
                IdeaCard(
                    idea,
                    onLeaveOut = { without = ArrayList(without + it.foodKey) },
                    onLog = { log.addNow(idea.foods, Slot().at(now())) { navigator.close(key) } },
                    planText = shown.hour?.let { "Plan for ${hourName(it)}" },
                    onPlan = { log.addNow(idea.foods, Slot(hour = shown.hour, plan = true).at(now()), plan = true) { navigator.close(key) } },
                )
            }
        }
        LabHint(
            when {
                shown.day.targets?.energyCal == null -> "Choose a phase in the Food tab first, so there is a target to land on."
                !shown.day.canBeFinished -> "There aren't enough calories left today for another meal or snack."
                shown.ideas.isNotEmpty() -> "Made from your recipes, your own foods and what you usually eat from this time on."
                without.isNotEmpty() -> "Nothing else fits what's left."
                else -> "None of your foods fits what's left. This gets better as you log more meals and add recipes."
            },
        )
        if (without.isNotEmpty()) LabSecondaryButton("Bring back what I left out", { without = arrayListOf() })
    }
}

/** @param onLog `null` leaves only the button for the plan. */
@Composable
internal fun IdeaCard(
    idea: Idea,
    onLeaveOut: (FoodEntry) -> Unit,
    onLog: (() -> Unit)?,
    planText: String?,
    onPlan: () -> Unit,
    logText: String = "Log now",
    title: String = idea.foods.joinToString(" + ") { it.name },
) {
    val (calories, macros) = idea.after.openText()
    LabCard(title = title) {
        idea.foods.forEach { food ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (idea.foods.size == 1) food.amountText!! else "${food.name}, ${food.amountText}", style = MaterialTheme.typography.bodyLarge)
                    LabHint("${food.nutrients.kcalText()}  ·  ${food.nutrients.macroText()}")
                }
                LabIconButton(R.drawable.ic_clear, "Leave out ${food.name}") { onLeaveOut(food) }
            }
        }
        Text("$calories after this".replaceFirstChar(Char::uppercase), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleMedium)
        if (macros.isNotEmpty()) LabHint(macros)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            if (onLog != null) LabSecondaryButton(logText, onLog, Modifier.weight(1f))
            if (planText != null) LabSecondaryButton(planText, onPlan, Modifier.weight(1f))
        }
    }
}

internal fun DayFood.line() = openText().let { (calories, macros) -> if (macros.isEmpty()) calories else "$calories, $macros" }

/** The page for Claude. */
internal fun askAboutIdeas(day: DayFood, ideas: List<Idea>, today: LocalDate): String {
    return askClaudeText(
        "Ideas from the app to finish my day on ${today.inFull()}. None of this has been eaten yet.",
        "Left of my targets now: ${day.line()}",
        *ideas.flatMapIndexed { i, idea ->
            listOf("", "Idea ${i + 1}:") + idea.foods.map { it.lineIn(it.day) } + "Left after it: ${idea.after.line()}"
        }.toTypedArray(),
    )
}
