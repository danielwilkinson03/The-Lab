package com.thelab.food.restaurants

import com.thelab.core.data.DayStatus
import com.thelab.core.data.FoodDay
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.MenuItem
import com.thelab.core.data.Nutrients
import com.thelab.core.data.Record
import com.thelab.core.data.RestaurantMenu
import com.thelab.food.log.LogTime
import com.thelab.food.log.TODAY
import com.thelab.food.log.amountText
import com.thelab.food.log.bar
import com.thelab.food.log.chicken
import com.thelab.food.log.eggs
import com.thelab.food.log.rice
import com.thelab.food.log.time
import com.thelab.food.log.total
import com.thelab.food.today.DayFood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

private fun item(section: String, name: String, kcal: Long, protein: Long?, carbs: Long? = 0, fat: Long? = 0, serving: String = "1 serving") =
    MenuItem(name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-'), section, name, serving, null, Nutrients(kcal * 1000, protein?.times(1000), carbs?.times(1000), fat?.times(1000), null))

private fun menu(vararg items: MenuItem) = Record("menu-madeup", 1, RestaurantMenu("Made-Up Diner", "example.com", TODAY, items.toList()))

/** Every restaurant and dish here is made up. */
private val DINER = menu(
    item("Breakfast", "Egg sandwich", 450, 25, 40, 20),
    item("Sandwiches", "Club sandwich with cheddar", 700, 45, 60, 28),
    item("Sandwiches", "Club sandwich with swiss", 690, 45, 60, 27),
    item("Sandwiches", "Grilled chicken sandwich", 480, 42, 45, 12),
    item("Sandwiches", "Fried fish sandwich", 1_100, 35, 90, 62),
    item("Salads", "Steak salad", 520, 38, 20, 30),
    item("Sides", "Side salad", 90, 4, 12, 3),
    item("Sides", "Large fries", 480, 6, 62, 23),
    item("Sides", "Baked beans", 210, 11, 38, 2),
    item("Dressings", "Ranch dressing", 280, 1, 3, 29),
    item("Drinks", "Cola", 300, 0, 80, 0, "1 large"),
    item("Desserts", "Protein cheesecake", 600, 30, 60, 30),
    item("Catering", "Chicken tray", 700, 60, 30, 20),
    item("Sandwiches", "Kids chicken sandwich", 300, 20, 30, 10),
)

class OrderTest {
    private val targets = Nutrients(2_500_000, 160_000, 300_000, 80_000, null)
    private val evening = time("18:30")

    private fun left(kcal: Long, protein: Long, carbs: Long, fat: Long) = DayFood(
        FoodDay(TODAY, DayStatus.LOGGED, 2, Nutrients(2_500_000 - kcal * 1000, 160_000 - protein * 1000, 300_000 - carbs * 1000, 80_000 - fat * 1000, null), emptyMap()), targets,
    )
    private val dinner = left(780, 52, 80, 30)

    private fun DayFood.from(menu: Record<RestaurantMenu>, by: OrderBy = OrderBy.FIT, share: Share = Share.ALL, at: String = "18:30", without: Set<String> = emptySet()) =
        orders(menu, LogTime(TODAY, time(at).toOffsetDateTime()), by, share, without)
    private fun Orders.names() = ideas.map { idea -> idea.foods.map { it.name } }

    @Test
    fun theBestFitReachesTheProteinAndStaysWithinTheCalories() {
        val orders = dinner.from(DINER)
        assertEquals(listOf("Club sandwich with swiss", "Side salad"), orders.names().first())
        for (idea in orders.ideas) {
            val total = idea.foods.map { it.nutrients }.total()
            assertTrue("${idea.foods.map { it.name }}", total.energyCal!! <= 780_000)
            // What is left after it is worked out from the same numbers that get logged.
            assertEquals(dinner.food.totals.energyCal!! + total.energyCal!!, idea.after.food.totals.energyCal)
            assertEquals("Made-Up Diner" to "restaurant_menu", idea.foods.first().brand to idea.foods.first().source)
        }
        assertFalse(orders.goesOver)
    }

    @Test
    fun onlyMealsAndSidesAreSuggestedAndEachDishOnce() {
        val shown = OrderBy.entries.flatMap { dinner.from(DINER, it).names() }.flatten().toSet()
        for (name in listOf("Egg sandwich", "Ranch dressing", "Cola", "Protein cheesecake", "Chicken tray", "Kids chicken sandwich")) assertFalse(name, name in shown)
        for (by in OrderBy.entries) assertEquals(1, dinner.from(DINER, by).names().map { it.first() }.count { "Club" in it })
        assertTrue(dinner.from(DINER).withoutBreakfast)
    }

    @Test
    fun breakfastIsOnlySuggestedInTheMorning() {
        val morning = left(2_500, 160, 300, 80).from(DINER, share = Share.THIRD, at = "08:00")
        assertEquals(setOf("Egg sandwich"), morning.names().map { it.first() }.toSet())
        assertFalse(morning.withoutBreakfast)
        // A place without a breakfast menu still has something to order.
        val lunchOnly = menu(*DINER.data.items.filter { it.section != "Breakfast" }.toTypedArray())
        assertTrue(left(2_500, 160, 300, 80).from(lunchOnly, at = "08:00").ideas.isNotEmpty())
    }

    @Test
    fun mostProteinAndLightestComeInThatOrder() {
        val protein = dinner.from(DINER, OrderBy.PROTEIN).ideas.map { idea -> idea.foods.map { it.nutrients }.total().proteinMg!! }
        assertEquals(protein.sortedDescending(), protein)
        val light = dinner.from(DINER, OrderBy.LIGHT)
        assertEquals(listOf(listOf("Grilled chicken sandwich"), listOf("Steak salad"), listOf("Club sandwich with swiss")), light.names())
    }

    @Test
    fun halfOfTheDayGivesASmallerOrder() {
        val day = left(1_600, 100, 180, 55)
        val all = day.from(DINER).ideas.first().foods.sumOf { it.energyCal!! }
        val half = day.from(DINER, share = Share.HALF).ideas.first().foods.sumOf { it.energyCal!! }
        assertTrue("$all", all in 1_300_000..1_600_000)
        assertTrue("$half", half in 650_000..900_000)
    }

    @Test
    fun whenNothingFitsItSaysSoAndShowsTheSmallest() {
        for (kcal in listOf(100L, -200L)) {
            val orders = left(kcal, 10, 10, 5).from(DINER)
            assertTrue(orders.goesOver)
            assertEquals(listOf("Grilled chicken sandwich"), orders.names().first())
            assertEquals(3, orders.ideas.size)
        }
    }

    @Test
    fun whatIsLeftOutDoesNotComeBack() {
        val without = setOf("menu-madeup-grilled-chicken-sandwich", "menu-madeup-baked-beans")
        val shown = dinner.from(DINER, without = without).names().flatten()
        assertTrue(shown.isNotEmpty())
        assertFalse("Grilled chicken sandwich" in shown || "Baked beans" in shown)
        assertEquals(0, dinner.from(DINER, without = DINER.data.items.map { "menu-madeup-${it.id}" }.toSet()).ideas.size)
    }

    @Test
    fun severalPiecesCanBeOrderedButNotSlicesOfTwoPizzas() {
        val pizza = menu(item("Pizzas", "Cheese pizza", 280, 13, 32, 10, "1 slice (1/8)"), item("Pizzas", "Veggie pizza", 270, 12, 34, 9, "1 slice (1/8)"))
        val orders = left(850, 45, 100, 32).from(pizza)
        assertEquals(setOf(listOf("Cheese pizza"), listOf("Veggie pizza")), orders.names().toSet())
        assertEquals("3 × 1 slice (1/8)", orders.ideas.first().foods.single().amountText)
    }

    @Test
    fun aMenuWithOnlyCaloriesStillWorks() {
        val menu = menu(item("Burgers", "Burger", 560, null, null, null), item("Sides", "Fries", 210, null, null, null))
        val best = dinner.from(menu).ideas.first()
        assertEquals(listOf("Burger", "Fries"), best.foods.map { it.name })
        assertEquals(null, best.foods.map { it.nutrients }.total().proteinMg)
    }

    @Test
    fun drinksAreOnlySuggestedWhereThereIsNothingElse() {
        val stand = menu(item("Coffee", "Milky latte", 400, 14, 40, 18), item("Coffee", "Black coffee", 5, 0), item("Coffee", "Skim latte", 150, 13, 20, 1))
        val fit = dinner.from(stand)
        assertTrue(fit.onlyDrinks)
        assertEquals(listOf("Black coffee", "Skim latte", "Milky latte"), fit.names().flatten())
        assertEquals("Milky latte", dinner.from(stand, OrderBy.PROTEIN).names().first().single())
    }

    @Test
    fun withoutTargetsThereIsStillSomethingToCompare() {
        val orders = dinner.copy(targets = null).from(DINER, OrderBy.PROTEIN)
        assertTrue(orders.ideas.isNotEmpty())
        assertFalse(orders.goesOver)
        assertTrue(orders.ideas.all { idea -> idea.foods.sumOf { it.energyCal!! } <= 1_200_000 })
    }

    @Test
    fun theShareOfTheDayFollowsWhatIsUsuallyEaten() {
        fun share(at: String, history: List<FoodEntry> = emptyList(), isLast: Boolean = false) = usualShare(history, TODAY, LocalTime.parse(at), isLast)
        assertEquals(listOf(Share.THIRD, Share.HALF, Share.ALL, Share.ALL), listOf("08:00", "12:30", "18:30", "01:00").map { share(it) })
        assertEquals(Share.ALL, share("12:30", isLast = true))
        // Lunch is about all that is eaten after noon.
        val bigLunch = (1L..6L).flatMap { listOf(chicken(it, "12:30"), rice(it, "12:30"), eggs(it, "12:30"), bar(it, "20:00")) }
        assertEquals(Share.ALL, share("12:30", bigLunch))
        assertEquals("four days are too few", Share.HALF, share("12:30", bigLunch.filter { it.day >= TODAY.minusDays(4) }))
    }

    @Test
    fun aRestaurantIsFoundByAboutItsName() {
        val places = listOf("Example Grill", "Made-Up Burger", "Mc-Test's Deli")
        fun find(typed: String) = places.placesLike(typed) { it }
        assertEquals(listOf("Example Grill"), find("example gril"))
        assertEquals(listOf("Example Grill"), find("exampel grill"))
        assertEquals(listOf("Mc-Test's Deli"), find("mctests"))
        assertEquals(listOf("Made-Up Burger"), find("burger"))
        assertEquals(listOf("Example Grill"), find("Example Grill downtown"))
        assertEquals(emptyList<String>(), find("noodle place"))
        assertEquals(emptyList<String>(), find("xy"))
        assertEquals(places, find("  "))
    }
}
