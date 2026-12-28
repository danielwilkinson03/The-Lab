package com.thelab.workouts.goals

import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.Best
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Exercise
import com.thelab.core.data.GoalProgress
import com.thelab.core.data.LabStore
import com.thelab.core.data.LiftGoal
import com.thelab.core.data.LiftSession
import com.thelab.core.data.Outlook
import com.thelab.core.data.Reader
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.easeBacks
import com.thelab.core.data.liftGoals
import com.thelab.core.data.liftSessions
import com.thelab.core.data.lighterWeeks
import com.thelab.core.data.preferences
import com.thelab.core.data.progress
import com.thelab.core.data.shownLoad
import com.thelab.core.data.toGrams
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.confirmLeaving
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.core.ui.textWithin
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import com.thelab.workouts.history.Line
import com.thelab.workouts.history.from
import com.thelab.workouts.history.valueText
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.library.ExercisePicker
import com.thelab.workouts.library.changeSettings
import com.thelab.workouts.session.label
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.time.LocalDate

val GOALS_PART = FeaturePart("workouts.goals", "Strength goals", "A goal for any lift, and roughly when you'd reach it. Needs the estimated one-rep max.")

@Composable
internal fun goalsShown() = isShown(GOALS_PART) && isShown(ESTIMATED_MAX_PART)

/** Every goal, and the way to a new one. */
@Serializable
internal data object StrengthGoals : NavKey

@Serializable
internal data object PickGoalExercise : NavKey

/** Sets, changes or removes the goal of one exercise. */
@Serializable
internal data class EditGoal(val exerciseId: String) : NavKey

internal data class ExerciseGoal(val exerciseId: String, val name: String, val progress: GoalProgress)

/** Goals for lifts. See docs/WORKOUTS.md. The sums are in `LiftGoals.kt`. */
internal fun EntryProviderScope<NavKey>.goalScreens(navigator: Navigator) {
    entry<StrengthGoals> { StrengthGoalsScreen(navigator) }
    entry<PickGoalExercise> {
        ExercisePicker("Goal for which exercise?", navigator, onBack = navigator::back, onPick = {
            // The form takes the place of this list, so that saving it goes back to the goals.
            navigator.close(PickGoalExercise)
            navigator.open(EditGoal(it.id))
        })
    }
    entry<EditGoal> { EditGoalScreen(it, navigator) }
}

/** By name. The goal of a deleted exercise stays saved, and is back when the exercise is. */
private fun Reader.exerciseGoals(today: LocalDate, library: ExerciseLibrary): List<ExerciseGoal> = liftGoals().mapNotNull { (id, goal) ->
    val exercise = library.find(this, id)?.exercise?.takeIf { it.tracking == Tracking.WEIGHT_REPS }
    exercise?.let { ExerciseGoal(id, it.name, liftSessions(id).progress(goal, today, lighterWeeks(), easeBacks())) }
}.sortedBy { it.name }

/** Every goal in two lines, for Today. */
@Composable
internal fun GoalsTodayCard(navigator: Navigator) {
    if (!goalsShown()) return
    val today = rememberToday()
    val library = ExerciseLibrary.of(LocalContext.current)
    val saved = rememberSaved(today) { preferences().weightUnit to exerciseGoals(today, library) }
    LabCard(title = "Strength goals", icon = LabIcons.goal, wide = true, onClick = { navigator.open(StrengthGoals) }) {
        if (saved.unreadable) LabUnreadable()
        val (unit, goals) = saved.value ?: return@LabCard
        if (goals.isEmpty()) LabHint("No goals yet. Tap to set one for a lift.")
        for ((_, name, progress) in goals) {
            val now = progress.recent?.let { "Estimated max now ${it.valueText(unit)}" }
            Line("$name: ${unit.goalText(progress.goal.weightG)}", progress.outlook.shortText(today), hint = now)
        }
    }
}

@Composable
private fun StrengthGoalsScreen(navigator: Navigator) {
    val today = rememberToday()
    val library = ExerciseLibrary.of(LocalContext.current)
    val saved = rememberSaved(today) { preferences().weightUnit to exerciseGoals(today, library) }
    LabScreen(
        title = "Strength goals",
        onBack = navigator::back,
        actions = { AskClaudeButton(saved.value?.let { (unit, goals) -> askAbout(goals, unit, today) }) },
        bottom = { LabButton("Add a goal", onClick = { navigator.open(PickGoalExercise) }) },
    ) {
        if (saved.unreadable) LabUnreadable()
        val (unit, goals) = saved.value ?: return@LabScreen
        if (goals.isEmpty()) LabHint("Pick a lift and the weight you want to lift once. The app shows roughly when you'd get there at your current pace.")
        for ((id, name, progress) in goals) {
            LabCard(title = "$name: ${unit.goalText(progress.goal.weightG)}", onClick = { navigator.open(ExerciseInfo(id)) }) { GoalLines(progress, unit, today) }
        }
    }
}

/** For an exercise's page. [progress] is `null` when it has no goal yet. */
@Composable
internal fun GoalCard(exerciseId: String, progress: GoalProgress?, unit: WeightUnit, today: LocalDate, navigator: Navigator) {
    LabCard(title = if (progress == null) "Strength goal" else "Goal: ${unit.goalText(progress.goal.weightG)}", icon = LabIcons.goal) {
        if (progress == null) LabHint("See roughly when you'd reach a weight at your current pace.") else GoalLines(progress, unit, today)
        val button = if (progress == null) "Set a goal" else if (progress.outlook is Outlook.Lifted) "Set a new goal" else "Change goal"
        LabSecondaryButton(button, onClick = { navigator.open(EditGoal(exerciseId)) })
    }
}

@Composable
private fun GoalLines(progress: GoalProgress, unit: WeightUnit, today: LocalDate) {
    progress.recent?.let { Line("Estimated max now", it.valueText(unit), hint = listOfNotNull(it.from(unit), it.day.text(today)).joinToString(" · ")) }
    val label = if (progress.outlook is Outlook.Expected) "At this pace" else "Forecast"
    if (progress.outlook is Outlook.Lifted) Text(progress.outlook.shortText(today)) else Line(label, progress.outlook.shortText(today))
    LabHint(progress.reason(unit, today))
}

/** What the form shows. [exercise] is `null` once it was deleted. */
private data class GoalForm(val exercise: Exercise?, val goal: LiftGoal?, val sessions: List<LiftSession>, val unit: WeightUnit)

@Composable
private fun EditGoalScreen(key: EditGoal, navigator: Navigator) {
    val context = LocalContext.current
    val library = ExerciseLibrary.of(context)
    val store = LabStore.of(context)
    val scope = rememberCoroutineScope()
    val today = rememberToday()
    val id = key.exerciseId
    val saved = rememberSaved(id) { GoalForm(library.find(this, id)?.exercise, get(EXERCISE_SETTINGS, id)?.data?.goal, liftSessions(id), preferences().weightUnit) }
    var problem by remember { mutableStateOf<String?>(null) }
    val form = saved.value
    val exercise = form?.exercise
    if (exercise == null || exercise.tracking != Tracking.WEIGHT_REPS) {
        return LabScreen("Strength goal", onBack = navigator::back) {
            if (saved.unreadable) LabUnreadable()
            if (form != null) LabHint(if (exercise == null) "This exercise was deleted." else "Goals only work for exercises with a weight and reps. ${exercise.name} isn't tracked that way.")
        }
    }
    val (_, goal, sessions, unit) = form
    val savedWeight = goal?.weightG?.let(unit::shownLoad)
    val weight = rememberNumberEntry(savedWeight, maxDecimals = 2, maxDigits = 4, key = goal to unit)

    fun save(goal: LiftGoal?) {
        scope.launch {
            runCatching { store.edit { changeSettings(id) { copy(goal = goal) } } }
                .onSuccess { navigator.close(key) }
                .onFailure { problem = "That didn't save. Nothing was changed. Try again." }
        }
    }

    fun saveTyped() {
        val grams = weight.value?.takeIf { it.signum() > 0 }?.let(unit::toGrams)
        when {
            grams == null -> problem = "Type the weight you want to lift first."
            grams > 1_000_000 -> {
                problem = "That is more than the app can save. Check the number."
                weight.select()
            }
            // Saving the same goal again must not forget when it was set.
            grams == goal?.weightG && sessions.progress(goal, today).outlook !is Outlook.Lifted -> navigator.close(key)
            else -> save(LiftGoal(grams, today))
        }
    }

    val typed = weight.value ?: BigDecimal.ZERO
    val leave = confirmLeaving(changed = typed.compareTo(savedWeight ?: BigDecimal.ZERO) != 0, onLeave = navigator::back)
    LabScreen(
        title = "Strength goal",
        onBack = leave,
        bottom = { LabNumberPad(weight, action = "Save", onAction = ::saveTyped, step = BigDecimal(if (unit == WeightUnit.LB) "5" else "2.5")) },
    ) {
        problem?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        LabCard(title = exercise.name) {
            LabNumberField("Weight to lift once", weight, selected = true, onSelect = {}, Modifier.fillMaxWidth(), unit = unit.label)
            val heaviest = remember(sessions) { sessions.mapNotNull { it.top(Best.WEIGHT) }.maxByOrNull { it.value } }
            val now = remember(sessions, today) { sessions.progress(LiftGoal(1, today), today).recent }
            now?.let { Line("Estimated max now", it.valueText(unit), hint = it.from(unit)) }
            heaviest?.let { Line("Heaviest so far", it.valueText(unit), hint = it.day.text(today)) }
            if (heaviest != null && typed.signum() > 0 && heaviest.value >= unit.toGrams(typed)) {
                LabHint("You've lifted this before, ${heaviest.day.textWithin(today)}. A new goal counts what you lift from today on.")
            }
        }
        if (goal != null) LabSecondaryButton("Remove this goal", onClick = { save(null) })
    }
}
