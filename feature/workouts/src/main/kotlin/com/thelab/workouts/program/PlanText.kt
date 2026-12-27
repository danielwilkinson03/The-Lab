package com.thelab.workouts.program

import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.shownLoad
import com.thelab.core.data.tidy
import com.thelab.workouts.session.distanceText
import com.thelab.workouts.session.machineTexts
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** What a set aims for: "8–12 reps · 2 in reserve", "5 or more reps · 85%", "1:30". Empty when nothing is planned. */
fun PlannedSet.targetText(unit: WeightUnit): String = targets(unit, "${repsText()} ${if (repsMin == 1L && repsMax == 1L) "rep" else "reps"}")

/** From here on, a distance is a run or a ride. */
private const val LONG_CM = 40_000L

private fun PlannedSet.targets(unit: WeightUnit, reps: String): String = listOfNotNull(
    reps.takeIf { repsText() != null },
    // A carry is planned in meters, and a run in what the owner counts in.
    distanceCm?.let { if (it < LONG_CM) "${plain(it, 2)} m" else distanceText(it, unit) },
    seconds?.let(::timeText),
    weightG?.let { "${unit.shownLoad(it).toPlainString()} ${unit.name.lowercase()}" },
    percentTenths?.let { "${plain(it, 1)}%" },
    rirTenths?.let { "${plain(it, 1)} in reserve" },
    *machineTexts(inclineTenths, levelTenths).toTypedArray(),
).joinToString(" · ")

private fun PlannedSet.repsText(): String? {
    val (min, max) = tidy().let { it.repsMin to it.repsMax }
    return when {
        min == null -> max?.let { "up to $it" }
        max == null -> "$min or more"
        min == max -> "$min"
        else -> "$min–$max"
    }
}

/** "45 s" or "1:30". */
internal fun timeText(seconds: Long) = if (seconds < 60) "$seconds s" else "%d:%02d".format(Locale.US, seconds / 60, seconds % 60)

/** 825 with 1 decimal is "82.5". */
private fun plain(value: Long, decimals: Int): String = BigDecimal.valueOf(value, decimals).stripTrailingZeros().toPlainString()

/** "3 × 8–12 · 2 in reserve + drop set 10" */
internal fun SetBlock.text(unit: WeightUnit): String {
    val first = sets.first()
    val target = first.targets(unit, first.repsText().orEmpty())
    val lead = if (target.isEmpty()) if (count == 1) "1 set" else "$count sets" else "$count × $target"
    val rest = sets.drop(1).map { "${it.type.label.lowercase()} ${it.targets(unit, it.repsText().orEmpty())}".trim() }
    return (listOf(if (first.type == SetType.WORKING) lead else "${first.type.label} $lead") + rest).joinToString(" + ")
}

internal fun PlannedExercise.setsText(unit: WeightUnit): String = sets.blocks().joinToString("\n") { it.text(unit) }.ifEmpty { "No sets yet" }

val SetType.label: String
    get() = when (this) {
        SetType.WORKING -> "Working set"
        SetType.WARM_UP -> "Warm-up"
        SetType.DROP -> "Drop set"
        SetType.REST_PAUSE -> "Rest-pause set"
    }

internal val DayOfWeek.short: String get() = getDisplayName(TextStyle.SHORT, Locale.US)

internal val DayOfWeek.long: String get() = getDisplayName(TextStyle.FULL, Locale.US)

/** "Mon, Thu · week 2" */
internal fun Routine.whenText(): String =
    listOfNotNull(weekdays.sorted().joinToString { it.short }.ifEmpty { "No day yet" }, week?.let { "week $it" }).joinToString(" · ")

/** "Superset with Cable fly", or `null` when it is done on its own. */
internal fun Routine.supersetText(exercise: PlannedExercise): String? {
    val others = exercises.filter { it.superset != null && it.superset == exercise.superset && it.id != exercise.id }
    return others.takeIf { it.isNotEmpty() }?.joinToString(prefix = "Superset with ") { it.exercise.name }
}
