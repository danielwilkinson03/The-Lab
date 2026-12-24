package com.thelab.workouts.session

import com.thelab.core.data.PlannedSet
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.doneSets
import com.thelab.core.data.goesOn
import com.thelab.core.data.shownLoad
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

internal val WeightUnit.label get() = name.lowercase()

internal val SetType.label
    get() = when (this) {
        SetType.WORKING -> "Working set"
        SetType.WARM_UP -> "Warm-up"
        SetType.DROP -> "Drop set"
        SetType.REST_PAUSE -> "Rest-pause"
    }

/** Such as "80 kg". On a bodyweight exercise it says what was added or helped: "+10 kg", "−20 kg". */
internal fun WeightUnit.loadText(grams: Long, bodyweight: Boolean): String {
    val number = shownLoad(grams).abs().toPlainString()
    val sign = if (grams < 0) "−" else if (bodyweight) "+" else ""
    return "$sign$number $label"
}

/** Such as "0:45", "20:00" or "1:05:00". */
internal fun timeText(seconds: Long): String {
    val hours = seconds / 3600
    return if (hours > 0) "%d:%02d:%02d".format(Locale.US, hours, seconds % 3600 / 60, seconds % 60) else "%d:%02d".format(Locale.US, seconds / 60, seconds % 60)
}

internal enum class DistanceUnit(val label: String, val cm: BigDecimal) {
    KM("km", BigDecimal(100_000)),
    M("m", BigDecimal(100)),
    MI("mi", BigDecimal("160934.4")),
    FT("ft", BigDecimal("30.48"));

    fun shown(distanceCm: Long): BigDecimal = BigDecimal(distanceCm).divide(cm, 2, RoundingMode.HALF_UP).stripTrailingZeros()

    fun toCm(typed: BigDecimal): Long = (typed * cm).setScale(0, RoundingMode.HALF_UP).toLong()

    companion object {
        /** The two that go with the owner's weight unit, the long one first. */
        fun choices(unit: WeightUnit) = if (unit == WeightUnit.KG) listOf(KM, M) else listOf(MI, FT)

        fun fitting(distanceCm: Long, unit: WeightUnit) = choices(unit).let { (long, short) -> if (BigDecimal(distanceCm) * BigDecimal(4) >= long.cm) long else short }
    }
}

internal fun distanceText(cm: Long, unit: WeightUnit) = DistanceUnit.fitting(cm, unit).let { "${it.shown(cm).toPlainString()} ${it.label}" }

/** Such as "1" or "1.5". */
internal fun rirText(tenths: Long): String = BigDecimal(tenths).movePointLeft(1).stripTrailingZeros().toPlainString()

/** Everything that was written down for a set except reps in reserve: "80 kg × 8", "+10 kg × 5", "12 reps", "400 m in 1:30". */
internal fun WorkoutSet.text(tracking: Tracking, unit: WeightUnit): String {
    val bodyweight = tracking == Tracking.BODYWEIGHT_REPS
    val weight = weightG?.takeIf { !bodyweight || it != 0L }?.let { unit.loadText(it, bodyweight) }
    val work = when (tracking) {
        Tracking.WEIGHT_REPS, Tracking.BODYWEIGHT_REPS -> reps?.let { if (weight == null) if (it == 1L) "1 rep" else "$it reps" else "$it" }
        Tracking.TIME -> seconds?.let(::timeText)
        Tracking.DISTANCE_TIME -> listOfNotNull(distanceCm?.let { distanceText(it, unit) }, seconds?.let(::timeText)).joinToString(" in ").ifEmpty { null }
    }
    return listOfNotNull(weight, work).joinToString(" × ").ifEmpty { "–" }
}

/** Such as "Last time, Dec 20: 80 kg × 10, 9, 8". The weight is only repeated when it changes. */
internal fun LastTime.text(tracking: Tracking, unit: WeightUnit, today: LocalDate): String {
    val shown = sets.filter { it.type != SetType.WARM_UP }.ifEmpty { sets }
    val parts = shown.mapIndexed { i, set ->
        val same = i > 0 && set.weightG != null && set.weightG == shown[i - 1].weightG && set.reps != null
        if (same) "${set.reps}" else set.text(tracking, unit)
    }
    return "Last time, ${day.shortText(today)}: ${parts.joinToString(", ")}"
}

internal fun LocalDate.shortText(today: LocalDate): String = when (ChronoUnit.DAYS.between(this, today)) {
    0L -> "today"
    1L -> "yesterday"
    else -> format(if (year == today.year) DAY else DAY_AND_YEAR)
}

private val DAY = DateTimeFormatter.ofPattern("MMM d", Locale.US)
private val DAY_AND_YEAR = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

/** What the program asks for, such as "8–12 reps, 2 in reserve". `null` when it leaves everything open. */
internal fun PlannedSet.aim(unit: WeightUnit): String? {
    val reps = when {
        repsMin != null && repsMax == null -> "$repsMin or more reps"
        repsMin == null && repsMax != null -> "up to $repsMax reps"
        repsMin != repsMax -> "$repsMin–$repsMax reps"
        repsMin != null -> if (repsMin == 1L) "1 rep" else "$repsMin reps"
        else -> null
    }
    return listOfNotNull(
        percentTenths?.let { "${rirText(it)}%" },
        weightG?.let { unit.loadText(it, bodyweight = false) },
        reps,
        distanceCm?.let { distanceText(it, unit) },
        seconds?.let(::timeText),
        rirTenths?.let { "${rirText(it)} in reserve" },
    ).joinToString(", ").ifEmpty { null }
}

/** One line for the whole exercise, when all working sets ask for the same. Otherwise each set says it. */
internal fun WorkoutExercise.sharedAim(unit: WeightUnit): String? {
    val plans = sets.filter { it.type == SetType.WORKING }.mapNotNull { it.plan }.distinct()
    val aim = plans.singleOrNull()?.aim(unit)
    return aim?.takeIf { sets.all { it.plan == null || it.type == SetType.WORKING || it.plan?.aim(unit) == null } }
}

/** Such as "5 of 18 sets done". A drop set counts with the set it goes on from. */
internal fun Workout.progressText(): String {
    val all = exercises.flatMap { it.sets }.count { !it.type.goesOn }
    val done = doneSets.count { (_, set) -> !set.type.goesOn }
    return if (all == 0) "No sets yet" else "$done of $all sets done"
}

internal fun Workout.doneText(): String = doneSets.count { (_, set) -> !set.type.goesOn }.let { if (it == 1) "1 set" else "$it sets" }

/** Such as "1 h 5 min". */
internal fun lengthText(from: OffsetDateTime, to: OffsetDateTime): String {
    val minutes = Duration.between(from, to).toMinutes().coerceAtLeast(0)
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}
