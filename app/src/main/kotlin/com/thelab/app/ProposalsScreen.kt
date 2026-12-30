package com.thelab.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import com.thelab.core.data.DayStatus
import com.thelab.core.data.EarlierProposal
import com.thelab.core.data.FoodDay
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Goal
import com.thelab.core.data.Habit
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.Proposal
import com.thelab.core.data.ProposalSubject
import com.thelab.core.data.ProposedChange
import com.thelab.core.data.Reader
import com.thelab.core.data.WaitingProposal
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.approve
import com.thelab.core.data.earlierProposals
import com.thelab.core.data.foodAddedBy
import com.thelab.core.data.preferences
import com.thelab.core.data.reject
import com.thelab.core.data.shown
import com.thelab.core.data.waterAddedBy
import com.thelab.core.data.waitingProposals
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.food.custom.RecipePreview
import com.thelab.food.log.FoodLog
import com.thelab.food.log.UndoLine
import com.thelab.food.log.amountText
import com.thelab.food.log.isClaudesEstimate
import com.thelab.food.log.total
import com.thelab.food.log.kcalText
import com.thelab.food.log.macroText
import com.thelab.food.log.rememberFoodLog
import com.thelab.food.targets.label
import com.thelab.food.targets.paceText
import com.thelab.food.water.describe
import com.thelab.food.water.text
import com.thelab.habits.dailyText
import com.thelab.habits.label
import com.thelab.habits.scheduleText
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.program.FollowPreviewText
import com.thelab.workouts.program.ProgramPreview
import com.thelab.workouts.program.ProgramPreviewText
import com.thelab.workouts.program.SettingsPreviewText
import com.thelab.workouts.program.WorkoutPreview
import com.thelab.workouts.program.WorkoutPreviewText
import com.thelab.workouts.program.programPreview
import com.thelab.workouts.program.workoutPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Where the owner approves or rejects what Claude suggested. */
@Serializable
data object Proposals : NavKey

/** On Today, only while something is waiting for an answer. */
@Composable
fun ProposalsCard(onOpen: () -> Unit) {
    val state by proposalsModel(OffsetDateTime::now).state.collectAsStateWithLifecycle()
    val waiting = (state as? Inbox.Ready)?.waiting?.size ?: 0
    if (waiting == 0) return
    LabHued(LabHue.PINK) {
        LabCard(title = "Claude's suggestions", icon = R.drawable.ic_suggestion, onClick = onOpen) {
            Text(if (waiting == 1) "1 is waiting for your answer." else "$waiting are waiting for your answer.")
        }
    }
}

/** @param now lets tests choose the time. */
@Composable
fun ProposalsScreen(onBack: () -> Unit, now: () -> OffsetDateTime = OffsetDateTime::now) {
    val model = proposalsModel(now)
    val state by model.state.collectAsStateWithLifecycle()
    // At the bottom, so it is in view wherever the answered suggestion was in the list.
    val log = rememberFoodLog()
    val message: (@Composable ColumnScope.() -> Unit)? = if (model.message == null && log.lastChange == null && log.failure == null) null else {
        {
            model.message?.let { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            UndoLine()
        }
    }
    LabScreen(title = "Claude's suggestions", onBack = onBack, bottom = message) {
        LabHint("Nothing changes unless you approve it.")
        when (val inbox = state) {
            Inbox.Loading -> Unit
            Inbox.Unreadable -> LabHint("Your saved data can't be read right now. Nothing was deleted, and the app won't delete it.")
            is Inbox.Ready -> {
                if (inbox.waiting.isEmpty()) LabCard(title = "Nothing waiting") {
                    LabHint("When you agree on a change in a chat with Claude, it shows up here.")
                }
                inbox.waiting.forEach {
                    key(it.id) { WaitingCard(it, inbox, enabled = !model.busy, onApprove = { model.approve(it) }, onReject = { model.reject(it) }) }
                }
                if (inbox.earlier.isNotEmpty()) EarlierCard(inbox.earlier)
            }
        }
    }
}

@Composable
private fun WaitingCard(proposal: WaitingProposal, inbox: Inbox.Ready, enabled: Boolean, onApprove: () -> Unit, onReject: () -> Unit) {
    val change = proposal.change
    LabCard(title = title(change)) {
        when (change) {
            is ProposedChange.AddFood -> Food(change.entry, change.dayNow)
            is ProposedChange.AddMeal -> Meal(change.entries, change.dayNow)
            is ProposedChange.PlanMeal -> Plan(change)
            is ProposedChange.AddWater -> Water(change)
            is ProposedChange.SetWaterGoal -> WaterGoal(change)
            is ProposedChange.AddRecipe -> {
                if (change.nameTaken) LabHint("You already have a recipe with this name. Approving this adds a second one.")
                RecipePreview(change.recipe)
            }
            is ProposedChange.SetTargets -> NewTargets(change)
            is ProposedChange.SetHabit -> ChangedHabit(change.habit, change.now)
            is ProposedChange.SetProgram -> inbox.programs[proposal.id]?.let { ProgramPreviewText(it) }
            is ProposedChange.PlanWorkout -> inbox.workouts[proposal.id]?.let { WorkoutPreviewText(it) }
            is ProposedChange.Follow -> FollowPreviewText(change)
            is ProposedChange.SetExercises -> SettingsPreviewText(change, inbox.unit)
            is ProposedChange.StartPhase -> NewPhase(change, inbox.unit)
            is ProposedChange.OutOfDate -> LabHint(
                when (change.what) {
                    ProposalSubject.HABIT -> "This no longer fits, because your habits changed after Claude suggested it."
                    ProposalSubject.TARGETS -> "This no longer fits, because your targets changed after Claude suggested it."
                    ProposalSubject.PROGRAM -> "This no longer fits, because the program changed after Claude suggested it."
                    ProposalSubject.WORKOUT -> "This no longer fits, because its day is over, or the workout it replaces was changed or started."
                    ProposalSubject.FOLLOW -> "This no longer fits, because you follow another program now, or this one is gone."
                    ProposalSubject.EXERCISES -> "This no longer fits, because the settings of these exercises changed after Claude suggested it."
                    ProposalSubject.PHASE -> "This no longer fits, because your goal changed after Claude suggested it."
                    ProposalSubject.PLAN -> "This no longer fits, because its day is over."
                    ProposalSubject.WATER_GOAL -> "This no longer fits, because your water goal changed after Claude suggested it."
                    ProposalSubject.WATER, ProposalSubject.FOOD, ProposalSubject.MEAL, ProposalSubject.RECIPE -> "This version of the app can't use it."
                } + " Ask Claude again if you still want it.",
            )
        }
        Text("Claude's reason: ${proposal.reason}", modifier = Modifier.padding(vertical = 8.dp))
        if (change is ProposedChange.OutOfDate) {
            LabSecondaryButton("Remove", onReject, enabled = enabled)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LabSecondaryButton("Reject", onReject, Modifier.weight(1f), enabled)
                LabSecondaryButton("Approve", onApprove, Modifier.weight(1f), enabled)
            }
        }
    }
}

private fun title(change: ProposedChange) = when (change) {
    is ProposedChange.AddFood -> "Add to your food log"
    is ProposedChange.AddMeal -> "Add a meal to your food log"
    is ProposedChange.PlanMeal -> "Add to your meal plan"
    is ProposedChange.AddWater -> "Add to your water"
    is ProposedChange.SetWaterGoal -> if (change.volumeUl == null) "Stop your water goal" else "New water goal"
    is ProposedChange.AddRecipe -> "New recipe"
    is ProposedChange.SetTargets -> "New daily targets"
    is ProposedChange.SetHabit -> if (change.now == null) "New habit" else "Change a habit"
    is ProposedChange.SetProgram -> if (change.now == null) "New program" else "Change a program"
    is ProposedChange.PlanWorkout -> if (change.now == null) "A workout for one day" else "Change a planned workout"
    is ProposedChange.Follow -> if (change.program == null) "Stop following a program" else "Follow another program"
    is ProposedChange.SetExercises -> "Change exercise settings"
    is ProposedChange.StartPhase -> "Start a new phase"
    is ProposedChange.OutOfDate -> "Out of date"
}

@Composable
private fun Food(entry: FoodEntry, dayNow: FoodDay) {
    Text(listOfNotNull(entry.name, entry.brand).joinToString(", "), style = MaterialTheme.typography.titleLarge)
    if (entry.isClaudesEstimate) LabHint("An estimate. The real numbers can be well off. You can change the amount in the Food tab after you approve it.")
    val portion = listOfNotNull(
        entry.amount?.let { listOfNotNull(number(BigDecimal.valueOf(it)), entry.unit).joinToString(" ") },
        entry.weightMg?.takeIf { entry.unit != "g" }?.let { "${number(BigDecimal.valueOf(it, 3))} g" },
    )
    if (portion.isNotEmpty()) LabHint(portion.joinToString(", "))
    WhenEaten(entry, dayNow)
    Nutrient.entries.forEach { Line(it.label, amount(it, it.of(entry.nutrients), missing = "unknown")) }
    TotalThatDay(entry.energyCal, dayNow)
}

/** Every food with its own numbers, so that a wrong guess shows before it is logged, then the meal as a whole. */
@Composable
private fun Meal(entries: List<FoodEntry>, dayNow: FoodDay) {
    Foods(entries)
    WhenEaten(entries.first(), dayNow)
    if (entries.any { it.isClaudesEstimate }) LabHint("Estimates can be well off. After you approve it, you can change or delete each food in the Food tab.")
    TotalThatDay(MealTotal(entries).energyCal, dayNow)
}

@Composable
private fun Foods(entries: List<FoodEntry>) {
    entries.forEach { entry ->
        Column(Modifier.padding(vertical = 4.dp).semantics(mergeDescendants = true) {}) {
            Text(entry.name, style = MaterialTheme.typography.titleMedium)
            listOfNotNull(entry.brand, entry.amountText, "Estimate".takeIf { entry.isClaudesEstimate }).ifEmpty { null }?.let { LabHint(it.joinToString(" · ")) }
            LabHint("${entry.nutrients.kcalText()}  ·  ${entry.nutrients.macroText()}")
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun MealTotal(entries: List<FoodEntry>): Nutrients {
    val total = entries.map { it.nutrients }.total()
    Nutrient.entries.forEach { n ->
        val isLeast = n.of(total) != null && entries.any { n.of(it.nutrients) == null }
        Line(n.label, (if (isLeast) "at least " else "") + amount(n, n.of(total), missing = "unknown"))
    }
    return total
}

/** A meal for later, next to what that day has so far, eaten and planned together. */
@Composable
private fun Plan(change: ProposedChange.PlanMeal) {
    val first = change.entries.first()
    Foods(change.entries)
    LabHint("Planned for ${first.at.format(DAY_AND_TIME)}")
    if (first.day != first.at.toLocalDate()) LabHint("Counts toward ${first.day.format(DAY)}")
    LabHint("It counts as eaten only once you log it, with one tap in the Food tab.")
    val added = MealTotal(change.entries).energyCal ?: return
    val others = change.plannedAlready
    val before = listOfNotNull(change.dayNow.totals.energyCal, others.map { it.nutrients }.total().energyCal).sum()
    val isNew = change.dayNow.entries == 0 && others.isEmpty()
    Line("Eaten and planned that day", amount(Nutrient.ENERGY, before + added, missing = ""), if (isNew) "nothing" else amount(Nutrient.ENERGY, before, missing = ""))
}

@Composable
private fun Water(change: ProposedChange.AddWater) {
    val (entry, day, unit) = change
    Text(entry.describe(unit), style = MaterialTheme.typography.titleLarge)
    LabHint("Drunk ${entry.at.format(DAY_AND_TIME)}")
    if (entry.day != entry.at.toLocalDate()) LabHint("Counts toward ${entry.day.format(DAY)}")
    Line("Water that day", unit.text(day.totalUl + entry.volumeUl), if (day.drinks == 0) "nothing logged" else unit.text(day.totalUl))
    day.goalUl?.let { Line("Goal", unit.text(it)) }
}

@Composable
private fun WaterGoal(change: ProposedChange.SetWaterGoal) {
    LabHint("Starts today. Past days keep the goal they had.")
    Line("Each day", change.volumeUl?.let(change.unit::text) ?: "no goal", change.nowUl?.let(change.unit::text) ?: "no goal")
}

@Composable
private fun WhenEaten(entry: FoodEntry, dayNow: FoodDay) {
    LabHint("Eaten ${entry.at.format(DAY_AND_TIME)}")
    if (entry.day != entry.at.toLocalDate()) LabHint("Counts toward ${entry.day.format(DAY)}")
    if (dayNow.status == DayStatus.FASTED) LabHint("You marked that day as fasted. Approving this makes it a day with food.")
}

@Composable
private fun TotalThatDay(added: Long?, dayNow: FoodDay) {
    if (added != null) {
        val before = dayNow.totals.energyCal
        Line(
            label = "Total that day",
            value = amount(Nutrient.ENERGY, (before ?: 0) + added, missing = ""),
            before = if (dayNow.entries == 0) "nothing logged" else amount(Nutrient.ENERGY, before, missing = "unknown"),
        )
    }
}

@Composable
private fun NewPhase(change: ProposedChange.StartPhase, unit: WeightUnit) {
    val (new, now) = change.goal to change.now
    fun Goal.goalWeight() = goalWeightG?.let { "${unit.shown(it).stripTrailingZeros().toPlainString()} ${unit.name.lowercase()}" } ?: "none"
    Line("Phase", new.phase.label, now?.phase?.label ?: "none")
    Line("Pace", new.paceText(unit), now?.paceText(unit) ?: "none")
    if (new.goalWeightG != null || now?.goalWeightG != null) Line("Goal weight", new.goalWeight(), now?.goalWeight() ?: "none")
    change.planned?.let { LabHint("The ${it.phase.label.lowercase()} phase you planned for ${it.effectiveFrom.format(DAY)} still takes over then.") }
    NewTargets(change.targets)
}

@Composable
private fun NewTargets(change: ProposedChange.SetTargets) {
    LabHint("Starts today. Past days keep the targets they had.")
    change.planned?.let { LabHint("The targets you planned for ${it.effectiveFrom.format(DAY)} still take over then.") }
    val (new, now) = change.targets to change.now
    Compare("Every day", new.everyDay, now?.everyDay)
    // A day type without its own targets uses the everyday ones.
    if (new.trainingDay != null || now?.trainingDay != null) {
        Compare("Days with a workout", new.trainingDay ?: new.everyDay, now?.let { it.trainingDay ?: it.everyDay })
    }
    if (new.restDay != null || now?.restDay != null) {
        Compare("Days without a workout", new.restDay ?: new.everyDay, now?.let { it.restDay ?: it.everyDay })
    }
}

@Composable
private fun Compare(title: String, new: Nutrients, now: Nutrients?) {
    Text(title, modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
    Nutrient.entries.forEach { n ->
        val after = amount(n, n.of(new), missing = "none")
        val before = now?.let { amount(n, n.of(it), missing = "none") } ?: "none"
        if (before != "none" || after != "none") Line(n.label, after, before)
    }
}

@Composable
private fun ChangedHabit(new: Habit, now: Habit?) {
    Text(now?.name ?: new.name, style = MaterialTheme.typography.titleLarge)
    LabHint(if (now == null) "Starts today." else "From today on. Past days keep the schedule they had.")
    if (now != null && now.name != new.name) Line("Name", new.name, now.name)
    Line("When", new.scheduleText, now?.scheduleText)
    Line("Ticks itself by", new.tickText, now?.tickText)
    if (new.goal != null || now?.goal != null) Line("Done at", new.goalText, now?.goalText)
    if (now != null && now.paused != new.paused) Line("Paused", if (new.paused) "yes" else "no", if (now.paused) "yes" else "no")
}

private val Habit.goalText get() = goal?.let { "${it.dailyText}, ${it.step} for each tap" } ?: "one tick"

private val Habit.tickText get() = auto?.label ?: "nothing, you tick it"

/** One value, with an arrow from the old one if it changes. */
@Composable
private fun Line(label: String, value: String, before: String? = null) {
    val changes = before != null && before != value
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label)
        Text(
            text = if (changes) "${before.withoutUnitOf(value)} → $value" else value,
            modifier = Modifier.weight(1f).semantics { if (changes) contentDescription = "from $before to $value" },
            textAlign = TextAlign.End,
            style = if (changes || before == null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun EarlierCard(earlier: List<EarlierProposal>) = LabCard(title = "Earlier", icon = LabIcons.history) {
    earlier.forEach {
        Column(modifier = Modifier.padding(vertical = 4.dp).semantics(mergeDescendants = true) {}) {
            Text(it.name ?: when (it.subject) {
                ProposalSubject.PHASE -> "New phase"
                ProposalSubject.WATER -> "Water"
                ProposalSubject.WATER_GOAL -> "New water goal"
                ProposalSubject.FOLLOW -> "Another program to follow"
                else -> "New daily targets"
            })
            val answer = when (it.status) {
                Proposal.Status.APPROVED -> "Approved"
                Proposal.Status.REJECTED -> "Rejected"
                else -> "Expired"
            }
            LabHint("$answer ${it.at.format(DAY)}")
        }
    }
}

private val DAY = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)
private val DAY_AND_TIME = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy 'at' h:mm a", Locale.US)

private val Nutrient.label
    get() = when (this) {
        Nutrient.ENERGY -> "Calories"
        Nutrient.PROTEIN -> "Protein"
        Nutrient.CARBS -> "Carbs"
        Nutrient.FAT -> "Fat"
        Nutrient.FIBER -> "Fiber"
    }

private fun amount(nutrient: Nutrient, total: Long?, missing: String) = when {
    total == null -> missing
    nutrient == Nutrient.ENERGY -> "%,d kcal".format(Locale.US, nutrient.shown(total).toLong())
    else -> "%,.1f g".format(Locale.US, nutrient.shown(total))
}

/** Turns "227 kcal" into "227" when "877 kcal" comes next. */
private fun String.withoutUnitOf(next: String) = if (substringAfter(' ') == next.substringAfter(' ')) substringBefore(' ') else this

private fun number(value: BigDecimal) = value.stripTrailingZeros().toPlainString()

private const val DOUBLE_TAP_MS = 700L

private sealed interface Inbox {
    data object Loading : Inbox
    data object Unreadable : Inbox

    /**
     * @property programs what a suggested program would change, by the id of its suggestion.
     * @property workouts the same for a workout for one day.
     */
    data class Ready(
        val waiting: List<WaitingProposal>,
        val earlier: List<EarlierProposal>,
        val programs: Map<String, ProgramPreview>,
        val workouts: Map<String, WorkoutPreview>,
        val unit: WeightUnit,
    ) : Inbox
}

@Composable
private fun proposalsModel(now: () -> OffsetDateTime): ProposalsModel {
    val app = LocalContext.current.applicationContext
    return viewModel { ProposalsModel(LabStore.of(app), FoodLog.of(app), { ExerciseLibrary.of(app) }, now) }
}

private class ProposalsModel(
    private val store: LabStore,
    private val log: FoodLog,
    private val library: () -> ExerciseLibrary,
    private val now: () -> OffsetDateTime,
) : ViewModel() {
    val state = store.watch<Inbox> { inbox(now()) }
        // Without this, damaged data would close the app on Today, before the owner can reach Restore in Settings.
        .retryWhen { _, _ ->
            emit(Inbox.Unreadable)
            delay(5000)
            true
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Inbox.Loading)
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    private fun Reader.inbox(at: OffsetDateTime): Inbox {
        val waiting = waitingProposals(at)
        val programs = waiting.mapNotNull { (id, _, _, change) ->
            (change as? ProposedChange.SetProgram)?.let { id to programPreview(library(), it, at.toLocalDate()) }
        }
        val workouts = waiting.mapNotNull { (id, _, _, change) ->
            (change as? ProposedChange.PlanWorkout)?.let { id to workoutPreview(library(), it, at.toLocalDate()) }
        }
        return Inbox.Ready(waiting, earlierProposals(at, limit = 20), programs.toMap(), workouts.toMap(), preferences().weightUnit)
    }

    fun approve(proposal: WaitingProposal) = run {
        val change = proposal.change
        when {
            !store.approve(proposal.id, now()) -> "That suggestion can't be used any more. Nothing was changed."
            change is ProposedChange.AddFood || change is ProposedChange.AddMeal -> {
                log.approved(foodAddedBy(proposal.id, change))
                // The line with Undo says it.
                null
            }
            change is ProposedChange.PlanMeal -> {
                log.approved(foodAddedBy(proposal.id, change), plan = true)
                null
            }
            change is ProposedChange.AddWater -> {
                log.approvedWater(waterAddedBy(proposal.id), change.entry.describe(change.unit))
                null
            }
            change is ProposedChange.SetWaterGoal -> if (change.volumeUl == null) "You have no water goal now." else "Your new water goal starts today."
            change is ProposedChange.AddRecipe -> "Added to your recipes. Find it in the Food tab when you add food."
            change is ProposedChange.SetHabit -> if (change.now == null) "Added to your habits." else "Your habit was changed."
            change is ProposedChange.SetProgram -> if (change.now == null) "Added to your programs." else "Your program was changed."
            change is ProposedChange.PlanWorkout -> "Planned. Find it in the Workouts tab on its day, or under Do something else before that."
            change is ProposedChange.Follow -> if (change.program == null) "You're not following a program now." else "You're following ${change.program?.name} now."
            change is ProposedChange.SetExercises -> "The settings were changed."
            change is ProposedChange.StartPhase -> "Your new phase and its targets start today."
            else -> "Your new targets start today."
        }
    }

    fun reject(proposal: WaitingProposal) = run {
        store.reject(proposal.id, now())
        if (proposal.change is ProposedChange.OutOfDate) "Removed. Nothing was changed." else "Rejected. Nothing was changed."
    }

    private fun run(block: suspend () -> String?) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            message = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "That didn't save. Nothing was changed. Try again."
            }
            // The next suggestion moves up under the finger, so the second half of a double tap must not answer it.
            delay(DOUBLE_TAP_MS)
            busy = false
        }
    }
}
