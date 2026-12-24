package com.thelab.workouts

import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.shownLoad
import java.math.BigDecimal
import java.math.RoundingMode

/** What was done in a set: "80 kg × 8", "+10 kg × 5", "12 reps", "1:30" or "40 m with 32 kg". */
internal fun WorkoutSet.text(tracking: Tracking, unit: WeightUnit): String {
    val load = weightG?.takeIf { it != 0L }?.let { if (tracking == Tracking.BODYWEIGHT_REPS) unit.addedText(it) else unit.loadText(it) }
    val amount = listOfNotNull(distanceCm?.let(unit::distanceText), seconds?.let(::timeText)).joinToString(" in ")
    return when {
        reps != null && load != null -> "$load × $reps"
        reps != null -> if (reps == 1L) "1 rep" else "$reps reps"
        load != null -> "$amount with $load"
        else -> amount
    }
}

/** Such as "2 in reserve". */
internal fun WorkoutSet.reserveText(): String? = rirTenths?.let { "${tenths(it)} in reserve" }

internal fun WeightUnit.loadText(grams: Long) = "${shownLoad(grams).toPlainString()} ${name.lowercase()}"

/** What was added to the body, or taken off it by a machine or band. */
internal fun WeightUnit.addedText(grams: Long) = when {
    grams > 0 -> "+${loadText(grams)}"
    grams < 0 -> "−${loadText(-grams)}"
    else -> "Bodyweight"
}

/** "45 s", "1:30" or "1:02:05". */
internal fun timeText(seconds: Long): String {
    val (hours, minutes, rest) = Triple(seconds / 3600, seconds / 60 % 60, seconds % 60)
    return when {
        hours > 0 -> "%d:%02d:%02d".format(hours, minutes, rest)
        minutes > 0 -> "%d:%02d".format(minutes, rest)
        else -> "$rest s"
    }
}

/** Meters and kilometers, or yards and miles for someone who lifts in pounds. */
internal fun WeightUnit.distanceText(centimeters: Long): String = when (this) {
    WeightUnit.KG -> if (centimeters < 100_000) "${divided(centimeters, "100", 0)} m" else "${divided(centimeters, "100000", 2)} km"
    WeightUnit.LB -> if (centimeters < 40_000) "${divided(centimeters, "91.44", 0)} yd" else "${divided(centimeters, "160934.4", 2)} mi"
}

private fun tenths(value: Long) = divided(value, "10", 1)

private fun divided(value: Long, by: String, decimals: Int): String =
    BigDecimal(value).divide(BigDecimal(by), decimals, RoundingMode.HALF_UP).stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }.toPlainString()
