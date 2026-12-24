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
import com.thelab.core.data.Editor
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.LabStore
import com.thelab.core.data.LoggedWeek
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.Preferences
import com.thelab.core.data.Reader
import com.thelab.core.data.TARGETS
import com.thelab.core.data.TargetCheck
import com.thelab.core.data.Targets
import com.thelab.core.data.burned
import com.thelab.core.data.cancelPhase
import com.thelab.core.data.checkTargets
import com.thelab.core.data.isReached
import com.thelab.core.data.preferences
import com.thelab.core.data.trendWeight
import com.thelab.core.data.weeksLeft
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import kotlinx.coroutines.launch
import java.time.LocalDate

private data class TargetsPage(
    val preferences: Preferences,
    val goal: Goal?,
    val targets: Targets?,
    /** Phases that haven't started, with their own targets. */
    val planned: List<Pair<Goal, Targets?>>,
    val weightG: Long?,
    val check: TargetCheck,
    val burned: BurnedCheck,
)

private fun Reader.targetsPage(today: LocalDate): TargetsPage {
    val preferences = preferences()
    return TargetsPage(
        preferences = preferences,
        goal = inForce(GOAL, today)?.data,
        targets = inForce(TARGETS, today)?.data,
        planned = all(GOAL).map { it.data }.filter { it.effectiveFrom > today }
            .map { goal -> goal to inForce(TARGETS, goal.effectiveFrom)?.data?.takeIf { it.effectiveFrom == goal.effectiveFrom } },
        weightG = trendWeight(today),
        check = checkTargets(today, preferences.weekStartsOn),
        burned = burned(today),
    )
}

/** The way in from the Food tab: the phase and what to eat today. */
@Composable
fun TargetsCard(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { targetsPage(today) }
    val page = saved.value
    LabCard(title = page?.goal?.phase?.label ?: "Targets", onClick = { navigator.open(TargetsHome) }) {
        if (saved.unreadable) LabUnreadable()
        if (page == null) return@LabCard
        if (page.targets == null) {
            LabHint("Choose a bulk, a cut or neither, and get daily calories and macros.")
        } else {
            TargetNumbers(page.targets.everyDay)
        }
        if (page.check is TargetCheck.Update) Text("This week's update is ready.", style = MaterialTheme.typography.titleMedium)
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
        bottom = {
            LabButton(if (page?.goal == null) "Choose a phase" else "Change phase", onClick = { navigator.open(ChoosePhase) }, enabled = page != null)
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (page == null) return@LabScreen
        save.message?.let { Message(it) }
        if (page.goal == null) {
            LabCard(title = "Start with a phase") {
                LabHint("Gain, lose or hold your weight, at a pace you choose. You can switch any day, and past days keep the targets they had.")
            }
        } else {
            PhaseCard(page.goal, page.weightG, page.preferences, today)
        }
        CheckCard(page, today, save)
        if (page.targets != null) TodaysTargetsCard(page.targets, today, onEdit = { navigator.open(EditTargets()) })
        BurnedCard(page.burned, page.preferences, today)
        for ((goal, targets) in page.planned) {
            LabCard(title = "${goal.phase.label} from ${goal.effectiveFrom.text(today)}") {
                LabHint("Planned: ${goal.paceText(page.preferences.weightUnit)}")
                if (targets != null) TargetNumbers(targets.everyDay)
                LabSecondaryButton("Drop this plan", onClick = { save { cancelPhase(goal.effectiveFrom, LocalDate.now()) } }, enabled = !save.busy, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun PhaseCard(goal: Goal, weightG: Long?, preferences: Preferences, today: LocalDate) {
    val unit = preferences.weightUnit
    LabCard(title = goal.phase.label) {
        Text(goal.paceText(unit).replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.titleLarge)
        LabHint("Since ${goal.effectiveFrom.text(today)}")
        val goalWeight = goal.goalWeightG ?: return@LabCard
        val weeks = weightG?.let(goal::weeksLeft)
        LabHint(
            when {
                weightG != null && goal.isReached(weightG) -> "You've reached your goal weight of ${unit.text(goalWeight)}. Change phase whenever you like."
                weeks != null -> "Goal weight ${unit.text(goalWeight)}, in about ${if (weeks == 1L) "1 week" else "$weeks weeks"} at this pace"
                else -> "Goal weight ${unit.text(goalWeight)}"
            },
        )
    }
}

/** The weekly look at whether the targets still fit. */
@Composable
private fun CheckCard(page: TargetsPage, today: LocalDate, save: Save) {
    when (val check = page.check) {
        TargetCheck.NotSetUp -> Unit
        is TargetCheck.Update -> LabCard(title = "This week's update") {
            val old = check.old.everyDay
            val new = check.new.everyDay
            Text("${kcal(new.energyCal!!)} a day", style = MaterialTheme.typography.headlineMedium)
            LabHint("Now ${kcal(old.energyCal!!)}")
            if (new.macros().isNotEmpty()) Text(new.macros(), style = MaterialTheme.typography.bodyLarge)
            val difference = check.weeklyChangeG * CAL_PER_WEEKLY_GRAM
            LabHint(
                "You burn about ${kcal(check.burned.perDayCal)} a day. " + when {
                    check.atLeast -> "Your pace would need less than ${kcal(new.energyCal!!)}, which is as low as the app goes. Consider a slower cut."
                    difference == 0L -> "Eating the same holds your weight."
                    difference > 0 -> "Your pace needs about ${kcal(difference)} a day more than that."
                    else -> "Your pace needs about ${kcal(-difference)} a day less than that."
                },
            )
            LabSecondaryButton(
                "Use from today",
                onClick = {
                    save {
                        // A second tap, or a change made elsewhere since, must not save it again.
                        // And the day is asked again, in case midnight has passed since the screen opened.
                        val now = LocalDate.now()
                        if (inForce(TARGETS, now)?.data == check.old) addVersion(TARGETS, check.new.copy(effectiveFrom = now))
                    }
                },
                enabled = !save.busy,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        is TargetCheck.OnTrack -> LabCard(title = "This week's update") { LabHint("Your targets still fit. Nothing to change.") }
        is TargetCheck.TooLittleData -> LabCard(title = "This week's update") {
            LabHint("There's too little logged to judge your targets, so they stay as they are.")
        }
        is TargetCheck.Later -> LabCard(title = "Next update") { LabHint("Your targets were set this week. The next look is on ${check.next.text(today)}.") }
    }
}

@Composable
private fun TodaysTargetsCard(targets: Targets, today: LocalDate, onEdit: () -> Unit) {
    LabCard(title = "Daily targets") {
        TargetNumbers(targets.everyDay)
        targets.everyDay.fiberMg?.let { LabHint("${Nutrient.FIBER.grams(it)} fiber") }
        for ((label, day) in listOf("Training days" to targets.trainingDay, "Rest days" to targets.restDay)) {
            if (day != null) LabHint("$label: ${day.energyCal?.let { "${kcal(it)}, " }.orEmpty()}${day.macros()}")
        }
        LabHint("Since ${targets.effectiveFrom.text(today)}")
        LabSecondaryButton("Change by hand", onClick = onEdit, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun TargetNumbers(targets: Nutrients) {
    targets.energyCal?.let { Text(kcal(it), style = MaterialTheme.typography.headlineMedium) }
    if (targets.macros().isNotEmpty()) Text(targets.macros(), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun BurnedCard(check: BurnedCheck, preferences: Preferences, today: LocalDate) {
    LabCard(title = "Calories burned") {
        val estimate = check.estimate
        val needs = "Each week needs food on ${LoggedWeek.FOOD_DAYS_NEEDED} days and ${LoggedWeek.WEIGH_IN_DAYS_NEEDED} weigh-ins."
        if (estimate != null) {
            Text("About ${kcal(estimate.perDayCal)} a day", style = MaterialTheme.typography.titleLarge)
            LabHint("${estimate.reason(preferences.weightUnit)} This is an estimate, and can be off by 100 kcal or more.")
            if (estimate.daysLeftOut > 0) {
                LabHint(if (estimate.daysLeftOut == 1) "1 day without a full food log was taken as average." else "${estimate.daysLeftOut} days without a full food log were taken as average.")
            }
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
