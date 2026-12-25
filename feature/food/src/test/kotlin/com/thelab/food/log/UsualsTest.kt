package com.thelab.food.log

import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Nutrients
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

class UsualsTest {
    private val morning = LocalTime.parse("08:00")

    private fun foods(history: List<FoodEntry>, at: LocalTime = morning) = usualFoods(history.records(), TODAY, at).map { it.data }
    private fun meals(history: List<FoodEntry>, at: LocalTime = morning) = usualMeals(history, TODAY, at)

    @Test
    fun foodsForThisTimeOfDayComeFirstWithTheServingUsedThen() {
        val bigOats = oats(3, "20:00").copy(amount = 100.0)
        val history = (1L..4L).map { chicken(it, "12:30") } + (4L..5L).map { oats(it, "07:40") } + bigOats
        assertEquals(listOf("Rolled oats", "Chicken breast, grilled"), foods(history).map { it.name })
        assertEquals("the breakfast serving, not the newer evening one", 60.0, foods(history).first().amount)
        assertEquals("Chicken breast, grilled", foods(history, LocalTime.parse("12:00")).first().name)
    }

    @Test
    fun newHabitsBeatOldOnes() {
        val history = (70L..76L).map { eggs(it, "08:00") } + (1L..3L).map { oats(it, "08:00") }
        assertEquals("Rolled oats", foods(history).first().name)
    }

    @Test
    fun loggingSomethingNowDoesNotMoveTheList() {
        val history = (1L..3L).map { oats(it, "08:00") } + (1L..2L).map { eggs(it, "08:00") }
        val after = history + eggs(0, "08:00") + eggs(0, "08:01") + toast(0, "08:01")
        assertEquals(foods(history).map { it.name } + "Wheat toast", foods(after).map { it.name })
    }

    @Test
    fun midnightIsCloseToElevenAtNight() {
        val history = listOf(oats(1, "08:00"), milk(9, "23:30"))
        assertEquals("Milk, 2%", foods(history, LocalTime.parse("00:15")).first().name)
    }

    @Test
    fun breakfastsThatTakeTurnsStaySeparate() {
        val history = (1L..8L).flatMap {
            if (it % 2 == 0L) listOf(oats(it, "07:50"), milk(it, "07:52")) else listOf(eggs(it, "08:10"), toast(it, "08:20"))
        }
        val found = meals(history).map { meal -> meal.entries.map { it.name } }
        assertEquals(listOf(listOf("Eggs", "Wheat toast"), listOf("Rolled oats", "Milk, 2%")), found)
    }

    @Test
    fun aMealEatenOnceIsNotUsual() {
        assertEquals(emptyList<Meal>(), meals(listOf(eggs(1, "08:00"), oats(2, "08:00"), rice(2, "12:30"), rice(1, "12:30"))))
    }

    @Test
    fun theNewestServingsAreOffered() {
        val history = (1L..3L).map { day -> oats(day, "08:00").let { if (day == 1L) it.copy(amount = 80.0) else it } }
        assertEquals(80.0, meals(history).single().entries.single().amount)
    }

    @Test
    fun numbersWithoutANameAreNotAFood() {
        val quick = { day: Long -> oats(day, "08:00").copy(name = QUICK_ADD_NAME, source = QUICK_ADD, amount = null, unit = null) }
        val history = (1L..3L).flatMap { listOf(quick(it), quick(it).copy(name = WHOLE_DAY_NAME, source = "macrofactor"), quick(it).copy(name = "Office lunch")) }
        assertEquals(listOf("Office lunch"), foods(history).map { it.name })
        assertEquals(listOf("Office lunch"), meals(history).single().entries.map { it.name })
    }

    @Test
    fun foodEatenWellApartIsTwoMeals() {
        val day = listOf(oats(1, "07:00"), milk(1, "07:40"), rice(1, "12:00"), oats(2, "07:00"))
        assertEquals(listOf(2, 1, 1), mealsIn(day).map { it.entries.size })
    }

    @Test
    fun totalsKeepUnknownApartFromZero() {
        val total = listOf(bar(0, "10:00"), milk(0, "10:00")).map { it.nutrients }.total()
        assertEquals(Nutrients(393_000, 32_100, 40_600, 14_300, 0), total)
        assertEquals(null, listOf(bar(0, "10:00").nutrients).total().fiberMg)
    }
}
