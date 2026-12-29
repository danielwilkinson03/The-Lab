package com.thelab.food.targets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.Block
import com.thelab.core.data.PlannedSwitch
import com.thelab.core.data.Reader
import com.thelab.core.data.Season
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.data.WEIGHT_TREND_DAY
import com.thelab.core.data.WeightTrendDay
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.activeProgram
import com.thelab.core.data.cancelPhase
import com.thelab.core.data.plannedSwitches
import com.thelab.core.data.preferences
import com.thelab.core.data.season
import com.thelab.core.data.shown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.ChartMark
import com.thelab.core.ui.ChartPoint
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChart
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.asName
import com.thelab.core.ui.inFull
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal data class SeasonPage(
    val season: Season,
    val unit: WeightUnit,
    /** What was measured, from [chartFrom] on. */
    val trend: List<WeightTrendDay>,
    val chartFrom: LocalDate,
    /** Targets saved for a planned block, by its first day. */
    val targets: Map<LocalDate, Targets>,
    /** The lifting program followed now. */
    val program: String?,
    /** By the first day of the block that brings it. */
    val switches: Map<LocalDate, PlannedSwitch>,
)

internal fun Reader.seasonPage(today: LocalDate): SeasonPage {
    val season = season(today)
    // At least a month back, so that the way here shows, and at most half a year, so that what's ahead has room.
    val chartFrom = (season.current?.from ?: today).coerceIn(today.minusWeeks(26), today.minusWeeks(4))
    return SeasonPage(
        season = season,
        unit = preferences().weightUnit,
        trend = between(WEIGHT_TREND_DAY, chartFrom, today).map { it.data },
        chartFrom = chartFrom,
        targets = all(TARGETS).map { it.data }.filter { it.effectiveFrom > today }.associateBy { it.effectiveFrom },
        program = activeProgram(today)?.data?.name,
        switches = plannedSwitches(today).associateBy { it.goal.effectiveFrom },
    )
}

/** The way in from the Targets page: what comes next. */
@Composable
internal fun SeasonCard(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { season(today) to preferences().weightUnit }
    LabCard(title = "Bulk and cut plan", icon = LabIcons.season, onClick = { navigator.open(SeasonHome) }) {
        if (saved.unreadable) LabUnreadable()
        val (season, unit) = saved.value ?: return@LabCard
        if (season.planned.isEmpty()) LabHint("See the weight to expect, and plan what comes after this ${season.current?.goal?.phase.noun}.")
        for (block in season.planned) {
            Text(block.title(today), style = MaterialTheme.typography.bodyLarge)
            block.expectedText(unit, today)?.let { LabHint(it) }
        }
    }
}

@Composable
internal fun SeasonScreen(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { seasonPage(today) }
    val page = saved.value
    val save = rememberSave()
    val programsShown = LocalFeatureVisibility.current.isShown(WORKOUTS_ID)
    LabScreen(
        title = "Bulk and cut plan",
        onBack = navigator::back,
        actions = { AskClaudeButton(page?.let { askAbout(it, programsShown) }) },
        bottom = { LabButton("Plan next block", onClick = { navigator.open(PlanBlock()) }, enabled = page != null) },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (page == null) return@LabScreen
        save.message?.let { Message(it) }
        val season = page.season
        if (season.ahead.isEmpty()) LabHint("Plan a bulk, a cut or a time of holding your weight. Each one lasts until the next starts.")
        else ExpectedCard(page)
        for (block in season.ahead) {
            val lines = page.about(block, programsShown)
            LabCard(title = block.title(today)) {
                Text(lines.first(), style = MaterialTheme.typography.titleLarge)
                lines.drop(1).forEach { LabHint(it) }
                if (block.from > today) {
                    Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                        LabSecondaryButton("Change", onClick = { navigator.open(PlanBlock(block.from.toString())) }, enabled = !save.busy, modifier = Modifier.weight(1f))
                        LabSecondaryButton("Drop this plan", onClick = { save { cancelPhase(block.from, LocalDate.now()) } }, enabled = !save.busy, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        if (season.past.isNotEmpty()) {
            LabCard(title = "Before this", icon = LabIcons.history) { season.past.asReversed().forEach { LabHint(it.pastText(page.unit, today)) } }
        }
    }
}

/** The weight so far, and where the plan would take it. */
@Composable
private fun ExpectedCard(page: SeasonPage) {
    val (season, unit) = page
    val today = season.today
    LabCard(title = "Expected weight", icon = LabIcons.chart) {
        if (season.weightG == null) {
            LabHint("Log your weight in the Weight tab to see what to expect.")
            return@LabCard
        }
        val until = season.horizon()
        var picked by remember(page) { mutableStateOf<LocalDate?>(null) }
        LabHint(picked?.let { page.describe(it) } ?: page.outlook(until))
        LabChart(
            dots = emptyList(),
            lines = remember(page) { page.trend.lines(unit) },
            from = page.chartFrom,
            today = today,
            description = "Chart of your weight trend and the weight to expect until ${until.text(today)}. ${page.outlook(until)}",
            picked = picked,
            onPick = { picked = it },
            ahead = remember(page) { season.expected(until, unit) },
            marks = remember(page) { season.ahead.map { ChartMark(maxOf(it.from, page.chartFrom), it.goal.phase.label) } },
        )
        LabHint("The dashed line is your plan's pace, not a promise. ${season.weightAge()}")
    }
}

internal fun WeightUnit.number(grams: Long) = shown(grams).toDouble()

/** The weights to expect from today until [until], as a line that bends where a planned block starts. */
internal fun Season.expected(until: LocalDate, unit: WeightUnit): List<ChartPoint> =
    (listOf(today) + planned.map { it.from }.filter { it < until } + until).mapNotNull { day -> expectedOn(day)?.let { ChartPoint(day, unit.number(it)) } }

/** One line for each run of days that all have a trend. */
internal fun List<WeightTrendDay>.lines(unit: WeightUnit): List<List<ChartPoint>> = buildList<MutableList<ChartPoint>> {
    for (day in this@lines) {
        val point = ChartPoint(day.day, unit.number(day.weightG))
        if (lastOrNull()?.last()?.day == day.day.minusDays(1)) last() += point else add(mutableListOf(point))
    }
}

private fun SeasonPage.describe(day: LocalDate): String {
    if (day > season.today) return "${day.text(season.today)}: about ${unit.text(season.expectedOn(day)!!)} expected"
    val name = day.text(season.today).replaceFirstChar(Char::uppercase)
    return trend.firstOrNull { it.day == day }?.let { "$name: trend ${unit.text(it.weightG)}" } ?: "$name: no trend"
}

internal fun SeasonPage.outlook(until: LocalDate) =
    "Now ${unit.text(season.weightG!!)}. About ${unit.text(season.expectedOn(until)!!)} on ${until.text(season.today)}."

/** Says so when the line starts from an old weight. */
internal fun Season.weightAge(): String {
    val day = weightDay ?: return ""
    return if (ChronoUnit.DAYS.between(day, today) <= 7) "It starts from your weight trend." else "It starts from your last weigh-in, on ${day.text(today)}."
}

/** Such as "Cut, Jun 1 to Aug 31". */
internal fun Block.title(today: LocalDate): String = goal.phase.label + when {
    from > today -> if (until == null) " from ${from.text(today)}" else ", ${from.text(today)} to ${until!!.text(today)}"
    until == null -> ", since ${from.text(today)}"
    else -> ", now until ${until!!.text(today)}"
}

/** What the plan adds or takes, such as "+9.0 lb, to about 189.0 lb". `null` without a weight or an end. */
internal fun Block.expectedText(unit: WeightUnit, today: LocalDate): String? {
    val end = endWeightG ?: return reachesGoalOn?.let { "${unit.text(goal.goalWeightG!!)} by about ${it.text(today)}" }
    return startWeightG?.let { "${unit.changeText(end - it)}, to about ${unit.text(end)}" } ?: "About ${unit.text(end)}"
}

private fun WeightUnit.changeText(grams: Long): String {
    val change = shown(grams)
    val sign = if (change.signum() > 0) "+" else if (change.signum() < 0) "−" else ""
    return "$sign${change.abs().toPlainString()} $label"
}

/** Everything a block's card says, the most important first. */
internal fun SeasonPage.about(block: Block, programsShown: Boolean): List<String> {
    val today = season.today
    val expected = block.expectedText(unit, today)
    val pace = block.goal.paceText(unit).replaceFirstChar(Char::uppercase)
    val weeks = block.until?.let { ChronoUnit.DAYS.between(block.from, it.plusDays(1)) / 7.0 }?.let(Math::round)?.coerceAtLeast(1)
    val switch = switches[block.from]
    return listOfNotNull(
        expected ?: pace,
        listOfNotNull(pace.takeIf { expected != null }, weeks?.let { if (it == 1L) "1 week" else "$it weeks" }).joinToString(", ").ifEmpty { null },
        goalText(block),
        targets[block.from]?.let { "${it.everyDay.text()}${if (it.trainingDay != null || it.restDay != null) " on average" else ""}" },
        when {
            !programsShown -> null
            block === season.current -> program?.let { "Lifting program: $it" }
            switch == null -> null
            switch.program.archived -> "Its lifting program, ${switch.program.name}, was put away. Tap Change to pick another."
            else -> "Lifting program: ${switch.program.name}"
        },
        "No end planned".takeIf { block.until == null && block.reachesGoalOn == null },
    )
}

/** How the goal weight fits in, unless the first line has already said it. */
private fun SeasonPage.goalText(block: Block): String? {
    val goalWeight = unit.text(block.goal.goalWeightG ?: return null)
    val until = block.until
    val day = block.reachesGoalOn
    return when {
        day == null -> "Goal weight $goalWeight"
        until == null -> null
        day <= until.plusDays(1) -> "Goal weight $goalWeight, by about ${day.text(season.today)}"
        else -> "Too short for your goal weight of $goalWeight, which would take until about ${day.text(season.today)}"
    }
}

/** What really happened, such as "Cut, Jan 5 to Mar 2: −6.2 lb, to 171.0 lb". */
internal fun Block.pastText(unit: WeightUnit, today: LocalDate): String {
    val result = when {
        endWeightG == null -> "no weigh-ins around its end"
        startWeightG == null -> "ended at ${unit.text(endWeightG!!)}"
        else -> "${unit.changeText(endWeightG!! - startWeightG!!)}, to ${unit.text(endWeightG!!)}"
    }
    return "${goal.phase.label}, ${from.text(today)} to ${until!!.text(today)}: $result"
}

/** The whole plan for Claude, or `null` while there is none. */
internal fun askAbout(page: SeasonPage, programsShown: Boolean): String? {
    val season = page.season
    if (season.ahead.isEmpty()) return null
    val today = season.today
    return askClaudeText(
        "My bulk and cut plan, as of ${today.inFull()}. The app wrote this, so \"you\" is me. Weights that haven't come yet are estimates.",
        if (season.weightG == null) null else page.outlook(season.horizon()) + " " + season.weightAge(),
        *season.ahead.map { "${it.title(today)}: ${page.about(it, programsShown).joinToString(". ")}".asName(500) }.toTypedArray(),
        *season.past.map { it.pastText(page.unit, today) }.toTypedArray(),
    )
}
