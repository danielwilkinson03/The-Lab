package com.thelab.food.library

import com.thelab.core.data.Nutrients
import com.thelab.food.looksWrong
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortionTest {
    private val cup = Serving("1 cup", BigDecimal("140"))
    private val rice = Food(
        "test-rice", "Test rice", null, FoodOrigin.LAB, Measure.GRAMS, BigDecimal(100),
        Nutrients(130_000, 2_690, 28_170, 280, null), listOf(cup),
    )

    private fun portion(amount: String, serving: Serving = cup, food: Food = rice) = Portion(food, BigDecimal(amount), serving)

    @Test
    fun addsUpAPortion() {
        assertEquals(Nutrients(273_000, 5_649, 59_157, 588, null), portion("1.5").nutrients)
        assertEquals(210_000L, portion("1.5").weightMg)
        assertNull(portion("1", food = rice.copy(measure = Measure.MILLILITERS)).weightMg)
    }

    @Test
    fun keepsALabelsOwnServingExact() {
        val bar = rice.copy(measure = Measure.SERVINGS, per = BigDecimal.ONE, nutrients = Nutrients(210_000, 20_000, 22_000, 7_000, null))
        assertEquals(bar.nutrients, portion("1", Serving("1 bar", BigDecimal.ONE), bar).nutrients)
        assertNull(portion("1", Serving("1 bar", BigDecimal.ONE), bar).weightMg)
    }

    @Test
    fun describesAPortion() {
        assertEquals("1 cup (140 g)", portion("1").describe())
        assertEquals("1.5 × 1 cup (210 g)", portion("1.5").describe())
        assertEquals("150 g", portion("150", Measure.GRAMS.units[0]).describe())
        assertEquals("1 cup (140 g)", rice.usualPortion().describe())
        assertEquals("100 g", rice.copy(servings = emptyList()).usualPortion().describe())
    }

    @Test
    fun refusesAmountsThatCannotBeSaved() {
        assertTrue(portion("20").canBeLogged)
        assertFalse(portion("0").canBeLogged)
        assertFalse(portion("5000").canBeLogged)
    }

    @Test
    fun flagsCaloriesThatDoNotAddUp() {
        assertFalse(rice.nutrients.looksWrong())
        assertTrue(Nutrients(400_000, 2_690, 28_170, 280, null).looksWrong())
        assertFalse(Nutrients(400_000, null, 28_170, 280, null).looksWrong())
    }
}
