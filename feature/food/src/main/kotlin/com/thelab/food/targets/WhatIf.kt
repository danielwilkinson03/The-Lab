package com.thelab.food.targets

import com.thelab.core.data.Editor
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.LEAST_CAL
import com.thelab.core.data.Reader
import com.thelab.core.data.Season
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.data.WEIGHT_TREND_DAY
import com.thelab.core.data.WeightTrendDay
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.burned
import com.thelab.core.data.isReached
import com.thelab.core.data.lifePause
import com.thelab.core.data.movedTo
import com.thelab.core.data.preferences
import com.thelab.core.data.season
import com.thelab.core.data.startPhase
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToLong

/*
 * "What if I ate more?": what other calories would do to the weight, by the same sums as the weekly update and the
 * planner. Trying saves nothing. Using them sets the pace that goes with them too, or the next weekly update would
 * take the calories back to where the old pace has them.
 */

/** The slider goes by this much. */
internal const val STEP_CAL = 50_000L

/** How far from the calories burned the slider goes. A cut is usually further off than a bulk. */
private const val LESS_CAL = 1_000_000L
private const val MORE_CAL = 750_000L

/** The chart always has room for this much less and more, so that its scale rarely moves. */
private const val ROOM_CAL = 400_000L

internal data class WhatIfPage(
    val goal: Goal,
    /** The targets now. */
    val targets: Targets,
    val season: Season,
    val unit: WeightUnit,
    val burnedCal: Long,
    /** False while the app still learns, and [burnedCal] is only a guess. */
    val learned: Boolean,
    val onHold: Boolean,
    /** What was measured lately. */
    val trend: List<WeightTrendDay>,
) {
    val today: LocalDate get() = season.today
    val nowCal: Long get() = targets.everyDay.energyCal!!

    /** Half a year, which is about how long a bulk takes. */
    val until: LocalDate get() = today.plusWeeks(26)

    /** From the least to the most that can be tried. What is eaten now is always inside, unless it is below what the app suggests. */
    val range: LongRange get() = maxOf(LEAST_CAL, minOf(burnedCal - LESS_CAL, nowCal))..maxOf(burnedCal + MORE_CAL, nowCal, LEAST_CAL + STEP_CAL)
}

/** `null` before there is a phase with a number of calories, or when nothing says what is burned. */
internal fun Reader.whatIfPage(today: LocalDate): WhatIfPage? {
    val goal = inForce(GOAL, today)?.data ?: return null
    val targets = inForce(TARGETS, today)?.data?.takeIf { it.everyDay.energyCal != null } ?: return null
    val estimate = burned(today).estimate?.perDayCal
    return WhatIfPage(
        goal = goal,
        targets = targets,
        season = season(today),
        unit = preferences().weightUnit,
        burnedCal = estimate ?: guessBurned(today) ?: return null,
        learned = estimate != null,
        onHold = lifePause() != null,
        trend = between(WEIGHT_TREND_DAY, today.minusWeeks(4), today).map { it.data },
    )
}

/** What [energyCal] a day would come to. [season] has [goal] in place of the current one. */
internal data class Trial(val energyCal: Long, val goal: Goal, val season: Season)

internal fun WhatIfPage.trying(energyCal: Long): Trial {
    val difference = energyCal - burnedCal
    // The slider can stop up to half a step away from what is burned, and that is as good as the same.
    val pace = if (abs(difference) <= STEP_CAL / 2) 0L else (difference / CAL_PER_WEEKLY_GRAM.toDouble()).roundToLong()
    val phase = if (pace > 0) Goal.Phase.BULK else if (pace < 0) Goal.Phase.CUT else Goal.Phase.MAINTAIN
    // A goal weight that lies the other way is no longer a goal.
    val goalWeightG = goal.goalWeightG?.takeIf { wanted ->
        val weightG = season.weightG
        if (weightG == null) phase == goal.phase else phase == goal.phase || pace != 0L && wanted != weightG && (wanted > weightG) == (pace > 0)
    }
    val new = Goal(today, phase, pace, goalWeightG)
    return Trial(energyCal, new, season.trying(new))
}

/** The one line that the page is about. */
internal fun WhatIfPage.outcome(trial: Trial): String {
    val weightG = season.weightG ?: return trial.goal.paceText(unit).replaceFirstChar(Char::uppercase)
    val block = trial.season.current!!
    val next = trial.season.planned.firstOrNull()
    val pace = trial.goal.weeklyChangeG!!
    val day = block.reachesGoalOn
    val goalText = goal.goalWeightG?.let(unit::text)
    return when {
        day != null && next != null && day > next.from -> "Your ${next.goal.phase.noun} on ${next.from.text(today)} comes before $goalText"
        day != null && day > today.plusYears(3) -> "$goalText is years away at this pace"
        day != null -> "$goalText by about ${day.text(today)}"
        goalText != null && trial.goal.isReached(weightG) -> "You're at your goal of $goalText"
        pace == 0L -> "You'd stay at about ${unit.text(weightG)}"
        goalText != null -> "Away from your goal of $goalText"
        else -> (next?.from?.takeIf { it < until } ?: until).let { end -> "About ${unit.text(trial.season.expectedOn(end)!!)} by ${end.text(today)}" }
    }
}

/** Such as "Gain 0.75 lb a week. That's fast, and adds more fat.", by the limits that [paceAdvice] explains. */
internal fun WhatIfPage.paceLine(trial: Trial): String {
    val pace = trial.goal.weeklyChangeG!!
    val weightG = season.weightG ?: Long.MAX_VALUE / 1000
    val warning = if (pace * 1000 > weightG * 5) " That's fast, and adds more fat." else if (-pace * 1000 > weightG * 10) " That's fast, and costs more muscle." else ""
    return trial.goal.paceText(unit).replaceFirstChar(Char::uppercase) + "." + warning
}

/** How that differs from the calories now. Always one line, so that nothing below it moves while sliding. */
internal fun WhatIfPage.comparison(trial: Trial): String {
    if (trial.energyCal == nowCal) return "These are your calories now."
    val new = trial.season.current?.reachesGoalOn
    val old = trying(nowCal).season.current?.reachesGoalOn
    val end = trial.season.planned.firstOrNull()?.from
    if (new == null || end != null && new > end) return "With your ${kcal(nowCal)} now: ${outcome(trying(nowCal)).replaceFirstChar(Char::lowercase)}."
    if (old == null) return "Your ${kcal(nowCal)} now wouldn't get you there."
    val days = ChronoUnit.DAYS.between(new, old)
    val size = abs(days).let { if (it < 14) (if (it == 1L) "1 day" else "$it days") else "${(it / 7.0).roundToLong()} weeks" }
    return when {
        days == 0L -> "The same day as with your ${kcal(nowCal)} now."
        days > 0 -> "$size sooner than with your ${kcal(nowCal)} now."
        else -> "$size later than with your ${kcal(nowCal)} now."
    }
}

/** What using it would change, besides the calories. */
internal fun WhatIfPage.effect(trial: Trial): String = listOfNotNull(
    if (trial.goal.phase == goal.phase) "Using this sets your pace to ${trial.goal.paceText(unit)} from today."
    else "Using this ends your ${goal.phase.noun}, and from today you'd ${trial.goal.paceText(unit)}.",
    goal.goalWeightG?.takeIf { trial.goal.goalWeightG == null }?.let { "Your goal weight of ${unit.text(it)} would be dropped." },
    "The weekly update then keeps that pace.",
).joinToString(" ")

/** Such as "Use 2,900 kcal from today", or "Start a cut at 2,300 kcal". */
internal fun WhatIfPage.useText(trial: Trial): String = when {
    trial.energyCal == nowCal || trial.goal.phase == goal.phase -> "Use ${kcal(trial.energyCal)} from today"
    trial.goal.phase == Goal.Phase.MAINTAIN -> "Hold my weight at ${kcal(trial.energyCal)}"
    else -> "Start a ${trial.goal.phase.noun} at ${kcal(trial.energyCal)}"
}

internal fun WhatIfPage.room(): List<Double> =
    listOf(-ROOM_CAL, ROOM_CAL).flatMap { trying(burnedCal + it).season.expected(until, unit) }.map { it.value }

internal fun WhatIfPage.burnedText() =
    if (learned) "You burn about ${kcal(burnedCal)} a day." else "The app is still learning what you burn, and takes ${kcal(burnedCal)} a day for now."

internal const val NOT_A_PROMISE = "Real weight won't follow a straight line, and what you burn moves along with it."

/** Saves [trial] from [day] on. Does nothing if the phase or the targets have changed since [page] was read. */
internal fun Editor.use(trial: Trial, page: WhatIfPage, day: LocalDate) {
    if (inForce(GOAL, day)?.data != page.goal || inForce(TARGETS, day)?.data != page.targets) return
    startPhase(trial.goal.copy(effectiveFrom = day), page.targets.movedTo(trial.energyCal, day), day)
}

/** What the page shows, for Claude. */
internal fun askAbout(page: WhatIfPage, trial: Trial): String = askClaudeText(
    "I'm trying out other calories, as of ${page.today.inFull()}. Nothing is changed yet. The app wrote this, so \"you\" is me.",
    page.season.weightG?.let { "Now ${page.unit.text(it)}. ${page.season.weightAge()}" },
    "Now: ${page.goal.phase.label}, ${page.goal.paceText(page.unit)}, ${page.targets.everyDay.text()}",
    page.goal.goalWeightG?.let { "Goal weight ${page.unit.text(it)}" },
    page.burnedText(),
    "Trying: ${page.targets.movedTo(trial.energyCal, page.today).everyDay.text()}, to ${trial.goal.paceText(page.unit)}",
    "${page.outcome(trial)}. ${page.comparison(trial)}",
    paceAdvice(trial.goal.phase, trial.goal.weeklyChangeG, page.season.weightG),
    *trial.season.planned.map { "Planned: ${it.title(page.today)}, ${it.goal.paceText(page.unit)}" }.toTypedArray(),
    if (page.onHold) CALORIES_ON_HOLD else null,
)
