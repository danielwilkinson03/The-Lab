package com.thelab.food.library

import com.thelab.core.data.Nutrients
import java.math.BigDecimal
import java.math.RoundingMode

/** An amount of a food that the owner chose, such as 1.5 of "1 cup" or 140 of "g". */
data class Portion(val food: Food, val amount: BigDecimal, val serving: Serving) {
    /** In the food's [Measure]. */
    val size: BigDecimal get() = amount * serving.size

    val nutrients: Nutrients get() = food.nutrients(size)

    /** For `FoodEntry.weightMg`. `null` when the weight isn't known, such as a drink measured in milliliters. */
    val weightMg: Long?
        get() = if (food.measure == Measure.GRAMS) size.movePointRight(3).setScale(0, RoundingMode.HALF_UP).toLong() else null

    /** False for a slip such as 5000 cups. A record with numbers this large would be refused. */
    val canBeLogged: Boolean
        get() = amount.signum() > 0 && size <= LARGEST && with(nutrients) {
            listOfNotNull(energyCal, proteinMg, carbsMg, fatMg, fiberMg).all { it <= 100_000_000 }
        }

    /** Such as "1 cup (140 g)", "2 × 1 cup (280 g)" or "150 g". */
    fun describe(): String {
        val count = amount.short()
        if (serving.isUnit) return "$count ${serving.label}"
        val eaten = if (amount.compareTo(BigDecimal.ONE) == 0) serving.label else "$count × ${serving.label}"
        return if (food.measure == Measure.SERVINGS) eaten else "$eaten (${size.short()} ${food.measure.unit})"
    }

    private companion object {
        val LARGEST = BigDecimal(100_000)
    }
}

/** What to start from when the owner hasn't had this food before: one of its own servings, or 100 g. */
fun Food.usualPortion(): Portion =
    servings.firstOrNull()?.let { Portion(this, BigDecimal.ONE, it) } ?: Portion(this, BigDecimal(100), measure.units.first())

/** Its own servings, then the units that work for any food measured this way. */
val Food.choices: List<Serving> get() = servings + measure.units

/** Plain units, typed as a number rather than counted. The first one is the measure itself. */
val Measure.units: List<Serving>
    get() = when (this) {
        Measure.GRAMS -> GRAM_UNITS
        Measure.MILLILITERS -> MILLILITER_UNITS
        Measure.SERVINGS -> SERVING_UNITS
    }

internal fun Serving.isSameAs(other: Serving) = label == other.label && size.compareTo(other.size) == 0

val Serving.isUnit: Boolean get() = Measure.entries.any { it.units.any(::isSameAs) }

private val GRAM_UNITS = listOf(Serving("g", BigDecimal.ONE), Serving("oz", BigDecimal("28.349523")))
private val MILLILITER_UNITS = listOf(Serving("ml", BigDecimal.ONE), Serving("fl oz", BigDecimal("29.573530")))
private val SERVING_UNITS = listOf(Serving("serving", BigDecimal.ONE))

/** At most one decimal, and none when it would be a zero. */
internal fun BigDecimal.short(): String =
    setScale(if (this < BigDecimal.TEN) 2 else 1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
