package com.thelab.workouts.history

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.Best
import com.thelab.core.data.BestSet
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.EaseBack
import com.thelab.core.data.GoalProgress
import com.thelab.core.data.LiftGoal
import com.thelab.core.data.LiftSession
import com.thelab.core.data.LighterWeek
import com.thelab.core.data.Outlook
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.bestAtEachWeight
import com.thelab.core.data.liftSessions
import com.thelab.core.data.easeBacks
import com.thelab.core.data.lighterWeeks
import com.thelab.core.data.preferences
import com.thelab.core.data.progress
import com.thelab.core.data.records
import com.thelab.core.data.shown
import com.thelab.core.isShown
import com.thelab.core.ui.ChartPoint
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChart
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.core.ui.textWithin
import com.thelab.workouts.PastWorkout
import com.thelab.workouts.clubs.CLUBS_PART
import com.thelab.workouts.clubs.ClubCard
import com.thelab.workouts.clubs.PlateClubs
import com.thelab.workouts.clubs.Standing
import com.thelab.workouts.clubs.standingWith
import com.thelab.workouts.goals.GoalCard
import com.thelab.workouts.goals.goalsShown
import com.thelab.workouts.session.loadText
import com.thelab.workouts.session.text
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

private data class Lift(val unit: WeightUnit, val sessions: List<LiftSession>, val goal: LiftGoal?, val lighter: List<LighterWeek>, val easeBacks: List<EaseBack>, val club: Standing?)

private const val FEW = 5

/** Past sets and records of one exercise, for the bottom of its page. */
@Composable
internal fun ExerciseHistory(exerciseId: String, tracking: Tracking, navigator: Navigator) {
    val today = rememberToday()
    val maxShown = isShown(ESTIMATED_MAX_PART)
    val clubShown = isShown(CLUBS_PART)
    val saved = rememberSaved(exerciseId, maxShown, clubShown) { Lift(preferences().weightUnit, liftSessions(exerciseId), get(EXERCISE_SETTINGS, exerciseId)?.data?.goal, lighterWeeks(), easeBacks(), if (clubShown) standingWith(exerciseId, maxShown) else null) }
    if (saved.unreadable) LabUnreadable()
    val (unit, sessions, savedGoal) = saved.value ?: return
    // Without weight there is no estimated max to compare a goal with.
    val goalsShown = goalsShown() && tracking == Tracking.WEIGHT_REPS
    val progress = remember(sessions, savedGoal, today, goalsShown) { savedGoal?.takeIf { goalsShown }?.let { sessions.progress(it, today, saved.value?.lighter.orEmpty(), saved.value?.easeBacks.orEmpty()) } }
    if (goalsShown) GoalCard(exerciseId, progress, unit, today, navigator)
    if (sessions.isEmpty()) {
        LabCard(title = "History", icon = LabIcons.history) { LabHint("Your sets and records show up here after a finished workout.") }
        return
    }
    val records = remember(sessions, maxShown) { sessions.records().filter { maxShown || it.best != Best.ESTIMATED_MAX } }
    if (records.isNotEmpty()) LabCard(title = "Records", icon = LabIcons.record) { RecordLines(records, unit, today) }
    saved.value?.club?.let { ClubCard(it, today, "Plate club: ${it.lift.label}", onClick = { navigator.open(PlateClubs) }) }
    records.firstOrNull()?.let { ChartCard(it, sessions, unit, today, progress.takeIf { _ -> it.best == Best.ESTIMATED_MAX }) }
    val bests = remember(sessions) { sessions.bestAtEachWeight() }
    // One line would only repeat the heaviest set above.
    if (bests.size > 1) BestSetsCard(bests, unit, today)
    SessionsCard(sessions, unit, today, navigator)
}

private enum class Range(val label: String, val days: Long?) {
    QUARTER("3M", 91), YEAR("1Y", 365), ALL("All", null)
}

/**
 * The best set of each workout, by whatever this exercise is measured in first.
 *
 * @param above what comes before the chart, when more than one exercise can be chosen.
 */
@Composable
internal fun ChartCard(record: BestSet, sessions: List<LiftSession>, unit: WeightUnit, today: LocalDate, goal: GoalProgress?, above: @Composable () -> Unit = {}) {
    val best = record.best
    // The best of each day, oldest first. A workout can be dated ahead of a phone that changed time zone.
    val tops = remember(sessions, best, today) {
        sessions.mapNotNull { it.top(best) }.filter { it.day <= today }.groupBy { it.day }.toSortedMap().values.map { day -> day.maxBy { it.value } }
    }
    if (tops.isEmpty()) return
    var range by rememberSaveable { mutableStateOf(Range.QUARTER) }
    var picked by remember(range, best) { mutableStateOf<LocalDate?>(null) }
    val from = range.days?.let { today.minusDays(it - 1) } ?: minOf(tops.first().day, today.minusDays(6))
    val inRange = tops.filter { it.day >= from }
    LabCard(title = "${record.label()} over time", icon = LabIcons.chart) {
        above()
        val top = inRange.firstOrNull { it.day == picked }
        val easier = remember(sessions) { sessions.filter { it.workout.easier }.map { it.workoutId }.toSet() }
        val aside = if (inRange.any { it.workoutId in easier }) " Days you made easier are off the line." else ""
        LabHint(
            when {
                inRange.isEmpty() -> "Not done in this time."
                top == null -> "Best set of each workout${best.unitText(unit)}. Touch a dot to read it.$aside"
                best == Best.ESTIMATED_MAX -> "${top.day.text(today)}: ${top.valueText(unit)}, from ${top.set.text(top.tracking, unit)}"
                else -> "${top.day.text(today)}: ${top.set.text(top.tracking, unit)}"
            },
        )
        if (inRange.isNotEmpty()) {
            val points = remember(inRange, unit) { inRange.map { ChartPoint(it.day, it.number(unit)) } }
            // At most as far ahead as it looks back, so that a far goal doesn't squeeze the past together.
            val farthest = today.plusDays(ChronoUnit.DAYS.between(from, today))
            val ahead = remember(goal, unit, farthest) { goal?.pace(farthest).orEmpty().map { (day, grams) -> ChartPoint(day, unit.shown(grams).toDouble()) } }
            LabChart(
                dots = points,
                lines = listOf(points.filterIndexed { i, _ -> inRange[i].workoutId !in easier }),
                from = from,
                today = today,
                description = "Chart of ${points.size} days, from ${from.textWithin(today)} to today" + goal?.let { ", with your goal of ${unit.loadText(it.goal.weightG, bodyweight = false)}" }.orEmpty(),
                picked = top?.day,
                onPick = { day -> picked = inRange.minBy { abs(ChronoUnit.DAYS.between(it.day, day)) }.day },
                goal = goal?.let { unit.shown(it.goal.weightG).toDouble() },
                ahead = ahead,
            )
        }
        LabChoice(Range.entries, range, { it.label }, { range = it }, Modifier.padding(top = 8.dp))
    }
}

/** Where the pace of the last weeks leads, up to the goal or to [farthest]. Empty when there is no forecast. */
private fun GoalProgress.pace(farthest: LocalDate): List<Pair<LocalDate, Long>> {
    val (day, paceDay, paceG) = outlook as? Outlook.Expected ?: return emptyList()
    val end = minOf(day, farthest)
    val share = ChronoUnit.DAYS.between(paceDay, end).toDouble() / ChronoUnit.DAYS.between(paceDay, day)
    return listOf(paceDay to paceG.toLong(), end to (paceG + (goal.weightG - paceG) * share).toLong())
}

/** The unit of [number], for the text above the chart. */
private fun Best.unitText(unit: WeightUnit) = when (this) {
    Best.ESTIMATED_MAX, Best.WEIGHT -> ", in ${unit.name.lowercase()}"
    Best.REPS -> ""
    Best.TIME -> ", in seconds"
    Best.DISTANCE -> if (unit == WeightUnit.KG) ", in meters" else ", in feet"
}

private fun BestSet.number(unit: WeightUnit): Double = when (best) {
    Best.ESTIMATED_MAX, Best.WEIGHT -> unit.shown(value).toDouble()
    Best.REPS, Best.TIME -> value.toDouble()
    Best.DISTANCE -> value / if (unit == WeightUnit.KG) 100.0 else 30.48
}

@Composable
private fun BestSetsCard(bests: List<BestSet>, unit: WeightUnit, today: LocalDate) {
    var all by rememberSaveable { mutableStateOf(false) }
    LabCard(title = "Most reps at each weight", icon = LabIcons.bars) {
        for (best in if (all) bests else bests.take(FEW)) Line(best.valueText(unit), "× ${best.set.reps}", hint = best.day.text(today))
        if (!all && bests.size > FEW) LabSecondaryButton("Show lighter weights", onClick = { all = true })
    }
}

@Composable
private fun SessionsCard(sessions: List<LiftSession>, unit: WeightUnit, today: LocalDate, navigator: Navigator) {
    var shown by rememberSaveable { mutableIntStateOf(FEW) }
    LabCard(title = "Past sets", icon = LabIcons.history) {
        // Warm-ups are left out to keep this short. Each workout has them.
        sessions.take(shown).forEachIndexed { i, session ->
            if (i > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Line(session.workout.day.text(today), hint = session.workout.name, onClick = { navigator.open(PastWorkout(session.workoutId)) }) {
                Text("Open", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            val sets = session.sets.filter { (_, set) -> set.type != SetType.WARM_UP }
            if (sets.isEmpty()) LabHint("Only warm-ups")
            for ((exercise, done) in sets.groupBy({ it.first }, { it.second })) SetLines(exercise, done, unit)
        }
        if (sessions.size > shown) LabSecondaryButton("Show earlier sets", onClick = { shown += 4 * FEW })
    }
}
