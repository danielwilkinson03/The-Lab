package com.thelab.food.today

import com.thelab.core.data.DayStatus
import com.thelab.core.data.FoodDay
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.food.library.Food
import com.thelab.food.library.FoodOrigin
import com.thelab.food.library.Measure
import com.thelab.food.library.Serving
import com.thelab.food.library.usualPortion
import com.thelab.food.log.LogTime
import com.thelab.food.log.TODAY
import com.thelab.food.log.amountText
import com.thelab.food.log.bar
import com.thelab.food.log.chicken
import com.thelab.food.log.eggs
import com.thelab.food.log.foodKey
import com.thelab.food.log.milk
import com.thelab.food.log.oats
import com.thelab.food.log.records
import com.thelab.food.log.rice
import com.thelab.food.log.time
import com.thelab.food.log.toEntry
import com.thelab.food.log.toast
import com.thelab.food.log.total
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import kotlin.random.Random

class FinishTest {
    private val targets = Nutrients(2_500_000, 160_000, 300_000, 80_000, null)
    private val evening = time("18:00")

    private val chili = Food(
        "recipe-made-up-1", "Example chili", null, FoodOrigin.RECIPE, Measure.SERVINGS, BigDecimal(4),
        Nutrients(1_800_000, 140_000, 160_000, 60_000, 40_000), listOf(Serving("1 serving", BigDecimal.ONE)),
    )

    private fun oil(daysAgo: Long, at: String) = TODAY.minusDays(daysAgo).let {
        FoodEntry(it, time(at, it).toOffsetDateTime(), "Olive oil", null, "usda_lab", 10.0, "g", 10_000, Nutrients(88_400, 0, 0, 10_000, 0))
    }

    /** The day with this much of the targets left. */
    private fun left(kcal: Long, protein: Long, carbs: Long, fat: Long) =
        day(Nutrients(targets.energyCal!! - kcal * 1000, targets.proteinMg!! - protein * 1000, targets.carbsMg!! - carbs * 1000, targets.fatMg!! - fat * 1000, null))

    private fun day(eaten: Nutrients, unknown: Map<Nutrient, Int> = emptyMap()) = DayFood(FoodDay(TODAY, DayStatus.LOGGED, 2, eaten, unknown), targets)

    private fun pantry(vararg eaten: FoodEntry, own: List<Food> = emptyList(), unlogged: List<Food> = own) =
        Pantry(eaten.toList().records(), own.associateBy { it.id }, unlogged.map { it.usualPortion().toEntry(LogTime(TODAY, evening.toOffsetDateTime())) })

    private val dinners = arrayOf(chicken(2, "18:30"), rice(2, "18:30"), oil(2, "18:30"), oats(1, "07:30"), milk(1, "07:30"), bar(3, "21:00"))

    private fun List<Idea>.names() = map { idea -> idea.foods.map { it.name } }

    @Test
    fun aUsualDinnerIsSizedToWhatIsLeft() {
        val idea = left(700, 60, 80, 15).ideas(pantry(*dinners), evening).first()
        assertEquals(setOf("Chicken breast, grilled", "White rice, cooked", "Olive oil"), idea.foods.map { it.name }.toSet())
        val (calories, protein) = idea.after.left()
        assertTrue("${calories.left}", calories.left!! in BigDecimal.ZERO..BigDecimal(25))
        assertTrue("${protein.left}", protein.left!!.abs() <= BigDecimal(5))
    }

    @Test
    fun suggestsWhatIsEatenAtThisTimeOfDay() {
        val foods = left(700, 60, 80, 15).ideas(pantry(*dinners), evening).names().flatten().toSet()
        assertFalse("Rolled oats" in foods)
        val morning = left(700, 30, 100, 20).ideas(pantry(*dinners), time("07:00")).names().flatten().toSet()
        assertTrue("Rolled oats" in morning)
        // Nothing was ever eaten this late, so any food will do.
        assertTrue(left(700, 60, 80, 15).ideas(pantry(*dinners), time("23:30")).isNotEmpty())
    }

    @Test
    fun aSmallRestIsASnackAndNeverOnlyOil() {
        val ideas = left(220, 20, 22, 8).ideas(pantry(*dinners), evening)
        assertEquals(listOf("Protein bar"), ideas.first().foods.map { it.name })
        assertEquals("1 bar", ideas.first().foods.single().amountText)
        assertFalse(listOf("Olive oil") in ideas.names())
    }

    @Test
    fun aRecipeCanBeSuggestedBeforeItWasEverLogged() {
        val idea = left(900, 70, 80, 30).ideas(pantry(own = listOf(chili)), evening).single()
        assertEquals("2 × 1 serving", idea.foods.single().amountText)
        assertEquals(0, idea.after.left().first().left!!.signum())
        assertEquals(chili.id, idea.foods.single().foodId)
    }

    @Test
    fun ownFoodsUseTheirNumbersOfTodayAndDeletedOnesAreGone() {
        val old = chili.copy(nutrients = Nutrients(4_000_000, 40_000, 400_000, 200_000, 0)).usualPortion()
            .toEntry(LogTime(TODAY.minusDays(2), time("18:30", TODAY.minusDays(2)).toOffsetDateTime()))
        val idea = left(900, 70, 80, 30).ideas(pantry(old, own = listOf(chili), unlogged = emptyList()), evening).single()
        assertEquals(900_000L, idea.foods.single().energyCal)
        assertEquals(emptyList<Idea>(), left(900, 70, 80, 30).ideas(pantry(old), evening))
    }

    @Test
    fun leavesOutWhatTheOwnerDoesNotWant() {
        val without = setOf(rice(0, "18:00").foodKey)
        val ideas = left(700, 60, 80, 15).ideas(pantry(*dinners), evening, without)
        assertTrue(ideas.isNotEmpty())
        assertFalse("White rice, cooked" in ideas.names().flatten())
    }

    @Test
    fun suggestsNothingWithoutRoomOrTargetsOrFood() {
        val none = emptyList<Idea>()
        assertEquals(none, left(40, 60, 80, 15).ideas(pantry(*dinners), evening))
        assertEquals(none, left(-300, 60, 80, 15).ideas(pantry(*dinners), evening))
        assertEquals(none, left(700, 60, 80, 15).copy(targets = null).ideas(pantry(*dinners), evening))
        assertEquals(none, left(700, 60, 80, 15).copy(targets = targets.copy(energyCal = null)).ideas(pantry(*dinners), evening))
        assertEquals(none, left(700, 60, 80, 15).ideas(pantry(), evening))
        // Every calorie eaten so far is unknown.
        assertEquals(none, day(Nutrients(null, 0, 0, 0, null), mapOf(Nutrient.ENERGY to 2)).ideas(pantry(*dinners), evening))
    }

    @Test
    fun foodWithMissingOrRoughNumbersIsNotSuggested() {
        val gap = bar(3, "21:00").copy(proteinMg = null)
        val numbers = FoodEntry(TODAY.minusDays(1), time("19:00", TODAY.minusDays(1)).toOffsetDateTime(), "Dinner out", null, "quick_add", null, null, null, Nutrients(600_000, 30_000, 60_000, 25_000, null))
        val photo = chicken(1, "18:30").copy(source = FoodOrigin.CLAUDE_ESTIMATE.code)
        assertEquals(emptyList<Idea>(), left(700, 60, 80, 15).ideas(pantry(gap, numbers, photo), evening))
    }

    @Test
    fun countedFoodStaysWholeAndNothingGoesOverTheCalories() {
        val random = Random(1)
        val foods = arrayOf(*dinners, eggs(4, "19:00"), toast(4, "19:00"), eggs(6, "20:00"))
        repeat(150) {
            val day = left(random.nextLong(60, 2_000), random.nextLong(-20, 150), random.nextLong(-20, 250), random.nextLong(-20, 80))
            for (idea in day.ideas(pantry(*foods, own = listOf(chili)), evening)) {
                assertTrue(idea.after.left().first().left!!.signum() >= 0)
                assertEquals(day.plus(idea.foods.map { it.nutrients }.total()), idea.after)
                assertEquals(idea.foods.size, idea.foods.map { it.foodKey }.toSet().size)
                idea.foods.filter { it.name == "Eggs" }.forEach { assertTrue("${it.amount}", it.amount!! in listOf(2.0, 3.0, 4.0, 5.0, 6.0)) }
            }
        }
    }

    @Test
    fun aLongHistoryIsQuick() {
        val random = Random(2)
        val many = (1L..89L).flatMap { d ->
            (0 until 5).map { chicken(d, "18:${10 + it}").copy(name = "Example food ${random.nextInt(60)}", energyCal = random.nextLong(40_000, 500_000)) }
        } + (1L..60L).map { bar(it, "21:00").copy(name = "Example food ${it - 1}") }
        val pantry = pantry(*many.toTypedArray(), own = (1..300).map { chili.copy(id = "recipe-made-up-$it", name = "Example recipe $it") })
        val start = System.nanoTime()
        assertEquals(4, left(900, 70, 80, 30).ideas(pantry, evening).size)
        val seconds = (System.nanoTime() - start) / 1e9
        println("Ideas took $seconds s")
        assertTrue("$seconds s", seconds < 5)
    }
}
