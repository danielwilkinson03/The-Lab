package com.thelab.food.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.FeaturePart
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.withPlanned
import com.thelab.core.isShown
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.food.library.Food
import com.thelab.food.library.Measure
import com.thelab.food.library.Portion
import com.thelab.food.library.Serving
import com.thelab.food.library.isUnit
import com.thelab.food.library.units
import com.thelab.food.log.inSentence
import com.thelab.food.log.rememberFoodLog
import com.thelab.food.log.rememberNow
import com.thelab.food.log.shortName
import com.thelab.food.log.watch
import com.thelab.food.plan.plannedMeals
import com.thelab.food.plan.upToDate
import com.thelab.food.targets.TARGETS_PART
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/* Works out how much of a food takes up what is left of a day's calories, protein or carbs. */

val FILL_PART = FeaturePart("food.fill", "Fill what's left", "How much of a food reaches your protein, carbs or calories")

/** The [portion] of a food that takes up what is [left]. */
internal data class Fill(val left: Left, val portion: Portion)

/**
 * One [Fill] for protein, carbs and calories each. Leaves out what is already reached, has no target or isn't known,
 * and what this food has too little of to be worth eating for.
 *
 * @param serving the one chosen on the page. Weighed foods are worked out in grams unless another unit is chosen.
 */
internal fun DayFood.fills(food: Food, serving: Serving): List<Fill> {
    val unit = if (serving.isUnit || food.measure == Measure.SERVINGS) serving else food.measure.units.first()
    val lines = left().associateBy { it.nutrient }
    return listOf(Nutrient.PROTEIN, Nutrient.CARBS, Nutrient.ENERGY).mapNotNull { n ->
        val line = lines.getValue(n)
        if (line.left == null || line.left.signum() <= 0) return@mapNotNull null
        val left = n.of(targets!!)!! - (n.of(this.food.totals) ?: 0)
        val portion = food.portionWith(n, left, unit) ?: return@mapNotNull null
        Fill(line, portion)
    }
}

/** Protein is rounded up, because it is there to be reached. Carbs and calories are rounded down, so they never go over. */
private fun Food.portionWith(nutrient: Nutrient, left: Long, unit: Serving): Portion? {
    val each = nutrient.of(nutrients)?.takeIf { it > 0 } ?: return null
    val decimals = if (measure != Measure.SERVINGS && unit.size.compareTo(BigDecimal.ONE) == 0) 0 else 1
    val rounding = if (nutrient == Nutrient.PROTEIN) RoundingMode.UP else RoundingMode.DOWN
    val amount = (BigDecimal(left) * per).divide(BigDecimal(each) * unit.size, decimals, rounding)
    val most = if (measure == Measure.SERVINGS) MOST_SERVINGS else MOST_GRAMS
    return Portion(this, amount, unit).takeIf { it.canBeLogged && it.size <= most }
}

/** The day once [portion] is logged too, exactly as the Today screen will show it. */
internal fun DayFood.plus(portion: Nutrients): DayFood {
    fun sum(n: Nutrient) = listOfNotNull(n.of(food.totals), n.of(portion)).takeIf { it.isNotEmpty() }?.sum()
    return copy(
        food = food.copy(
            entries = food.entries + 1,
            totals = Nutrients(sum(Nutrient.ENERGY), sum(Nutrient.PROTEIN), sum(Nutrient.CARBS), sum(Nutrient.FAT), sum(Nutrient.FIBER)),
            unknown = Nutrient.entries.associateWith { (food.unknown[it] ?: 0) + if (it.of(portion) == null) 1 else 0 }.filterValues { it > 0 },
        ),
    )
}

/** Such as "Protein: 42.0 g left. After this: calories 310 kcal over, fat 5.0 g over." Calories are always there. */
internal fun DayFood.explain(fill: Fill): String {
    val after = plus(fill.portion.nutrients).left().filter {
        it.nutrient != fill.left.nutrient && (it.nutrient == Nutrient.ENERGY || (it.left?.signum() ?: 0) < 0)
    }
    val now = "${fill.left.label}: ${fill.left.text}."
    return if (after.isEmpty()) now else "$now After this: ${after.joinToString { "${it.label.lowercase()} ${it.text}" }}."
}

/**
 * What is left on [day], for [FillChoices]. `null` when there are no targets, or while either piece is hidden.
 *
 * @param plan for food that is being planned, so what is planned already takes up its share.
 */
@Composable
internal fun watchLeft(day: LocalDate, plan: Boolean): DayFood? {
    val log = rememberFoodLog()
    // Without it, food can still be logged, so a problem reading it is not worth a message here.
    val shown = watch("left-$day-$plan", { Triple(rev, dayFood(day), if (plan) plannedMeals(day) else emptyList()) }) { (_, day, planned) ->
        day.copy(food = day.food.withPlanned(log.upToDate(planned).flatMap { it.entries }))
    }.value
    return shown?.takeIf { it.targets != null && isShown(TARGETS_PART) && isShown(FILL_PART) }
}

/** One tap fills in the amount. Shows nothing when this food can't fill anything. */
@Composable
internal fun FillChoices(day: DayFood, food: Food, serving: Serving, chosen: Portion?, onChoose: (Portion) -> Unit) {
    val fills = day.fills(food, serving)
    if (fills.isEmpty()) return
    val selected = fills.filter { chosen != null && it.portion.size.compareTo(chosen.size) == 0 }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LabHint("Fill what's left ${day.food.day.shortName(rememberNow().toLocalDate()).inSentence().let { if (it.first().isLowerCase()) it else "on $it" }}")
        LabChips(fills, selected, label = { "${it.left.label} · ${it.portion.describe()}" }, onTap = { onChoose(it.portion) })
        selected.firstOrNull()?.let { LabHint(day.explain(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    }
}

/** Nobody eats this much of one food to reach a target. */
private val MOST_GRAMS = BigDecimal(2_000)
private val MOST_SERVINGS = BigDecimal(20)
