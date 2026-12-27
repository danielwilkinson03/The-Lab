package com.thelab.workouts.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.FeaturePart
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.isCardio
import com.thelab.core.data.shownLoad
import com.thelab.core.data.toGrams
import com.thelab.core.isShown
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabMenuItem
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.NumberEntry
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.workouts.gym.PlatesLine
import com.thelab.workouts.gym.rememberWeightSteps
import com.thelab.workouts.program.countsReps
import com.thelab.workouts.program.label
import java.math.BigDecimal

internal val REPS_IN_RESERVE = FeaturePart("workouts.rir", "Reps in reserve", "How many more you could have done, asked after a set.")

/** A number that can be typed for a set. */
internal enum class SetField { WEIGHT, REPS, DISTANCE, MINUTES, SECONDS, INCLINE, LEVEL }

/** The ones a set of this exercise uses, the one to start with first. */
internal fun WorkoutExercise.fieldsOf(set: WorkoutSet): List<SetField> = when {
    isCardio -> listOfNotNull(SetField.MINUTES, SetField.SECONDS, SetField.DISTANCE.takeIf { exercise.tracking == Tracking.DISTANCE_TIME }) +
        cardioFields(exerciseId, exercise) + listOfNotNull(SetField.WEIGHT.takeIf { set.weightG != null && !isWeighted(exerciseId) })
    exercise.countsReps -> listOf(SetField.WEIGHT, SetField.REPS)
    exercise.tracking == Tracking.TIME -> listOf(SetField.MINUTES, SetField.SECONDS, SetField.WEIGHT)
    else -> listOf(SetField.DISTANCE, SetField.MINUTES, SetField.SECONDS, SetField.WEIGHT)
}

/** What there is to set for cardio besides time and distance. */
internal fun cardioFields(exerciseId: String, exercise: Exercise): List<SetField> = when {
    isWeighted(exerciseId) -> listOf(SetField.WEIGHT)
    exerciseId in TREADMILLS -> listOf(SetField.INCLINE)
    exercise.equipment == Equipment.MACHINE -> listOf(SetField.LEVEL, SetField.INCLINE)
    else -> emptyList()
}

private val TREADMILLS = setOf("std-treadmill-run", "std-treadmill-walk", "std-incline-treadmill-walk", "std-treadmill-intervals")

/** Cardio that is done with a weight. */
private fun isWeighted(exerciseId: String) = exerciseId == "std-ruck"

/** The numbers of one set while they are being typed. */
internal class SetTyping(
    val exercise: WorkoutExercise,
    val set: WorkoutSet,
    val unit: WeightUnit,
    val entries: Map<SetField, NumberEntry>,
    helped: MutableState<Boolean>,
    rir: MutableState<Long?>,
    distanceUnit: MutableState<DistanceUnit>,
    distanceStart: MutableState<String?>,
) {
    /** On a bodyweight exercise: the weight was taken off by a machine or band, instead of added. */
    var helped by helped
    var rir by rir
    var distanceUnit by distanceUnit
        private set
    private var distanceStart by distanceStart

    private fun typed(field: SetField) = entries.getValue(field).value

    val numbers: SetNumbers
        get() {
            val fields = exercise.fieldsOf(set)
            val minutes = typed(SetField.MINUTES)
            val seconds = typed(SetField.SECONDS)
            return SetNumbers(
                weightG = weight,
                reps = if (SetField.REPS in fields) typed(SetField.REPS)?.toLong() else set.reps,
                rirTenths = rir,
                seconds = when {
                    SetField.SECONDS !in fields -> set.seconds
                    minutes == null && seconds == null -> null
                    else -> (minutes?.toLong() ?: 0) * 60 + (seconds?.toLong() ?: 0)
                },
                distanceCm = if (SetField.DISTANCE in fields) distance else set.distanceCm,
                inclineTenths = if (SetField.INCLINE in fields) typed(SetField.INCLINE)?.tenths() else set.inclineTenths,
                levelTenths = if (SetField.LEVEL in fields) typed(SetField.LEVEL)?.tenths() else set.levelTenths,
            )
        }

    /** A saved number can be finer than the one on screen, so it is kept unless something else was typed. */
    val weight: Long?
        get() {
            val typed = typed(SetField.WEIGHT) ?: return null
            if (set.weightG != null && typed.compareTo(unit.shownLoad(set.weightG!!).abs()) == 0 && helped == set.weightG!! < 0) return set.weightG
            val grams = unit.toGrams(typed)
            return if (helped) -grams else grams
        }

    private val distance: Long?
        get() {
            val typed = typed(SetField.DISTANCE) ?: return null
            return set.distanceCm?.takeIf { typed.compareTo(distanceUnit.shown(it)) == 0 } ?: distanceUnit.toCm(typed)
        }

    /** A number that was typed keeps its digits, because the unit is often picked after it. The saved one is converted. */
    fun change(unit: DistanceUnit) {
        val untouched = set.distanceCm != null && distance == set.distanceCm
        distanceStart = if (untouched) unit.shown(set.distanceCm!!).toPlainString() else typed(SetField.DISTANCE)?.toPlainString()
        distanceUnit = unit
    }

    /** What has to be typed before the set can be logged. */
    val missing: SetField?
        get() {
            val numbers = numbers
            if (exercise.isCardio) return SetField.MINUTES.takeIf { numbers.distanceCm == null && (numbers.seconds ?: 0) == 0L }
            return when (exercise.exercise.tracking) {
                Tracking.WEIGHT_REPS, Tracking.BODYWEIGHT_REPS -> SetField.REPS.takeIf { numbers.reps == null }
                Tracking.TIME -> SetField.MINUTES.takeIf { (numbers.seconds ?: 0) == 0L }
                Tracking.DISTANCE_TIME -> SetField.DISTANCE.takeIf { numbers.distanceCm == null && (numbers.seconds ?: 0) == 0L }
            }
        }
}

/**
 * Starts from the numbers of [set], and again if those change, such as by a new weight that carries over from the set
 * before it. What was typed survives when Android closes the app.
 */
@Composable
internal fun rememberSetTyping(exercise: WorkoutExercise, set: WorkoutSet, unit: WeightUnit): SetTyping {
    val start = "${set.id} ${set.numbers}"
    val helped = rememberSaveable(start) { mutableStateOf((set.weightG ?: 0) < 0) }
    val rir = rememberSaveable(start) { mutableStateOf(set.rirTenths) }
    val distanceUnit = rememberSaveable(start) { mutableStateOf(set.distanceCm?.let { DistanceUnit.fitting(it, unit) } ?: usualDistance(exercise, unit)) }
    val distanceStart = rememberSaveable(start) { mutableStateOf(set.distanceCm?.let { distanceUnit.value.shown(it).toPlainString() }) }
    val entries = mapOf(
        SetField.WEIGHT to rememberNumberEntry(set.weightG?.let { unit.shownLoad(it).abs() }, maxDecimals = 2, maxDigits = 4, key = start),
        SetField.REPS to rememberNumberEntry(set.reps?.toBigDecimal(), maxDecimals = 0, maxDigits = 3, key = start),
        SetField.DISTANCE to rememberNumberEntry(distanceStart.value?.toBigDecimal(), maxDecimals = 2, maxDigits = 5, key = "$start ${distanceUnit.value}"),
        SetField.MINUTES to rememberNumberEntry(set.seconds?.let { BigDecimal(it / 60) }, maxDecimals = 0, maxDigits = 3, key = start),
        SetField.SECONDS to rememberNumberEntry(set.seconds?.let { BigDecimal(it % 60) }, maxDecimals = 0, maxDigits = 3, key = start),
        SetField.INCLINE to rememberNumberEntry(set.inclineTenths?.let { BigDecimal.valueOf(it, 1) }, maxDecimals = 1, maxDigits = 2, key = start),
        SetField.LEVEL to rememberNumberEntry(set.levelTenths?.let { BigDecimal.valueOf(it, 1) }, maxDecimals = 1, maxDigits = 3, key = start),
    )
    return remember(exercise, set, unit, entries) { SetTyping(exercise, set, unit, entries, helped, rir, distanceUnit, distanceStart) }
}

private fun BigDecimal.tenths() = movePointRight(1).toLong()

/** Runs, rides and rows are long. Carries and sleds are short. */
private fun usualDistance(exercise: WorkoutExercise, unit: WeightUnit): DistanceUnit {
    val (long, short) = DistanceUnit.choices(unit)
    return if (exercise.isCardio || exercise.exercise.equipment in setOf(Equipment.MACHINE, Equipment.BODYWEIGHT)) long else short
}

/** The number pad with everything that can be written down for a set. */
@Composable
internal fun SetEditor(
    typing: SetTyping, field: SetField, gymId: String?, onField: (SetField) -> Unit, onDone: () -> Unit,
    onType: (SetType) -> Unit, onRemove: () -> Unit,
) {
    val exercise = typing.exercise
    val tracking = exercise.exercise.tracking
    val bodyweight = tracking == Tracking.BODYWEIGHT_REPS
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${exercise.exercise.name}, ${exercise.nameOf(typing.set)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 2)
        TypeMenu(typing.set.type, onType, onRemove)
    }
    PlatesLine(exercise, typing.weight, gymId)
    if (bodyweight && field == SetField.WEIGHT) {
        LabChoice(listOf(false, true), typing.helped, { if (it) "Helped by" else "Added weight" }, { typing.helped = it })
    }
    if (field == SetField.DISTANCE) {
        val units = DistanceUnit.choices(typing.unit, exercise.isCardio)
        LabChoice(if (typing.distanceUnit in units) units else units + typing.distanceUnit, typing.distanceUnit, { it.label }, typing::change)
    }
    // More than four don't fit next to each other.
    val fields = exercise.fieldsOf(typing.set)
    for (row in fields.chunked(if (fields.size > 4) 3 else 4)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        for (one in row) {
            val label = when (one) {
                SetField.WEIGHT -> if (bodyweight) if (typing.helped) "Help" else "Added" else "Weight"
                SetField.REPS -> "Reps"
                SetField.DISTANCE -> "Distance"
                SetField.MINUTES -> "Min"
                SetField.SECONDS -> "Sec"
                SetField.INCLINE -> "Incline"
                SetField.LEVEL -> "Level"
            }
            val unit = when (one) {
                SetField.WEIGHT -> typing.unit.label
                SetField.DISTANCE -> typing.distanceUnit.label
                SetField.INCLINE -> "%"
                else -> null
            }
            LabNumberField(label, typing.entries.getValue(one), one == field, { onField(one) }, Modifier.weight(1f), unit)
        }
    }
    if (isShown(REPS_IN_RESERVE) && field == SetField.REPS) RirChips(typing.rir) { typing.rir = it }
    // Less help is more weight, which the other way around would only confuse.
    val steps = if (typing.helped) null else rememberWeightSteps(exercise, typing.weight, typing.unit, gymId)
    val step = when (field) {
        SetField.WEIGHT -> if (steps == null) typing.unit.step else steps.up
        SetField.REPS, SetField.MINUTES, SetField.LEVEL -> BigDecimal.ONE
        SetField.INCLINE -> BigDecimal("0.5")
        SetField.SECONDS -> BigDecimal(5)
        SetField.DISTANCE -> null
    }
    LabNumberPad(
        entry = typing.entries.getValue(field),
        action = if (typing.set.doneAt == null) "Log" else "Save",
        onAction = { typing.missing?.let(onField) ?: onDone() },
        step = step,
        stepDown = if (field == SetField.WEIGHT && steps != null) steps.down else step,
    )
}

/** How many more reps were possible. Tapping the chosen one again clears it. */
@Composable
internal fun RirChips(chosen: Long?, onChange: (Long?) -> Unit) {
    LabHint("How many more could you have done?")
    val options = ((0L..5L).map { it * 10 } + listOfNotNull(chosen)).distinct().sorted()
    LabChips(options, setOfNotNull(chosen), ::rirText, { onChange(it.takeIf { it != chosen }) }, inOneRow = true)
}

private val SetType.icon: Int
    get() = when (this) {
        SetType.WORKING -> LabIcons.lift
        SetType.WARM_UP -> LabIcons.burned
        SetType.DROP -> LabIcons.drop
        SetType.REST_PAUSE -> LabIcons.timer
    }

@Composable
private fun TypeMenu(type: SetType, onType: (SetType) -> Unit, onRemove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = "Type of set: ${type.label}" }) { Text(type.label) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (option in SetType.entries) {
                LabMenuItem(option.label, option.icon, onClick = {
                    open = false
                    if (option != type) onType(option)
                })
            }
            LabMenuItem("Remove this set", LabIcons.delete, onClick = {
                open = false
                onRemove()
            })
        }
    }
}
