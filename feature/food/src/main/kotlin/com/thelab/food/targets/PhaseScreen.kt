package com.thelab.food.targets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.data.ACTIVE_PROGRAM
import com.thelab.core.data.EXPENDITURE_DAY
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.Season
import com.thelab.core.data.TARGETS
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.burned
import com.thelab.core.data.preferences
import com.thelab.core.data.programs
import com.thelab.core.data.season
import com.thelab.core.data.shown
import com.thelab.core.data.shownPace
import com.thelab.core.data.toGrams
import com.thelab.core.data.trendWeight
import com.thelab.core.data.usualPace
import com.thelab.core.isShown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** The Workouts tab. With it hidden, nothing here mentions programs. */
internal const val WORKOUTS_ID = "workouts"

private data class PhaseStart(
    val unit: WeightUnit,
    val current: Goal.Phase?,
    val weightG: Long?,
    val estimateCal: Long?,
    /** The best guess when there is no estimate today, and where it is from. */
    val guessCal: Long?,
    val guessFrom: String,
    /** Every other block, without the one that is being changed. */
    val season: Season,
    /** The planned phase that is being changed. */
    val changing: Goal?,
    /** The program that [changing] switches to. */
    val switchesTo: String?,
    /** Programs to pick from. */
    val programs: List<Program>,
)

private fun Reader.lastBurned(today: LocalDate) = latest(EXPENDITURE_DAY, today)?.data?.takeIf { ChronoUnit.DAYS.between(it.day, today) <= 60 }

/** The calories burned a day when there is no estimate now: the last one, or else what the current targets assume. */
internal fun Reader.guessBurned(today: LocalDate): Long? =
    lastBurned(today)?.energyCal ?: inForce(TARGETS, today)?.data?.everyDay?.energyCal?.let { it - (inForce(GOAL, today)?.data?.weeklyChangeG ?: 0) * CAL_PER_WEEKLY_GRAM }

private fun Reader.phaseStart(today: LocalDate, replaces: LocalDate?): PhaseStart {
    val goal = inForce(GOAL, today)?.data
    val targets = inForce(TARGETS, today)?.data?.everyDay?.energyCal
    val last = lastBurned(today)
    return PhaseStart(
        unit = preferences().weightUnit,
        current = goal?.phase,
        weightG = trendWeight(today),
        estimateCal = burned(today).estimate?.perDayCal,
        guessCal = guessBurned(today),
        guessFrom = when {
            last != null -> "This was the app's estimate on ${last.day.text(today)}."
            targets != null -> "This is what your current targets assume."
            else -> "MacroFactor calls this Expenditure. If you don't know it, 30 to 35 kcal for each kg you weigh (14 to 16 per lb) is a fair first guess for someone who trains."
        } + " The app works out its own number after about three weeks of logging.",
        season = season(today, without = replaces),
        changing = replaces?.let { inForce(GOAL, it) }?.data?.takeIf { it.effectiveFrom == replaces },
        switchesTo = replaces?.let { inForce(ACTIVE_PROGRAM, it) }?.data?.takeIf { it.effectiveFrom == replaces }?.programId,
        programs = programs(today).map { it.data }.filter { !it.archived }.sortedBy { it.name.lowercase() },
    )
}

/**
 * First step of a new phase: which one, when and how fast. The second step is [EditTargetsScreen].
 *
 * @param plan set when it comes from the planner, and then it opens on a later day.
 */
@Composable
internal fun ChoosePhaseScreen(navigator: Navigator, plan: PlanBlock? = null) {
    val today = rememberToday()
    // One that has started meanwhile is history, and can only be followed by another.
    val replaces = plan?.replaces?.let(LocalDate::parse)?.takeIf { it > today }
    val saved = rememberSaved(today, replaces) { phaseStart(today, replaces) }
    val start = saved.value
    if (start == null) LabScreen("Phase", onBack = navigator::back) { if (saved.unreadable) LabUnreadable() }
    else ChoosePhaseForm(start, plan != null, today, navigator)
}

private enum class Field { PACE, GOAL_WEIGHT, BURNED }

@Composable
private fun ChoosePhaseForm(start: PhaseStart, planning: Boolean, today: LocalDate, navigator: Navigator) {
    val unit = start.unit
    val changing = start.changing
    // Opens on the phase that usually comes next.
    val before = if (planning) start.season.ahead.lastOrNull()?.goal?.phase else start.current
    var phase by rememberSaveable { mutableStateOf(changing?.phase ?: if (before == Goal.Phase.BULK) Goal.Phase.CUT else Goal.Phase.BULK) }
    var laterDay by rememberSaveable { mutableStateOf(if (planning) (changing?.effectiveFrom ?: start.season.nextStart()).toString() else null) }
    val startDay = laterDay?.let(LocalDate::parse)
    // By the time a planned phase starts, the weight will be a different one.
    val weightG = if (startDay == null) start.weightG else start.season.expectedOn(startDay)
    var programId by rememberSaveable { mutableStateOf(start.switchesTo.takeIf { id -> start.programs.any { it.programId == id } }) }
    var pickingDay by rememberSaveable { mutableStateOf(false) }
    // A new unit starts both over, because the same digits would mean another weight.
    val pace = rememberNumberEntry(unit.shownPace(changing?.takeIf { it.phase == phase }?.weeklyChangeG ?: usualPace(phase, weightG)).abs(), maxDecimals = 2, maxDigits = 1, key = phase to unit)
    val goalWeight = rememberNumberEntry(changing?.takeIf { it.phase == phase }?.goalWeightG?.let(unit::shown), maxDecimals = 1, maxDigits = 3, key = phase to unit)
    val burned = rememberNumberEntry(start.guessCal?.let { Nutrient.ENERGY.shown(it) }, maxDecimals = 0, maxDigits = 4)
    var message by rememberSaveable { mutableStateOf<String?>(null) }

    val fields = buildList {
        if (start.estimateCal == null) add(Field.BURNED)
        if (phase != Goal.Phase.MAINTAIN) addAll(listOf(Field.PACE, Field.GOAL_WEIGHT))
    }
    var picked by rememberSaveable { mutableStateOf<Field?>(null) }
    val field = picked.takeIf { it in fields } ?: fields.firstOrNull()

    val weeklyChangeG = if (phase == Goal.Phase.MAINTAIN) 0L else pace.value?.let(unit::toGrams)?.let { if (phase == Goal.Phase.CUT) -it else it }
    val goalWeightG = goalWeight.value?.takeIf { phase != Goal.Phase.MAINTAIN && it.signum() > 0 }?.let(unit::toGrams)
    val burnedCal = start.estimateCal ?: burned.value?.let { it.toLong() * 1000 }

    fun problem(): Pair<Field, String>? = when {
        burnedCal == null || (start.estimateCal == null && burnedCal !in 1_000_000L..8_000_000L) -> Field.BURNED to "Type the calories you burn a day, between 1,000 and 8,000."
        weeklyChangeG == null || (weeklyChangeG == 0L && phase != Goal.Phase.MAINTAIN) -> Field.PACE to "Type how much to ${if (phase == Goal.Phase.BULK) "gain" else "lose"} each week."
        // The weight on a later day is only a guess, so it can't rule a goal weight out.
        goalWeightG == null || start.weightG == null || laterDay != null -> null
        phase == Goal.Phase.BULK && goalWeightG <= start.weightG -> Field.GOAL_WEIGHT to "That goal weight is not above your weight now, ${unit.text(start.weightG)}."
        phase == Goal.Phase.CUT && goalWeightG >= start.weightG -> Field.GOAL_WEIGHT to "That goal weight is not below your weight now, ${unit.text(start.weightG)}."
        else -> null
    }

    fun entryOf(field: Field) = when (field) {
        Field.PACE -> pace
        Field.GOAL_WEIGHT -> goalWeight
        Field.BURNED -> burned
    }

    fun next() {
        val following = fields.getOrNull(fields.indexOf(field) + 1)
        val problem = problem()
        when {
            // A number typed wrong is best fixed before moving on from it.
            problem != null && (following == null || problem.first == field) -> {
                message = problem.second
                picked = problem.first
                // Typing again replaces the number that was refused.
                entryOf(problem.first).select()
            }
            following != null -> {
                message = null
                picked = following
            }
            else -> {
                message = null
                navigator.open(EditTargets(NewPhase(phase, laterDay, weeklyChangeG!!, goalWeightG, burnedCal!!, programId, changing?.effectiveFrom?.toString())))
            }
        }
    }

    LabScreen(
        title = if (changing != null) "Change this block" else if (planning) "Plan a block" else "Choose a phase",
        onBack = navigator::back,
        bottom = {
            val entry = field?.let(::entryOf)
            if (entry == null) LabButton("Next", onClick = { next() })
            else LabNumberPad(entry, action = "Next", onAction = { next() })
        },
    ) {
        LabChoice(listOf(Goal.Phase.BULK, Goal.Phase.MAINTAIN, Goal.Phase.CUT), phase, { it.label }, {
            phase = it
            message = null
        })
        LabChoice(listOf(false, true), laterDay != null, { if (it) laterDay?.let { day -> "From ${LocalDate.parse(day).text(today)}" } ?: "Start later" else "Start today" }, { later ->
            if (later) pickingDay = true else laterDay = null
        })
        if (startDay != null) {
            val replaced = start.season.planned.firstOrNull { it.from == startDay }
            listOfNotNull(
                weightG?.let { "You'd weigh about ${unit.text(it)} by then." },
                replaced?.let { "This takes the place of the ${it.goal.phase.noun} planned for that day." },
            ).joinToString(" ").ifEmpty { null }?.let { LabHint(it) }
        }
        message?.let { Message(it) }
        if (start.estimateCal == null) {
            LabNumberField("Calories you burn a day", burned, field == Field.BURNED, { picked = Field.BURNED }, unit = "kcal")
        } else {
            LabHint("You burn about ${kcal(start.estimateCal)} a day.")
        }
        if (phase != Goal.Phase.MAINTAIN) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LabNumberField(if (phase == Goal.Phase.BULK) "Gain a week" else "Lose a week", pace, field == Field.PACE, { picked = Field.PACE }, Modifier.weight(1f), unit = unit.label)
                LabNumberField("Goal (optional)", goalWeight, field == Field.GOAL_WEIGHT, { picked = Field.GOAL_WEIGHT }, Modifier.weight(1f), unit = unit.label)
            }
        }
        val advice = if (field == Field.BURNED) start.guessFrom else paceAdvice(phase, weeklyChangeG, weightG)
        if (!planning) LabHint(advice)
        if (start.programs.isNotEmpty() && isShown(SEASON_PART) && LocalFeatureVisibility.current.isShown(WORKOUTS_ID)) {
            Text("Lifting program", style = MaterialTheme.typography.titleMedium)
            LabChips(listOf(null) + start.programs, listOf(start.programs.firstOrNull { it.programId == programId }), { it?.name ?: "Keep the same" }, { programId = it?.programId }, inOneRow = true)
        }
        // The number pad leaves little room, and a program is easier to miss than advice when planning ahead.
        if (planning) LabHint(advice)
    }

    if (pickingDay) {
        PickDay(laterDay?.let(LocalDate::parse) ?: today.plusWeeks(4), after = today, onDismiss = { pickingDay = false }) {
            laterDay = it.toString()
            pickingDay = false
        }
    }
}

internal fun paceAdvice(phase: Goal.Phase, weeklyChangeG: Long?, weightG: Long?): String {
    if (phase == Goal.Phase.MAINTAIN) return "Eat what you burn. The app keeps adjusting when that changes."
    val perDay = weeklyChangeG?.let { "About ${kcal(kotlin.math.abs(it) * CAL_PER_WEEKLY_GRAM)} a day ${if (phase == Goal.Phase.BULK) "more" else "less"} than you burn. " }.orEmpty()
    val share = if (weeklyChangeG == null || weightG == null) "" else "That's ${percent(weeklyChangeG, weightG)} of your weight a week. "
    val advice = if (phase == Goal.Phase.BULK) "Studies of lifters suggest 0.25 to 0.5%, and faster adds more fat." else "Studies of lifters suggest 0.5 to 1%, and faster costs more muscle."
    return perDay + share + advice
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickDay(start: LocalDate, after: LocalDate, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    fun LocalDate.millis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    fun day(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = start.millis(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = day(utcTimeMillis) > after
            override fun isSelectableYear(year: Int) = year in after.year..after.year + 5
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { onPick(day(it)) } }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state) }
}
