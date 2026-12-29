package com.thelab.app

import com.thelab.core.data.LiftJump
import com.thelab.core.data.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class RecapTextsTest {
    private fun on(date: String) = recapFor(LocalDate.parse(date))

    @Test
    fun todayOffersWhatJustEnded() {
        assertNull(on("2031-12-25"))
        assertEquals(RecapPage(2031), on("2031-12-26"))
        assertEquals(RecapPage(2031), on("2032-01-01"))
        assertEquals(RecapPage(2031), on("2032-01-31"))
        assertEquals(RecapPage(2032, 1), on("2032-02-01"))
        assertEquals(RecapPage(2032, 2), on("2032-03-07"))
        assertNull(on("2032-03-08"))
        // December has the year instead.
        assertEquals(RecapPage(2032, 11), on("2032-12-07"))
    }

    @Test
    fun titlesNameTheYearOnlyWhenItIsAnother() {
        val today = LocalDate.of(2032, 1, 5)
        assertEquals("2031", RecapPage(2031).title(today))
        assertEquals("December 2031", RecapPage(2031, 12).title(today))
        assertEquals("January", RecapPage(2032, 1).title(today))
    }

    @Test
    fun largeWeightsAreEasyToRead() {
        assertEquals("841", 841_200L.moved(WeightUnit.KG))
        assertEquals("999,999", 999_999_000L.moved(WeightUnit.KG))
        assertEquals("1.0 million", 1_000_000_000L.moved(WeightUnit.KG))
        assertEquals("1.2 million", 544_310_844L.moved(WeightUnit.LB))
    }

    @Test
    fun aComparisonIsWithAtLeastTwo() {
        assertNull(899_000L.comparison())
        assertEquals("About the weight of 2 grand pianos.", 900_000L.comparison())
        assertEquals("About the weight of 43 elephants.", 259_000_000L.comparison())
        assertEquals("About the weight of 3 empty jumbo jets.", 544_310_844L.comparison())
    }

    private fun jump(vararg gains: Pair<Int, Long>) = LiftJump("Squat", 100_000, 100_000 + gains.sumOf { it.second }, gains.associate { (month, gain) -> YearMonth.of(2031, month) to gain })

    @Test
    fun itSaysWhenAJumpCame() {
        assertEquals("Most of it came in April.", jump(1 to 1_000, 4 to 6_000, 9 to 2_000).whenItCame())
        assertEquals("Most of it came from March to June.", jump(1 to 2_000, 3 to 3_000, 5 to 1_000, 6 to 3_000, 11 to 2_000).whenItCame())
        assertEquals("Exactly half isn't most", "It came bit by bit.", jump(1 to 1_000, 12 to 1_000).whenItCame())
        assertEquals("It came bit by bit.", jump(1 to 1_000, 3 to 1_000, 5 to 1_000, 7 to 1_000, 9 to 1_000, 11 to 1_000).whenItCame())
    }
}
