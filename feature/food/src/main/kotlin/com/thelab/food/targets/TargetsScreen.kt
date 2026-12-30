package com.thelab.food.targets

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.BurnedCheck
import com.thelab.core.data.DayTargets
import com.thelab.core.data.DayType
import com.thelab.core.data.Editor
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.LabStore
import com.thelab.core.data.LoggedWeek
import com.thelab.core.data.LowDay
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PastChange
import com.thelab.core.data.Preferences
import com.thelab.core.data.Reader
import com.thelab.core.data.ShiftedWeek
import com.thelab.core.data.TARGETS
import com.thelab.core.data.TargetCheck
import com.thelab.core.data.Targets
import com.thelab.core.data.WEEKLY_TARGETS
import com.thelab.core.data.WEIGHT_TREND_DAY
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.burned
import com.thelab.core.data.cancelPhase
import com.thelab.core.data.checkTargets
import com.thelab.core.data.dayTargets
import com.thelab.core.data.differByDay
import com.thelab.core.data.doWhenAsked
import com.thelab.core.data.lowDays
import com.thelab.core.data.preferences
import com.thelab.core.data.trendWeight
import com.thelab.core.data.undoAutomatic
import com.thelab.core.data.updatedByItself
import com.thelab.core.data.weekStart
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlinx.coroutines.launch

internal data class TargetsPage(
    val preferences: Preferences,
    val goal: Goal?,
    val targets: Targets?,
    /** Those of [targets] that apply today. */
    val now: DayTargets?,
    /** Phases that haven't started, with their own targets. */
    val planned: List<Pair<Goal, Targets?>>,
    val weightG: Long?,
    /** The last day that [weightG] rests on, which can be long ago. */
    val weightDay: LocalDate?,
    val check: TargetCheck,
    /** This week's update, when the app applied it by itself. */
    val updated: PastChange?,
    /** Those that the update waits for. */
    val lowDays: List<LowDay>,
    val burned: BurnedCheck,
    /** This week and the next, with any big day in them. */
    val weeks: List<ShiftedWeek>,
)

internal fun Reader.targetsPage(today: LocalDate): TargetsPage {
    val preferences = preferences()
    val week = today.weekStart(preferences.weekStartsOn)
    val check = checkTargets(today, preferences.weekStartsOn)
    return TargetsPage(
        preferences = preferences,
        goal = inForce(GOAL, today)?.data,
        targets = inForce(TARGETS, today)?.data,
        now = dayTargets(today),
        planned = all(GOAL).map { it.data }.filter { it.effectiveFrom > today }
            .map { goal -> goal to inForce(TARGETS, goal.effectiveFrom)?.data?.takeIf { it.effectiveFrom == goal.effectiveFrom } },
        weightG = trendWeight(today),
        weightDay = latest(WEIGHT_TREND_DAY, today)?.data?.day ?: latest(WEIGH_IN, today)?.data?.day,
        check = check,
        lowDays = if ((check as? TargetCheck.Update)?.waits == TargetCheck.Waits.LOW_DAYS) lowDays(week.minusDays(7), week.minusDays(1), today) else emptyList(),
        updated = updatedByItself(today, preferences.weekStartsOn),
        burned = burned(today),
        weeks = bigDayWeeks(today),
    )
}

/** The way in from the Food tab: the phase and what to eat today. */
@Composable
fun TargetsCard(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { targetsPage(today) }
    val page = saved.value
    LabCard(title = page?.goal?.phase?.label ?: "Targets", icon = LabIcons.target, onClick = { navigator.open(TargetsHome) }) {
        if (saved.unreadable) LabUnreadable()
        if (page == null) return@LabCard
        if (page.now == null) {
            LabHint("Choose a bulk, a cut or neither, and get daily calories and macros.")
        } else {
            page.now.notes(isToday = true).forEach { LabHint(it) }
            TargetNumbers(page.now.nutrients)
        }
        (page.check as? TargetCheck.Update)?.waits?.let { Text(if (it == TargetCheck.Waits.LOW_DAYS) "This week's update has a question for you." else "This week's update is ready.", style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
internal fun TargetsScreen(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { targetsPage(today) }
    val page = saved.value
    val save = rememberSave()
    LabScreen(
        title = "Targets",
        onBack = navigator::back,
        actions = { AskClaudeButton(page?.let { askAbout(it, today) }) },
        bottom = {
            LabButton(if (page?.goal == null) "Choose a phase" else "Change phase", onClick = { navigator.open(ChoosePhase) }, enabled = page != null)
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (page == null) return@LabScreen
        save.message?.let { Message(it) }
        if (page.goal == null) {
            LabCard(title = "Start with a phase", icon = LabIcons.goal) {
                LabHint("Gain, lose or hold your weight, at a pace you choose. You can switch any day, and past days keep the targets they had.")
            }
        } else {
            PhaseCard(page.goal, page.weightG, page.preferences, today)
            if (isShown(SEASON_PART)) SeasonCard(navigator)
        }
        LowDaysCard(page.lowDays, today, navigator)
        CheckCard(page, today, save)
        if (page.targets != null) TodaysTargetsCard(page.targets, page.now, today, save, navigator)
        if (page.goal != null && page.targets?.everyDay?.energyCal != null && isShown(WHAT_IF_PART)) {
            LabCard(title = "What if I ate more?", icon = LabIcons.question, onClick = { navigator.open(WhatIf) }) {
                LabHint("Or less. Slide your calories and see when you'd reach your goal.")
            }
        }
        if (page.now?.nutrients?.energyCal != null && isShown(BIG_DAY_PART)) BigDayCard(page.weeks, today, navigator)
        BurnedCard(page.burned, page.preferences, today)
        // The planner shows these too, with more about each.
        if (page.goal == null || !isShown(SEASON_PART)) for ((goal, targets) in page.planned) {
            LabCard(title = "${goal.phase.label} from ${goal.effectiveFrom.text(today)}") {
                LabHint("Planned: ${goal.paceText(page.preferences.weightUnit)}")
                if (targets != null) {
                    TargetNumbers(targets.everyDay)
                    if (targets.differByDay) targets.extras().forEach { LabHint(it) }
                }
                LabSecondaryButton("Drop this plan", onClick = { save { cancelPhase(goal.effectiveFrom, LocalDate.now()) } }, enabled = !save.busy, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun PhaseCard(goal: Goal, weightG: Long?, preferences: Preferences, today: LocalDate) {
    val unit = preferences.weightUnit
    LabCard(title = goal.phase.label, icon = LabIcons.goal) {
        Text(goal.paceText(unit).replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.titleLarge)
        LabHint("Since ${goal.effectiveFrom.text(today)}")
        goal.goalWeightText(weightG, unit)?.let { LabHint(it) }
    }
}

/** Applies the weekly update after a yes. */
internal fun Editor.use(check: TargetCheck.Update, now: OffsetDateTime) {
    doWhenAsked(WEEKLY_TARGETS, check.title(), check.reason(), now) {
        // A second tap, or a change made elsewhere since, must not save it again. And the day is asked again, in case
        // midnight has passed since the screen opened.
        val day = now.toLocalDate()
        if (inForce(TARGETS, day)?.data == check.old) addVersion(TARGETS, check.new.copy(effectiveFrom = day))
    }
}

/** The weekly look at whether the targets still fit. */
@Composable
private fun CheckCard(page: TargetsPage, today: LocalDate, save: Save) {
    when (val check = page.check) {
        TargetCheck.NotSetUp, TargetCheck.Off -> Unit
        is TargetCheck.Update -> LabCard(title = "This week's update", icon = LabIcons.automatic) {
            val old = check.old.everyDay
            val new = check.new.everyDay
            Text("${kcal(new.energyCal!!)} ${if (check.new.differByDay) "on average" else "a day"}", style = MaterialTheme.typography.headlineMedium)
            LabHint("Now ${kcal(old.energyCal!!)}")
            if (new.macros().isNotEmpty()) Text(new.macros(), style = MaterialTheme.typography.bodyLarge)
            if (check.new.differByDay) check.new.extras().forEach { LabHint(it) }
            LabHint(check.reason())
            check.waits?.text()?.let { LabHint(it) }
            LabSecondaryButton(
                "Use from today",
                onClick = {
                    save { use(check, OffsetDateTime.now()) }
                },
                enabled = !save.busy,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        TargetCheck.OnHold -> LabCard(title = "This week's update", icon = LabIcons.automatic) { LabHint(ON_HOLD) }
        is TargetCheck.OnTrack -> LabCard(title = "This week's update", icon = LabIcons.automatic) { LabHint(ON_TRACK) }
        is TargetCheck.TooLittleData -> LabCard(title = "This week's update", icon = LabIcons.automatic) {
            LabHint(TOO_LITTLE_DATA)
        }
        is TargetCheck.Later -> if (page.updated == null) {
            LabCard(title = "Next update", icon = LabIcons.automatic) { LabHint("Your targets were set this week. The next look is on ${check.next.text(today)}.") }
        } else {
            LabCard(title = "This week's update") {
                val change = page.updated
                Text(change.data.title, style = MaterialTheme.typography.titleMedium)
                LabHint(change.data.why)
                LabHint("Updated by itself ${if (change.data.day == today) "today" else "on ${change.data.day.text(today)}"}. The next look is on ${check.next.text(today)}.")
                LabSecondaryButton("Undo", onClick = { save { undoAutomatic(change.id, OffsetDateTime.now()) } }, enabled = !save.busy, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun TodaysTargetsCard(targets: Targets, now: DayTargets?, today: LocalDate, save: Save, navigator: Navigator) {
    LabCard(title = "Daily targets", icon = LabIcons.target) {
        now?.notes(isToday = true)?.forEach { LabHint(it) }
        TargetNumbers(now?.nutrients ?: targets.everyDay)
        if (now?.type == DayType.ON_HOLD) LabHint("Once you're back: ${targets.everyDay.text()}")
        targets.extras().forEach { LabHint(it) }
        LabHint("Since ${targets.effectiveFrom.text(today)}")
        val daysShown = isShown(DAY_TARGETS_PART)
        LabSecondaryButton(
            "Change by hand",
            onClick = { navigator.open(if (targets.differByDay && daysShown) EditDayTargets else EditTargets()) },
            modifier = Modifier.padding(top = 8.dp),
            icon = LabIcons.edit,
        )
        if (!targets.differByDay && daysShown) LabSecondaryButton("Set training and rest days", onClick = { navigator.open(EditDayTargets) }, icon = LabIcons.lift)
        if (targets.differByDay) {
            LabSecondaryButton(
                "Use ${targets.everyDay.energyCal?.let(::kcal) ?: "the same"} every day",
                onClick = {
                    save {
                        val day = LocalDate.now()
                        if (inForce(TARGETS, day)?.data == targets) addVersion(TARGETS, targets.copy(effectiveFrom = day, trainingDay = null, restDay = null))
                    }
                },
                enabled = !save.busy,
            )
        }
    }
}

@Composable
private fun TargetNumbers(targets: Nutrients) {
    targets.energyCal?.let { Text(kcal(it), style = MaterialTheme.typography.headlineMedium) }
    if (targets.macros().isNotEmpty()) Text(targets.macros(), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun BurnedCard(check: BurnedCheck, preferences: Preferences, today: LocalDate) {
    LabCard(title = "Calories burned", icon = LabIcons.burned) {
        val estimate = check.estimate
        val needs = "Each week needs food on ${LoggedWeek.FOOD_DAYS_NEEDED} days and ${LoggedWeek.WEIGH_IN_DAYS_NEEDED} weigh-ins."
        if (estimate != null) {
            Text(estimate.text(), style = MaterialTheme.typography.titleLarge)
            estimate.explained(preferences.weightUnit).forEach { LabHint(it) }
        } else if (check.weeks.none { it.foodDays > 0 }) {
            LabHint("Worked out from what you eat and how your weight moves. It takes about three weeks to learn. $needs")
            return@LabCard
        } else {
            Text("Not enough data yet", style = MaterialTheme.typography.titleLarge)
            LabHint("It takes the last week and at least two of the three before it. $needs")
        }
        val flagged = check.weeks.filter { !it.isEnough }
        if (flagged.isNotEmpty()) Text("Weeks with too little data", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        flagged.forEach { LabHint(it.text(today)) }
    }
}

@Composable
internal fun Message(text: String) = Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })

/** Saves once at a time, and says so when it fails. */
internal class Save(private val run: (Editor.() -> Unit, (() -> Unit)?) -> Unit, val busy: Boolean, val message: String?) {
    /** Pass [onDone] to leave the screen. It then takes no more taps while it closes. */
    operator fun invoke(onDone: (() -> Unit)? = null, block: Editor.() -> Unit) {
        if (!busy) run(block, onDone)
    }
}

@Composable
internal fun rememberSave(): Save {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    return Save({ block, onDone ->
        // Set here and not in the coroutine, so that the second tap of a double tap already sees it.
        if (!busy) {
            busy = true
            message = null
            scope.launch {
                try {
                    store.edit(block)
                    if (onDone == null) busy = false else onDone()
                } catch (_: Exception) {
                    message = "That didn't save. Nothing was changed. Try again."
                    busy = false
                }
            }
        }
    }, busy, message)
}
