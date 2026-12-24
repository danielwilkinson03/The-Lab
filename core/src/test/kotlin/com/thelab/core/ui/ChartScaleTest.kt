package com.thelab.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartScaleTest {
    @Test
    fun theChartUsesRoundNumbers() {
        fun lines(vararg values: Double) = ChartScale.around(values.toList()).lines
        assertEquals(listOf(176.0, 177.0, 178.0), lines(176.4, 176.6))
        assertEquals(listOf(170.0, 172.0, 174.0, 176.0, 178.0), lines(171.2, 177.9))
        assertEquals(listOf(80.0, 81.0, 82.0), lines(80.0))
        for (high in 81..400) assertTrue(lines(80.3, high + 0.9).let { it.size <= 7 && it.first() <= 80.3 && it.last() >= high + 0.9 })
    }

    @Test
    fun anyRangeFits() {
        assertEquals(listOf(0.0, 20_000.0, 40_000.0, 60_000.0, 80_000.0, 100_000.0), ChartScale.around(listOf(10.0, 86_400.0)).lines)
    }
}
