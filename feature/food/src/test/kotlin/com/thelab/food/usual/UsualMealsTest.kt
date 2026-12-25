package com.thelab.food.usual

import com.thelab.core.data.FoodEntry
import com.thelab.food.log.TODAY
import com.thelab.food.log.bar
import com.thelab.food.log.chicken
import com.thelab.food.log.eggs
import com.thelab.food.log.milk
import com.thelab.food.log.oats
import com.thelab.food.log.rice
import com.thelab.food.log.toast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

/** Made-up weeks of food. [TODAY] is a Saturday. */
class UsualMealsTest {
    private fun expected(history: List<FoodEntry>, daysFromNow: Long = 0): List<String> {
        val day = TODAY.plusDays(daysFromNow)
        return mealsToExpect(history, day).filter { day.dayOfWeek in it.weekdays }
            .map { meal -> "${meal.at} ${meal.meal.entries.joinToString("+") { it.name.substringBefore(",") }}" }
    }

    private fun isWeekend(daysAgo: Long) = TODAY.minusDays(daysAgo).dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    @Test
    fun aMealAtTheSameTimeOnThreeDaysIsExpectedAtTheTimeInTheMiddle() {
        val times = listOf("07:40", "08:10", "07:55")
        val history = times.flatMapIndexed { i, at -> listOf(oats(i + 1L, at), milk(i + 1L, at)) }
        assertEquals(listOf("07:55 Rolled oats+Milk"), expected(history))
        assertEquals("two days may be chance", emptyList<String>(), expected(history.take(4)))
    }

    @Test
    fun aMealAtAnyTimeOfDayOrOnFewDaysIsNotExpected() {
        val anyTime = listOf("06:40", "08:00", "09:20", "10:40", "12:00", "13:20", "14:40", "16:00").mapIndexed { i, at -> bar(i + 1L, at) }
        assertEquals(emptyList<String>(), expected(anyTime))
        val now = (1L..20L).flatMap { day -> listOf(chicken(day, "12:30")) + if (day in setOf(2L, 5L, 9L, 12L, 18L)) listOf(eggs(day, "08:00")) else emptyList() }
        assertEquals(listOf("12:30 Chicken breast"), expected(now))
    }

    @Test
    fun aMealBelongsToTheWeekdaysItIsEatenOn() {
        // Oats from Monday to Friday, eggs at the weekend, and a bar on Mondays, Wednesdays and Fridays.
        val training = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
        val history = (1L..28L).flatMap {
            listOfNotNull(if (isWeekend(it)) eggs(it, "08:30") else oats(it, "07:30"), if (TODAY.minusDays(it).dayOfWeek in training) bar(it, "17:00") else null)
        }
        assertEquals(listOf("08:30 Eggs"), expected(history))
        assertEquals(listOf("07:30 Rolled oats", "17:00 Protein bar"), expected(history, 2))
        assertEquals(listOf("07:30 Rolled oats"), expected(history, 3))
    }

    @Test
    fun breakfastsThatTakeTurnsNeverComeTogether() {
        val history = (1L..12L).map { if (it % 2 == 0L) oats(it, "07:50") else eggs(it, "08:10") }
        assertTrue(expected(history).size <= 1)
    }

    @Test
    fun aShakeSoonAfterLunchIsAMealOfItsOwn() {
        val history = (1L..10L).flatMap { listOf(chicken(it, "12:00"), rice(it, "12:00"), bar(it, "13:10")) }
        assertEquals(listOf("12:00 Chicken breast+White rice", "13:10 Protein bar"), expected(history))
    }

    @Test
    fun aNewRoutineTakesOver() {
        val history = (15L..50L).map { oats(it, "07:50") } + (1L..14L).map { eggs(it, "07:50") }
        assertEquals(listOf("07:50 Eggs"), expected(history))
    }

    @Test
    fun comesUpUntilItOrSomethingInItsPlaceWasEaten() {
        val history = (1L..10L).flatMap { listOf(eggs(it, "08:00"), toast(it, "08:00"), bar(it, "09:00")) }
        val meals = mealsToExpect(history, TODAY)
        val breakfast = meals.first()
        fun isOpen(at: String, vararg eaten: FoodEntry) = breakfast.isOpen(TODAY.atTime(LocalTime.parse(at)), eaten.toList(), emptyList(), meals)
        assertFalse(isOpen("07:59"))
        assertTrue(isOpen("08:00"))
        assertTrue(isOpen("10:59"))
        assertFalse(isOpen("11:00"))
        assertFalse("part of it", isOpen("08:00", toast(0, "07:30")))
        assertFalse("another breakfast", isOpen("08:00", oats(0, "07:50")))
        assertTrue("another usual meal", isOpen("09:05", bar(0, "09:00")))
        val coffee = milk(0, "07:50").copy(name = "Coffee", energyCal = 5_000)
        assertTrue("something small", isOpen("08:00", coffee))
        assertTrue("something long before", isOpen("08:00", rice(0, "06:30")))
    }

    @Test
    fun knowsTheNextTimeWithinAWeek() {
        val history = (1L..28L).filter { TODAY.minusDays(it).dayOfWeek == DayOfWeek.WEDNESDAY }.map { eggs(it, "08:00") } +
            (1L..28L).filter { TODAY.minusDays(it).dayOfWeek != DayOfWeek.WEDNESDAY }.map { rice(it, "0${it % 7 + 1}:00") }
        assertEquals(TODAY.plusDays(4).atTime(8, 0), mealsToExpect(history, TODAY).filter { it.meal.entries.first().name == "Eggs" }.next(TODAY.atTime(20, 0)))
        assertEquals(null, emptyList<UsualMeal>().next(TODAY.atTime(20, 0)))
    }
}
