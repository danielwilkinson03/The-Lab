package com.thelab.food.today

import com.thelab.core.data.DayStatus
import com.thelab.core.data.FoodDay
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.food.library.Food
import com.thelab.food.library.FoodOrigin
import com.thelab.food.library.Measure
import com.thelab.food.library.Serving
import com.thelab.food.library.units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.random.Random

class FillTest {
    private val targets = Nutrients(2_500_000, 160_000, 300_000, 80_000, null)
    private val grams = Measure.GRAMS.units[0]
    private val ounces = Measure.GRAMS.units[1]
    private val cup = Serving("1 cup", BigDecimal(140))
    private val chicken = food(Nutrients(165_000, 31_000, 0, 3_600, 0), listOf(cup))

    private fun food(nutrients: Nutrients, servings: List<Serving> = emptyList(), measure: Measure = Measure.GRAMS, per: Int = 100) =
        Food("test", "Test food", null, FoodOrigin.LAB, measure, BigDecimal(per), nutrients, servings)

    private fun day(eaten: Nutrients, targets: Nutrients? = this.targets, entries: Int = 2, unknown: Map<Nutrient, Int> = emptyMap()) =
        DayFood(FoodDay(LocalDate.parse("2031-04-05"), DayStatus.LOGGED, entries, eaten, unknown), targets)

    private fun texts(fills: List<Fill>) = fills.map { "${it.left.label} ${it.portion.describe()}" }

    private val evening = day(Nutrients(2_000_000, 118_000, 250_000, 78_000, null))

    @Test
    fun worksOutHowMuchReachesEachTarget() {
        assertEquals(listOf("Protein 136 g", "Calories 303 g"), texts(evening.fills(chicken, grams)))
        val rice = food(Nutrients(130_000, 2_690, 28_170, 280, null))
        assertEquals(listOf("Protein 1562 g", "Carbs 177 g", "Calories 384 g"), texts(evening.fills(rice, grams)))
    }

    @Test
    fun usesGramsUnlessAnotherUnitIsChosen() {
        assertEquals("Protein 136 g", texts(evening.fills(chicken, cup)).first())
        assertEquals("Protein 4.8 oz", texts(evening.fills(chicken, ounces)).first())
        val bar = Serving("1 bar", BigDecimal.ONE)
        val bars = food(Nutrients(210_000, 20_000, 23_000, 7_000, null), listOf(bar), Measure.SERVINGS, per = 1)
        assertEquals(listOf("Protein 2.1 × 1 bar", "Carbs 2.1 × 1 bar", "Calories 2.3 × 1 bar"), texts(evening.fills(bars, bar)))
    }

    @Test
    fun leavesOutWhatCannotBeFilled() {
        val none = emptyList<Fill>()
        assertEquals(none, day(Nutrients(2_500_000, 170_000, 300_000, 0, null)).fills(chicken, grams))
        assertEquals(none, evening.copy(targets = null).fills(chicken, grams))
        assertEquals(none, evening.fills(food(Nutrients.UNKNOWN), grams))
        // Two kilos of cucumber is no way to reach a target.
        assertEquals(none, evening.fills(food(Nutrients(15_000, 700, 2_200, 100, 500)), grams))
        // Nothing eaten so far has a known amount of protein, so what is left isn't known either.
        val unknown = day(Nutrients(2_000_000, null, 250_000, 0, null), unknown = mapOf(Nutrient.PROTEIN to 2))
        assertEquals(listOf("Calories 303 g"), texts(unknown.fills(chicken, grams)))
    }

    @Test
    fun beforeAnythingIsLoggedTheWholeTargetIsLeft() =
        assertEquals(listOf("Protein 517 g", "Calories 1515 g"), texts(day(Nutrients.UNKNOWN, entries = 0).fills(chicken, grams)))

    @Test
    fun saysWhatItDoesToTheRestOfTheDay() {
        val (protein, calories) = evening.fills(chicken, grams)
        assertEquals("Protein: 42.0 g left. After this: calories 276 kcal left, fat 2.9 g over.", evening.explain(protein))
        assertEquals("Calories: 500 kcal left. After this: protein 51.9 g over, fat 8.9 g over.", evening.explain(calories))
        val gaps = evening.copy(food = evening.food.copy(unknown = mapOf(Nutrient.PROTEIN to 1)))
        assertEquals("Protein: up to 42.0 g left. After this: calories 276 kcal left, fat 2.9 g over.", gaps.explain(protein.copy(left = gaps.left()[1])))
    }

    @Test
    fun reachesProteinAndNeverGoesOverCaloriesOrCarbs() {
        val random = Random(1)
        repeat(2_000) {
            val food = food(Nutrients(random.nextLong(900_000), random.nextLong(90_000), random.nextLong(90_000), 0, 0), listOf(cup))
            val day = day(Nutrients(random.nextLong(3_000_000), random.nextLong(200_000), random.nextLong(400_000), 0, 0))
            for (fill in day.fills(food, listOf(grams, ounces, cup).random(random))) {
                val left = day.plus(fill.portion.nutrients).left().single { it.nutrient == fill.left.nutrient }.left!!
                if (fill.left.nutrient == Nutrient.PROTEIN) assertTrue("$fill leaves $left", left.signum() <= 0)
                else assertTrue("$fill leaves $left", left.signum() >= 0)
            }
        }
    }
}
