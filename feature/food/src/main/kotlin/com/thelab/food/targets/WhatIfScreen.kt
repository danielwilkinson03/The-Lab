package com.thelab.food.targets

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.thelab.core.Navigator
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.differByDay
import com.thelab.core.data.movedTo
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.ChartMark
import com.thelab.core.ui.ChartPoint
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChart
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSlider
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import java.time.LocalDate

/** Slide the calories, and see where they lead. The slider is at the bottom, so that the hand covers nothing. */
@Composable
internal fun WhatIfScreen(navigator: Navigator) {
    val today = rememberToday()
    // In a list, because there may be nothing to try yet, which isn't the same as not read yet.
    val saved = rememberSaved(today) { listOf(whatIfPage(today)) }
    val page = saved.value?.single()
    var tried by rememberSaveable { mutableStateOf<Long?>(null) }
    val trial = page?.let { remember(it, tried) { it.trying(tried ?: it.nowCal) } }
    val save = rememberSave()
    LabScreen(
        title = "What if I ate more?",
        onBack = navigator::back,
        actions = { AskClaudeButton(trial?.let { askAbout(page, it) }) },
        bottom = if (trial == null) null else {
            {
                LabSlider(trial.energyCal, page.range, STEP_CAL, { tried = it }, label = "Calories a day", say = ::kcal)
                LabButton(
                    page.useText(trial),
                    onClick = { save(onDone = navigator::back) { use(trial, page, LocalDate.now()) } },
                    enabled = trial.energyCal != page.nowCal && !save.busy,
                )
            }
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (saved.value != null && page == null) LabHint("Choose a phase on the Targets page first. Then you can try other calories here.")
        if (trial == null) return@LabScreen
        save.message?.let { Message(it) }
        val targets = page.targets.movedTo(trial.energyCal, today)
        LabCard(title = if (targets.differByDay) "On average, eat" else "Every day, eat", icon = LabIcons.target) {
            Text(kcal(trial.energyCal), style = MaterialTheme.typography.displaySmall)
            Text(page.outcome(trial), style = MaterialTheme.typography.titleLarge)
            LabHint(page.paceLine(trial))
            LabHint(page.comparison(trial))
        }
        ChartCard(page, trial)
        if (trial.energyCal != page.nowCal) {
            LabCard(title = "If you use it") {
                if (targets.everyDay.macros().isNotEmpty()) Text(targets.everyDay.macros(), style = MaterialTheme.typography.bodyLarge)
                if (targets.differByDay) targets.extras().forEach { LabHint(it) }
                LabHint(page.effect(trial))
                if (page.onHold) LabHint(CALORIES_ON_HOLD)
            }
        }
        LabHint("${page.burnedText()} ${paceAdvice(trial.goal.phase, trial.goal.weeklyChangeG, page.season.weightG)}")
    }
}

@Composable
private fun ChartCard(page: WhatIfPage, trial: Trial) {
    val unit = page.unit
    val today = page.today
    LabCard(title = "Expected weight", icon = LabIcons.chart) {
        if (page.season.weightG == null) {
            LabHint("Log your weight in the Weight tab to see where this leads.")
            return@LabCard
        }
        val until = page.until
        var picked by remember(page) { mutableStateOf<LocalDate?>(null) }
        // Always there, so that the chart stays where it is.
        LabHint(
            picked?.let { day ->
                if (day < today) page.trend.firstOrNull { it.day == day }?.let { "${day.text(today)}: trend ${unit.text(it.weightG)}" } ?: "${day.text(today)}: no trend"
                else "${day.text(today).replaceFirstChar(Char::uppercase)}: about ${unit.text(trial.season.expectedOn(day)!!)}"
            } ?: "Dashed is what you're trying, thin is your calories now.",
        )
        LabChart(
            dots = emptyList(),
            lines = remember(page) { page.trend.lines(unit) },
            from = today.minusWeeks(4),
            today = today,
            description = "Chart of your weight trend and the weight to expect until ${until.text(today)}. ${page.outcome(trial)}.",
            picked = picked,
            onPick = { picked = it },
            goal = page.goal.goalWeightG?.let(unit::number),
            ahead = remember(trial) { trial.season.expected(until, unit) },
            marks = remember(page) { page.season.planned.filter { it.from < until }.map { ChartMark(it.from, it.goal.phase.label) } },
            beside = remember(page) { page.trying(page.nowCal).season.expected(until, unit) },
            arrival = trial.arrival(until, unit),
            fits = remember(page) { page.room() },
        )
        LabHint("$NOT_A_PROMISE ${page.season.weightAge()}")
    }
}

/** Where the line meets the goal weight, if that is on the chart and before the next block. */
private fun Trial.arrival(until: LocalDate, unit: WeightUnit): ChartPoint? {
    val day = season.current?.reachesGoalOn?.takeIf { it <= minOf(until, season.planned.firstOrNull()?.from ?: until) } ?: return null
    return ChartPoint(day, unit.number(goal.goalWeightG!!))
}
