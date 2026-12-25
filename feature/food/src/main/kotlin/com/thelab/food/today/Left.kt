package com.thelab.food.today

import com.thelab.core.data.DayStatus
import com.thelab.core.data.DayType
import com.thelab.core.data.FoodDay
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.Reader
import com.thelab.core.data.dayTargets
import com.thelab.core.data.foodDays
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

/* What is left to eat, for the Today screen and the Home Screen widget alike. */

/** A day's food and the targets that applied on it. */
internal data class DayFood(val food: FoodDay, val targets: Nutrients?, val type: DayType? = null, val shiftCal: Long = 0)

internal fun Reader.dayFood(today: LocalDate) = dayTargets(today).let { DayFood(foodDays(today, today).single(), it?.nutrients, it?.type, it?.shiftCal ?: 0) }

/**
 * One nutrient of a day. [eaten] and [target] are rounded as in the food log, so that [left] is always exactly the
 * difference between the two numbers shown there.
 *
 * @property eaten `null` when something was eaten but no entry has a value.
 * @property isLeast the real amount eaten may be higher.
 */
internal data class Left(val nutrient: Nutrient, val eaten: BigDecimal?, val target: BigDecimal?, val isLeast: Boolean) {
    private val unit = if (nutrient == Nutrient.ENERGY) "kcal" else "g"

    /** Negative once past the target. `null` without a target or without a known amount. */
    val left: BigDecimal? = if (eaten == null || target == null) null else target - eaten

    val label = if (nutrient == Nutrient.ENERGY) "Calories" else nutrient.name.lowercase().replaceFirstChar(Char::uppercase)

    /** The size of what is left or over, or what was eaten when there is no target. */
    val number: String? = (left ?: eaten)?.abs()?.let(::format)

    /** What [number] is, such as "kcal left". */
    val meaning = "$unit ${if (left == null) "eaten" else if (left.signum() < 0) "over" else "left"}"

    /** Eating more than is known makes less left, and more over or eaten. */
    val isMost = isLeast && left != null && left.signum() >= 0

    /** Such as "42.3 g left", "up to 42.3 g left" or "at least 5.0 g over". */
    val text = if (number == null) "not known" else "${if (isMost) "up to " else if (isLeast) "at least " else ""}$number $meaning"

    /** For the widget, where words like "up to" would be cut off: such as "42.3", "≤ 42.3" or "≥ 5.0". */
    val short = if (number == null) "–" else "${if (isMost) "≤ " else if (isLeast) "≥ " else ""}$number"

    /** Such as "1,650 of 2,500 kcal eaten". `null` when either is missing. */
    val eatenText = if (left == null) null else "${format(eaten!!)} of ${format(target!!)} $unit eaten"

    /** How full the bar is, from 0 to 1. */
    val share = if (left == null || target!!.signum() == 0) 0f else (eaten!!.toFloat() / target.toFloat()).coerceIn(0f, 1f)

    private fun format(value: BigDecimal) = "%,.${value.scale()}f".format(Locale.US, value)
}

/** Calories, protein, carbs and fat, in that order. */
internal fun DayFood.left(): List<Left> = listOf(Nutrient.ENERGY, Nutrient.PROTEIN, Nutrient.CARBS, Nutrient.FAT).map { n ->
    // Nothing logged is not a known zero, but until something is, the whole target is left.
    val eaten = n.of(food.totals) ?: 0L.takeIf { food.entries == 0 && targets?.let(n.of) != null }
    Left(
        n, eaten?.let { n.shown(it) }, targets?.let(n.of)?.let { n.shown(it) },
        isLeast = food.status == DayStatus.PARTIAL || n in food.unknown,
    )
}
