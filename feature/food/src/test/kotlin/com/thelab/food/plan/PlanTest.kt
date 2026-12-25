package com.thelab.food.plan

import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.LabStore
import com.thelab.core.data.PLANNED_FOOD
import com.thelab.core.data.Record
import com.thelab.core.data.foodDays
import com.thelab.food.log.Meal
import com.thelab.food.log.TODAY
import com.thelab.food.log.chicken
import com.thelab.food.log.eggs
import com.thelab.food.log.milk
import com.thelab.food.log.oats
import com.thelab.food.log.records
import com.thelab.food.log.rice
import com.thelab.food.log.time
import com.thelab.food.log.toast
import com.thelab.food.log.usualDay
import com.thelab.food.today.dayFood
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PlanTest {
    private fun meal(vararg foods: FoodEntry) = PlannedMeal(foods.first().day, foods.first().at.hour, foods.toList().records())
    private fun at(daysAgo: Long, clock: String) = oats(daysAgo, clock).at

    @Test
    fun plannedFoodNeverCountsAsEaten() = runBlocking {
        val store = LabStore.of(RuntimeEnvironment.getApplication())
        store.edit {
            add(FOOD_ENTRY, oats(0, "08:00"))
            for (daysAgo in -2L..2L) add(PLANNED_FOOD, rice(daysAgo, "12:00"))
        }
        val days = store.read { foodDays(TODAY.minusDays(2), TODAY.plusDays(2)) }
        assertEquals(listOf(0, 0, 1, 0, 0), days.map { it.entries })
        assertEquals(227_400L, days[2].totals.energyCal)
        assertEquals("the Today screen and the widget", 227_400L, store.read { dayFood(TODAY) }.food.totals.energyCal)
    }

    @Test
    fun aMealIsLoggedNowUntilItsTimeIsLongPast() {
        val lunch = meal(chicken(0, "12:30"), rice(0, "12:31"))
        assertEquals(true, lunch.isLoggedNow(time("10:00")))
        assertEquals(true, lunch.isLoggedNow(time("14:00")))
        assertEquals(false, lunch.isLoggedNow(time("14:02")))
        val snack = meal(oats(0, "23:00"))
        assertEquals("shortly after midnight", true, snack.isLoggedNow(time("00:20", TODAY.plusDays(1))))
        assertEquals("the next day", false, snack.isLoggedNow(time("08:00", TODAY.plusDays(1))))
        assertEquals(false, meal(oats(-1, "08:00")).canBeLogged(time("23:59")))
    }

    @Test
    fun mealsComeInTheOrderTheyAreEaten() = runBlocking {
        val store = LabStore.of(RuntimeEnvironment.getApplication())
        val late = oats(0, "00:30").copy(at = at(-1, "00:30"))
        store.edit { listOf(late, rice(0, "19:00"), eggs(0, "08:10"), toast(0, "08:00")).forEach { add(PLANNED_FOOD, it) } }
        val meals = store.read { plannedMeals(TODAY) }
        assertEquals(listOf(8, 19, 0), meals.map { it.hour })
        assertEquals(listOf("Wheat toast", "Eggs"), meals.first().entries.map { it.name })
        assertEquals(listOf(false, false, true), meals.map { it.afterMidnight })
    }

    @Test
    fun anOrdinaryDayHasEachUsualMealOnce() {
        val history = (1L..10L).flatMap { listOf(oats(it, "07:50"), milk(it, "07:52"), chicken(it, "12:30"), rice(it, "12:31")) } +
            listOf(eggs(20, "08:00"), eggs(21, "08:00")) + // Two old breakfasts lose to the usual one.
            listOf(toast(60, "19:00"), toast(70, "19:00")) + // Rare, so dinner stays open.
            eggs(3, "16:00") // Eaten once.
        val day = usualDay(history, TODAY)
        assertEquals(listOf(listOf("Rolled oats", "Milk, 2%"), listOf("Chicken breast, grilled", "White rice, cooked")), day.map { meal -> meal.entries.map { it.name } })
        assertEquals(emptyList<Meal>(), usualDay(emptyList(), TODAY))
    }

    @Test
    fun theSuggestedHourIsTheNextOpenOne() {
        val usual = listOf(Meal(listOf(oats(1, "07:50"))), Meal(listOf(rice(1, "12:30"))), Meal(listOf(eggs(1, "19:00"))))
        val tomorrow = TODAY.plusDays(1)
        val now = time("15:00")
        assertEquals(7, openHour(tomorrow, emptyList(), usual, now))
        assertEquals(12, openHour(tomorrow, listOf(meal(oats(-1, "08:00"))), usual, now))
        assertEquals("later today", 18, openHour(TODAY, emptyList(), emptyList(), now))
        assertEquals("evening already planned", 18, openHour(TODAY, listOf(meal(rice(0, "18:00"))), emptyList(), now))
        assertEquals(23, openHour(TODAY, emptyList(), emptyList(), time("23:30")))
    }
}
