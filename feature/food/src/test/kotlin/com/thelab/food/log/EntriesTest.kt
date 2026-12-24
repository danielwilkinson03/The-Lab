package com.thelab.food.log

import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Nutrients
import com.thelab.food.library.Food
import com.thelab.food.library.FoodOrigin
import com.thelab.food.library.Measure
import com.thelab.food.library.Portion
import com.thelab.food.library.Serving
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class EntriesTest {
    private val pasta = Food(
        "recipe-1", "Made-up pasta", null, FoodOrigin.RECIPE, Measure.GRAMS, BigDecimal(100),
        Nutrients(150_000, 6_000, 25_000, 3_000, null), listOf(Serving("1 bowl", BigDecimal(320))),
    )

    @Test
    fun aPortionBecomesAnEntry() {
        val entry = Portion(pasta, BigDecimal("1.5"), pasta.servings.single()).toEntry(LogTime(TODAY, time("12:00").toOffsetDateTime()))
        assertEquals(Nutrients(720_000, 28_800, 120_000, 14_400, null), entry.nutrients)
        assertEquals(480_000L, entry.weightMg)
        assertEquals("1.5 × 1 bowl", entry.amountText)
        assertEquals("recipe" to "recipe-1", entry.source to entry.foodId)
        assertEquals(Portion(pasta, BigDecimal("1.5"), pasta.servings.single()), pasta.portionLike(entry))
        assertNull("the bowl is gone", pasta.copy(servings = emptyList()).portionLike(entry))
    }

    @Test
    fun changingTheAmountUsesTheNumbersThatWereLogged() {
        for (entry in listOf(oats(0, "08:00"), milk(0, "08:00"), eggs(0, "08:00"), bar(0, "08:00"))) {
            val food = entry.asFood()
            val same = food.portionLike(entry)!!
            assertEquals("untouched", entry, entry.with(same))
            val double = entry.with(same.copy(amount = same.amount * BigDecimal(2)))
            assertEquals(entry.energyCal!! * 2, double.energyCal)
            assertEquals(entry.weightMg?.times(2), double.weightMg)
            assertEquals(entry.unit, double.unit)
            assertEquals(entry.source, double.source)
        }
        assertEquals("1 bar", bar(0, "08:00").amountText)
        assertEquals("60 g", oats(0, "08:00").amountText)
    }

    @Test
    fun slotsLandOnTheRightDayAndTime() {
        val now = time("12:40")
        assertEquals(LogTime(TODAY, now.toOffsetDateTime()), Slot().at(now))
        assertEquals(LogTime(TODAY, time("07:00").toOffsetDateTime()), Slot(hour = 7).at(now))
        val monday = LocalDate.parse("2031-03-03")
        val winter = Slot(monday, 7).at(now)
        assertEquals("2031-03-03T07:00-06:00", winter.at.toString())
        assertEquals(monday, winter.day)
    }

    @Test
    fun aSnackAfterMidnightCanCountTowardYesterday() {
        val late = time("00:30")
        val yesterday = TODAY.minusDays(1)
        val snack = Slot(yesterday).at(late)
        assertEquals(LogTime(yesterday, late.toOffsetDateTime()), snack)
        assertEquals("still after midnight when copied", "2031-04-06T00:30-05:00", snack.at.moved(yesterday, TODAY, late).toString())
        assertEquals("not at noon", yesterday, Slot(yesterday).at(time("12:00")).at.toLocalDate())
    }

    private fun assertMoved(expected: String, entry: FoodEntry, slot: Slot, now: String = "20:00") =
        assertEquals(expected, entry.movedTo(slot, time(now)).run { "$day at $at" })

    @Test
    fun movingAnEntryKeepsItsMinutes() {
        val entry = oats(0, "08:25")
        assertEquals(entry, entry.movedTo(Slot(TODAY, 8), time("20:00")))
        assertMoved("2031-04-03 at 2031-04-03T08:25-05:00", entry, Slot(TODAY.minusDays(2), 8))
        assertMoved("2031-04-05 at 2031-04-05T09:00-05:00", entry, Slot(hour = 9))
        assertMoved("2031-04-05 at 2031-04-05T20:00-05:00", entry, Slot())
    }

    @Test
    fun aPageOpenAtMidnightDoesNotMoveItsEntry() {
        val entry = oats(0, "23:00")
        assertEquals(entry, entry.movedTo(Slot(entry.day, 23), time("00:01", TODAY.plusDays(1))))
    }

    @Test
    fun aLateSnackStaysLateUntilItMovesToTheDateItWasEaten() {
        val yesterday = TODAY.minusDays(1)
        val snack = oats(0, "00:30").copy(day = yesterday)
        assertEquals(snack, snack.movedTo(Slot(yesterday, 0), time("09:00")))
        assertMoved("2031-04-04 at 2031-04-05T01:00-05:00", snack, Slot(yesterday, 1))
        assertMoved("2031-04-04 at 2031-04-04T21:00-05:00", snack, Slot(yesterday, 21))
        assertMoved("2031-04-02 at 2031-04-03T00:30-05:00", snack, Slot(yesterday.minusDays(2), 0))
        assertMoved("2031-04-05 at 2031-04-05T00:30-05:00", snack, Slot(null, 0))
        assertMoved("2031-04-05 at 2031-04-05T01:00-05:00", snack, Slot(null, 1))
    }

    @Test
    fun caloriesFromMacros() {
        assertEquals(392_000L, Nutrients(null, 30_000, 50_000, 8_000, null).caloriesFromMacros())
        assertNull(Nutrients.UNKNOWN.caloriesFromMacros())
    }
}
