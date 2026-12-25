package com.thelab.workouts.advice

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Editor
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.LabStore
import com.thelab.core.data.Progression
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.preferences
import com.thelab.core.data.shownLoad
import com.thelab.core.data.toGrams
import com.thelab.core.isShown
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabSwitchRow
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.confirmLeaving
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.core.ui.rememberSaved
import com.thelab.workouts.adjust.Adjustments
import com.thelab.workouts.gym.text
import com.thelab.workouts.library.changeSettings
import com.thelab.workouts.session.rememberWorkoutLog
import com.thelab.workouts.session.withRestPausesLikeTheirSet
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.math.BigDecimal

val ADVICE_PART = FeaturePart("workouts.advice", "Why a weight is suggested", "A short reason during a workout. To stop the suggestions, open the exercise.")

/** The owner's rule and max for one exercise. */
@Serializable
internal data class WeightRule(val exerciseId: String) : NavKey

internal fun EntryProviderScope<NavKey>.adviceScreens(navigator: Navigator) {
    entry<WeightRule> { WeightRuleScreen(it, navigator) }
}

/** For an exercise's page: suggestions on or off, and the way to its rule. */
@Composable
internal fun AdviceCard(exerciseId: String, tracking: Tracking, settings: ExerciseSettings, unit: WeightUnit, navigator: Navigator, onSave: (Editor.() -> Unit) -> Unit) {
    // Nothing is suggested for a plank or a run.
    if (tracking == Tracking.TIME || tracking == Tracking.DISTANCE_TIME) return
    LabCard(title = "Next weight") {
        LabSwitchRow("Suggest weight and reps", settings.suggest, { on -> onSave { changeSettings(exerciseId) { copy(suggest = on) } } })
        LabHint(if (settings.suggest) (settings.progression ?: Progression()).text(unit) else "Sets start from what you did last time.")
        settings.maxG?.let { LabHint("Your max: ${unit.text(it)}") }
        LabSecondaryButton(if (settings.suggest) "Change the rule or your max" else "Change your max", onClick = { navigator.open(WeightRule(exerciseId)) })
    }
}

/** Why the next set has the weight it has. Goes away when the owner chose another one. */
@Composable
internal fun AdviceLine(exercise: WorkoutExercise, workout: Record<Workout>) {
    if (!isShown(ADVICE_PART) || workout.data.endedAt != null) return
    // Only what the suggestions depend on, so that the line doesn't blink after every tap.
    val saved = rememberSaved(workout.id, workout.data.gymId, exercise.planId, exercise.exerciseId, workout.data.easier, exercise.sets.map { it.type to it.plan }) {
        suggestions(exercise, workout.data) to preferences().weightUnit
    }.value ?: return
    val (suggested, unit) = saved
    val next = exercise.sets.indexOfFirst { it.doneAt == null }
    val suggestion = suggested.getOrNull(next) ?: return
    val set = exercise.sets[next]
    val weight = suggestion.weightG
    // The program names this weight, or there is none yet: it only came to light during the workout, such as with a new max.
    val isAdjusted = Adjustments.of(LocalContext.current).of(workout.id).chose(set)
    val isNew = weight != null && weight != set.weightG && !isAdjusted && (set.weightG == null || set.plan?.percentTenths != null)
    if (weight == null || weight == set.weightG || isNew) Text(suggestion.reason)
    if (isNew) {
        val log = rememberWorkoutLog()
        val text = unit.text(weight)
        LabSecondaryButton("Use $text", onClick = {
            log.change(workout.id, "Changed ${exercise.exercise.name} to $text") { now ->
                now.copy(exercises = now.exercises.map { if (it.id == exercise.id) withNewWeights(it, now) else it })
            }
        })
    }
}

/** Fills in weights that came to light during [workout], in the sets the program names a percentage for or that have none. */
private fun Reader.withNewWeights(exercise: WorkoutExercise, workout: Workout) = exercise.copy(
    sets = exercise.sets.zip(suggestions(exercise, workout)) { set, suggestion ->
        val isOpen = set.doneAt == null && (set.weightG == null || set.plan?.percentTenths != null)
        if (isOpen && suggestion?.weightG != null) set.copy(weightG = suggestion.weightG, reps = set.reps ?: suggestion.reps) else set
    }.withRestPausesLikeTheirSet { _, i -> exercise.sets[i].weightG == null },
)

@Composable
private fun WeightRuleScreen(key: WeightRule, navigator: Navigator) {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    val saved = rememberSaved(key) { (get(EXERCISE_SETTINGS, key.exerciseId)?.data ?: ExerciseSettings()) to preferences().weightUnit }
    var typing by rememberSaveable { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val (settings, unit) = saved.value ?: return LabScreen("Next weight", onBack = navigator::back) { if (saved.unreadable) LabUnreadable() }
    val max = rememberNumberEntry(settings.maxG?.let(unit::shownLoad), maxDecimals = 2, maxDigits = 4, key = settings.maxG to unit)

    fun save(then: () -> Unit = {}, change: (ExerciseSettings) -> ExerciseSettings) {
        scope.launch {
            val failure = runCatching { store.edit { changeSettings(key.exerciseId, change) } }.onSuccess { then() }.exceptionOrNull()
            problem = failure?.let { "That didn't save. Nothing was changed. Try again." }
        }
    }

    fun saveMax() {
        val grams = max.value?.takeIf { it.signum() > 0 }?.let(unit::toGrams)
        if (grams != null && grams > 1_000_000) {
            problem = "That is more than the app can save. Check the number."
            max.select()
        } else {
            save({ typing = false }) { it.copy(maxG = grams) }
        }
    }

    val savedMax = settings.maxG?.let(unit::shownLoad)
    val leave = confirmLeaving(changed = (max.value ?: BigDecimal.ZERO).compareTo(savedMax ?: BigDecimal.ZERO) != 0, onLeave = navigator::back)
    LabScreen(
        title = "Next weight",
        onBack = leave,
        bottom = if (typing) ({ LabNumberPad(max, action = "Save", onAction = ::saveMax) }) else null,
    ) {
        problem?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        LabCard(title = "Your max") {
            LabNumberField("For programs that use a percentage", max, typing, { typing = true }, Modifier.fillMaxWidth(), unit = unit.name.lowercase())
            LabHint("Many programs take percentages of a training max, a little under your real one. Type the number yours uses. Leave it empty if yours doesn't.")
        }
        if (settings.suggest) {
            ProgressionEditor(settings.progression ?: Progression(), unit) { change ->
                save { settings -> settings.copy(progression = change(settings.progression ?: Progression()).takeIf { it != Progression() }) }
            }
            LabHint("Changes to the rule are saved right away. This only decides what the app suggests. It never changes your program.")
        }
    }
}

/**
 * The choices of a rule. It saves nothing itself, so that a program's own form can use it too. [onChange] gets a change
 * to make to the newest rule, because a second tap can come before the first one is saved and shown.
 */
@Composable
fun ProgressionEditor(rule: Progression, unit: WeightUnit, onChange: ((Progression) -> Progression) -> Unit) {
    LabCard(title = "When to add weight") {
        LabChips(Progression.Method.entries, listOf(rule.method), { it.label }, { onChange { rule -> rule.copy(method = it) } })
        LabHint(
            when (rule.method) {
                Progression.Method.REPS_THEN_WEIGHT -> "With 8 to 12 reps: add reps until every set has 12, then add weight."
                Progression.Method.WEIGHT -> "With 5 reps: add weight as soon as every set has 5. With 8 to 12, as soon as every set has 8."
            },
        )
        Text("After how many good workouts in a row")
        LabChoice(choices(1..3, rule.goodWorkouts), rule.goodWorkouts, { "$it" }, { onChange { rule -> rule.copy(goodWorkouts = it) } })
        Text("How much to add")
        val steps = (if (unit == WeightUnit.LB) listOf("1", "2.5", "5", "10", "20") else listOf("0.5", "1", "1.25", "2.5", "5", "10")).map { unit.toGrams(BigDecimal(it)) }
        val step = rule.stepG
        LabChips(listOf(null) + (steps + listOfNotNull(step)).distinct().sorted(), listOf(step), { it?.let(unit::text) ?: "Usual" }, { onChange { rule -> rule.copy(stepG = it) } })
        LabHint(
            if (step == null) "Usual is ${unit.text(unit.usualStepG)}. When your gym doesn't have that weight, you get the closest one it has."
            else "When your gym doesn't have that weight, you get the closest one it has.",
        )
    }
    LabCard(title = "When to go down") {
        Text("After how many workouts in a row below the least reps")
        val bad = rule.badWorkouts
        LabChips(listOf(null) + choices(1..4, bad ?: 1), listOf(bad), { it?.toString() ?: "Never" }, { onChange { rule -> rule.copy(badWorkouts = it) } })
        if (bad != null) {
            Text("How much to take off")
            LabChoice((listOf(50L, 100L, 150L, 200L) + rule.backOffTenths).distinct().sorted(), rule.backOffTenths, ::percent, { onChange { rule -> rule.copy(backOffTenths = it) } })
        }
    }
}

private fun choices(usual: IntRange, now: Int) = (usual + now).distinct().sorted()

private val Progression.Method.label
    get() = when (this) {
        Progression.Method.REPS_THEN_WEIGHT -> "Reps, then weight"
        Progression.Method.WEIGHT -> "Weight each time"
    }

private fun percent(tenths: Long) = "${BigDecimal(tenths).movePointLeft(1).stripTrailingZeros().toPlainString()}%"

/** The rule in words, such as for a line under a switch. */
fun Progression.text(unit: WeightUnit): String {
    val reps = if (method == Progression.Method.REPS_THEN_WEIGHT) "the most reps" else "the least reps"
    val times = if (goodWorkouts == 1) "" else " $goodWorkouts workouts in a row"
    val down = badWorkouts?.let { " Goes down ${percent(backOffTenths)} after $it bad ${if (it == 1) "workout" else "workouts in a row"}." }.orEmpty()
    return "Adds ${unit.text(stepG ?: unit.usualStepG)} once every set has $reps your program asks for$times.$down"
}
