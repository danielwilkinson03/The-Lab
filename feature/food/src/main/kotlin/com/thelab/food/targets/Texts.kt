package com.thelab.food.targets

import com.thelab.core.data.Burned
import com.thelab.core.data.Goal
import com.thelab.core.data.LoggedWeek
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.shown
import com.thelab.core.data.shownPace
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

internal val Goal.Phase.label get() = when (this) {
    Goal.Phase.BULK -> "Bulk"
    Goal.Phase.MAINTAIN -> "Maintain"
    Goal.Phase.CUT -> "Cut"
}

/** Such as "2,750 kcal". */
internal fun kcal(cal: Long) = "%,d kcal".format(Locale.US, Nutrient.ENERGY.shown(cal).toLong())

/** Such as "160 g", or "162.5 g" when it isn't whole. */
internal fun Nutrient.grams(mg: Long) = "${shown(mg).stripTrailingZeros().toPlainString()} g"

/** Such as "160 g protein, 330 g carbs, 80 g fat", leaving out what has no target. */
internal fun Nutrients.macros() = listOfNotNull(
    proteinMg?.let { "${Nutrient.PROTEIN.grams(it)} protein" },
    carbsMg?.let { "${Nutrient.CARBS.grams(it)} carbs" },
    fatMg?.let { "${Nutrient.FAT.grams(it)} fat" },
).joinToString(", ")

internal val WeightUnit.label get() = name.lowercase()

/** Such as "174.2 lb". */
internal fun WeightUnit.text(grams: Long) = "${shown(grams).toPlainString()} $label"

/** Such as "gain 0.5 lb a week". */
internal fun Goal.paceText(unit: WeightUnit): String {
    val pace = weeklyChangeG?.let(unit::shownPace) ?: return if (phase == Goal.Phase.MAINTAIN) "hold your weight" else "no pace set"
    val size = "${pace.abs().stripTrailingZeros().toPlainString()} ${unit.label} a week"
    return if (pace.signum() == 0) "hold your weight" else if (pace.signum() > 0) "gain $size" else "lose $size"
}

/** Such as "Apr 4", or "Apr 4, 2030" in another year. */
internal fun LocalDate.text(today: LocalDate): String = when {
    this == today -> "today"
    year == today.year -> format(DateTimeFormatter.ofPattern("MMM d", Locale.US))
    else -> format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US))
}

/** The whole sum in words, so the number never has to be taken on trust. */
internal fun Burned.reason(unit: WeightUnit): String {
    val days = ChronoUnit.DAYS.between(from, to) + 1
    val change = unit.shown(weightChangeG)
    val moved = when (change.signum()) {
        1 -> "gained about ${unit.text(weightChangeG)}"
        -1 -> "lost about ${unit.text(-weightChangeG)}"
        else -> "held your weight"
    }
    val worth = if (unit == WeightUnit.LB) "A pound is worth about 3,500 kcal." else "A kilogram is worth about 7,700 kcal."
    return "Over the last $days days you ate about ${kcal(eatenPerDayCal)} a day and $moved. $worth"
}

/** Such as "Mar 2 to Mar 8: food on 4 of 7 days, 2 weigh-ins". */
internal fun LoggedWeek.text(today: LocalDate): String {
    val weighIns = if (weighInDays == 1) "1 weigh-in" else "$weighInDays weigh-ins"
    return "${from.text(today)} to ${to.text(today)}: food on $foodDays of 7 days, $weighIns"
}

/** [part] of [whole] as a percentage with up to two decimals, such as "0.25%". */
internal fun percent(part: Long, whole: Long) =
    BigDecimal(part * 100).divide(BigDecimal(whole), 2, RoundingMode.HALF_UP).abs().stripTrailingZeros().toPlainString() + "%"
