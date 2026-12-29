package com.thelab.food.restaurants

import com.thelab.core.data.FoodEntry
import com.thelab.core.data.MenuItem
import com.thelab.core.data.Nutrient
import com.thelab.core.data.RestaurantMenu
import com.thelab.core.data.Record
import com.thelab.food.library.Food
import com.thelab.food.library.Measure
import com.thelab.food.library.Portion
import com.thelab.food.log.LATE_NIGHT_ENDS
import com.thelab.food.log.LogTime
import com.thelab.food.log.isAround
import com.thelab.food.log.toEntry
import com.thelab.food.log.total
import com.thelab.food.today.DayFood
import com.thelab.food.today.Idea
import com.thelab.food.today.isFrom
import com.thelab.food.today.missed
import com.thelab.food.today.plus
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/*
 * Works out what to order from a saved menu. It only uses the restaurant's own numbers and only suggests: nothing is
 * saved until the owner logs or plans an order.
 */

/** What comes first in the list. */
internal enum class OrderBy(val label: String) { FIT("Best fit"), PROTEIN("Most protein"), LIGHT("Lightest") }

/** How much of what is left today this meal may take. */
internal enum class Share(val label: String, val of: Double) { ALL("All that's left", 1.0), HALF("About half", 0.5), THIRD("About a third", 1.0 / 3) }

/**
 * Orders to choose from, best first.
 *
 * @property goesOver nothing on this menu fits in what is left, so these are the smallest.
 * @property onlyDrinks this menu has no meals. Filling up on lattes helps nobody, so drinks have no [OrderBy.FIT].
 * @property withoutBreakfast it is too late for the part of the menu with that name.
 */
internal data class Orders(val ideas: List<Idea>, val goesOver: Boolean = false, val onlyDrinks: Boolean = false, val withoutBreakfast: Boolean = false)

/**
 * The share of the rest of the day that a meal at [time] usually takes, from days in [history] with food around then.
 * With too few of those it goes by the clock.
 *
 * @param isLast all later meals are planned already, so what is left is meant for this one.
 */
internal fun usualShare(history: List<FoodEntry>, day: LocalDate, time: LocalTime, isLast: Boolean): Share {
    if (isLast) return Share.ALL
    val shares = history.filter { it.day < day && it.day >= day.minusDays(SHARE_DAYS) }.groupBy { it.day }.values.mapNotNull { entries ->
        val rest = entries.filter { it.isFrom(time) }
        val meal = rest.filter { it.isAround(time) }.sumOf { it.nutrients.energyCal ?: 0 }
        val all = rest.sumOf { it.nutrients.energyCal ?: 0 }
        if (meal > 0) meal.toDouble() / all else null
    }.sorted()
    if (shares.size >= ENOUGH_DAYS) {
        val usual = shares[shares.size / 2]
        return if (usual >= 0.75) Share.ALL else if (usual >= 0.42) Share.HALF else Share.THIRD
    }
    return when (time.hour) {
        in LATE_NIGHT_ENDS..9 -> Share.THIRD
        in 10..15 -> Share.HALF
        else -> Share.ALL
    }
}

/**
 * Up to [MOST_ORDERS] orders of one to three items from this menu.
 *
 * @param without the ids of items the owner doesn't want now.
 */
internal fun DayFood.orders(menu: Record<RestaurantMenu>, time: LogTime, by: OrderBy, share: Share, without: Set<String> = emptySet()): Orders {
    val items = menu.foods().zip(menu.data.items) { food, item -> Item(food, kindOf(item), "breakfast" in item.section.lowercase()) }
        .filter { it.food.id !in without && (it.food.nutrients.energyCal ?: 0) > 0 }
    val isMorning = time.at.toLocalTime().let { it.hour >= LATE_NIGHT_ENDS && it < BREAKFAST_ENDS }
    val now = items.filter { it.isBreakfast == isMorning || it.kind == Kind.DRINK }.takeIf { some -> some.any { it.isMain && it.kind != Kind.DRINK } } ?: items
    val withoutBreakfast = !isMorning && items.any { it.isBreakfast } && now.none { it.isBreakfast }
    val food = now.filter { it.kind == Kind.FOOD || it.kind == Kind.SIDE }
    val sides = food.filter { !it.isMain }
    val onlyDrinks = food.isEmpty()
    // Without a real meal on the menu, a side has to do.
    val mains = if (onlyDrinks) now.filter { it.kind == Kind.DRINK || it.kind == Kind.SWEET } else now.filter { it.isMain }.ifEmpty { sides }

    val left = targets?.energyCal?.let { it - (this.food.totals.energyCal ?: 0) }?.div(1000.0)
    val room = FITTED.map { n -> n.of(targets ?: return@map null)?.let { (it - (n.of(this.food.totals) ?: 0)) / 1000.0 * share.of } }
    // Without a target, nobody wants a platter for ten as the order with the most protein.
    val most = left ?: MOST_WITHOUT_TARGET
    val fits = { order: Candidate -> order.adds[0] <= most }
    fun finish(ranked: List<Candidate>, goesOver: Boolean = false) =
        Orders(ranked.varied(if (goesOver) MOST_OVER else MOST_ORDERS).map { it.toIdea(this, time) }, goesOver, onlyDrinks, withoutBreakfast)

    val single = mains.map { Candidate(listOf(it to 1)) }
    if (single.none(fits)) return finish(single.sortedBy { it.adds[0] }, goesOver = left != null)
    if (by == OrderBy.LIGHT || (onlyDrinks && by == OrderBy.FIT)) return finish(single.filter(fits).sortedBy { it.adds[0] })
    if (onlyDrinks) return finish(single.filter(fits).sortedByDescending { it.adds[1] })

    val alone = mains.flatMap { main -> (1..main.most).map { Candidate(listOf(main to it)) } }.filter(fits)
    val withSecond = alone.flatMap { order -> (sides + mains).filter { it.goesWith(order.items[0].first) }.map { order + it } }.filter(fits)
    if (by == OrderBy.PROTEIN) {
        val meal = room[0] ?: most
        val all = (alone + withSecond)
        return finish(all.filter { it.adds[0] <= meal }.ifEmpty { all }.sortedWith(compareByDescending<Candidate> { it.adds[1] }.thenBy { it.adds[0] }))
    }
    fun miss(order: Candidate) = order.effort + FITTED.indices.sumOf { n -> room[n]?.let { missed(it - order.adds[n], n) } ?: 0.0 }
    val two = (alone + withSecond).map { it to miss(it) }.sortedBy { it.second }
    val three = two.map { it.first }.filter { it.items.size == 2 }.take(TRIED_WITH_THIRD)
        .flatMap { order -> sides.filter { side -> order.items.none { it.first.name == side.name } }.map { order + it } }.filter(fits).map { it to miss(it) }
    return finish((two + three).sortedBy { it.second }.map { it.first })
}

/** Like [missed], but a bit more than this meal's share is fine: [fits] already made sure that it isn't more than is left. */
private fun missed(left: Double, n: Int) = if (n == 0 && left < 0) -left * 3 else missed(FITTED[n], left)

private enum class Kind { FOOD, SIDE, DRINK, SWEET, EXTRA }

private class Item(val food: Food, val kind: Kind, val isBreakfast: Boolean) {
    /** Without the size or the count, so that five sizes of one dish are one suggestion. */
    val name = food.name.lowercase().replace(COUNT, "").split(VARIANT, limit = 2)[0].replace(SIZE, "").trim().ifEmpty { food.name.lowercase() }
    val adds = FITTED.map { n -> (n.of(food.nutrients) ?: 0) / 1000.0 }.toDoubleArray()

    /** A meal by itself. Some restaurants publish only calories, so protein can be unknown. */
    val isMain = when (kind) {
        Kind.FOOD -> if (food.nutrients.proteinMg == null) adds[0] >= 200 else adds[1] >= 12
        // A protein shake, but not a milkshake.
        Kind.DRINK -> adds[1] >= 18 && adds[1] * 4 >= adds[0] * 0.3
        else -> false
    }

    private val serving = food.servings.first().label.lowercase()

    /** Someone may well eat three slices or pieces, but not three burgers. */
    val most = if (kind == Kind.DRINK || !PIECE.containsMatchIn(serving) || adds[0] > 450) 1 else if (adds[0] > 350) 2 else 3

    /** Nobody orders two drinks, or two whole pizzas to have a slice of each. */
    fun goesWith(other: Item) = name != other.name && (kind != Kind.DRINK || other.kind != Kind.DRINK) && !(PART.containsMatchIn(serving) && PART.containsMatchIn(other.serving))
}

private class Candidate(val items: List<Pair<Item, Int>>) {
    val adds = DoubleArray(FITTED.size) { n -> items.sumOf { (item, count) -> item.adds[n] * count } }

    /** Of two orders that fit as well, the simpler one wins. In calories, like [missed]. */
    val effort = (items.size - 1) * 40.0 + items.sumOf { it.second - 1 } * 25.0 + (items.count { it.first.isMain } - 1).coerceAtLeast(0) * 60.0

    operator fun plus(item: Item) = Candidate(items + (item to 1))

    fun toIdea(day: DayFood, time: LogTime): Idea {
        val foods = items.map { (item, count) -> Portion(item.food, BigDecimal(count), item.food.servings.first()).toEntry(time) }
        return Idea(foods, day.plus(foods.map { it.nutrients }.total()))
    }
}

private fun List<Candidate>.varied(most: Int): List<Candidate> {
    val times = mutableMapOf<String, Int>()
    return buildList {
        for (order in this@varied) {
            if (size == most) break
            val names = order.items.map { it.first.name }
            // Otherwise it would be the same sandwich five times, with something else beside it.
            if ((times[names[0]] ?: 0) >= 1 || names.any { (times[it] ?: 0) >= 2 }) continue
            names.forEach { times[it] = (times[it] ?: 0) + 1 }
            add(order)
        }
    }
}

/** Menus only have headings and names to go by. Headings are the better guide, except for something to add to a dish. */
private fun kindOf(item: MenuItem): Kind {
    val section = item.section.lowercase()
    val name = item.name.lowercase()
    return when {
        NOT_FOR_ONE.containsMatchIn(section) || NOT_FOR_ONE.containsMatchIn(name) -> Kind.EXTRA
        ADDED_TO_SOMETHING.containsMatchIn(section) || ONLY_ADDED.containsMatchIn(name) -> Kind.EXTRA
        SIDES.containsMatchIn(section) -> Kind.SIDE
        SWEETS.containsMatchIn(section) -> Kind.SWEET
        DRINKS.containsMatchIn(section) -> Kind.DRINK
        SWEETS.containsMatchIn(name) -> Kind.SWEET
        DRINKS_BY_NAME.containsMatchIn(name) || CUP.containsMatchIn(item.servingName.lowercase()) -> Kind.DRINK
        else -> Kind.FOOD
    }
}

private val NOT_FOR_ONE = Regex("\\b(catering|gallon|quart|pint|party|family|platter|tray|kids?|child|children|toddler|cocktails?|wines?|spirits)\\b")
private val ADDED_TO_SOMETHING = Regex("\\b(sauces?|dressings?|toppings?|dips?|dipping|condiments?|add-?ons?|extras?|(meal|plate) parts|rubs?|seasonings?|flavou?rs?|mixers?|buns?|proteins|protein options|spreads?|accompaniments?|make it|syrups?)\\b")
private val ONLY_ADDED = Regex("(\\b(sauce|dressing|gravy|syrup|dip|packet)( \\(.*\\))?$)|\\btoppings?\\b|, add |^add |, extra |\\((cub|mixed) ")
private val SIDES = Regex("\\b(sides?|base|vegetables?|veggies)\\b")
private val SWEETS = Regex("\\b(desserts?|treats?|sweets?|bakery|bakes|pastr(y|ies)|dough?nuts?|donuts?|custards?|cookies?|pies?|cakes?|brownies?|sundaes?|frost\\w*|ice cream|frozen|soft serve|candy)\\b")
private val DRINKS = Regex("\\b(drinks?|beverages?|coffees?|teas?|lattes?|espressos?|brews?|sodas?|refreshers?|energy|matcha|chai|macchiatos?|cappuccinos?|americanos?|mochas?|lemonades?|smoothies|shakes|juices?|hot chocolate|cocoa|mocktails?|zero proof|chillers?|blended)\\b")
private val DRINKS_BY_NAME = Regex("\\b(iced|latte|cold brew|lemonade|smoothie|shake|juice|soda|cola|fl oz|bottled)\\b")
private val CUP = Regex("\\b(small|medium|large|xl),? \\(?\\d+ (fl )?oz")
private val COUNT = Regex("^\\d+[ -]?(ct|count|pc|pcs|pieces?)?\\.? ")
private val VARIANT = Regex(" w/| with |,| \\(| - | – |:")
private val SIZE = Regex("\\b(small|medium|large|regular|mini|single|double|triple)\\b")
private val PART = Regex("\\b1/")
private val PIECE = Regex("\\b(slices?|pieces?|pcs?|oz|rolls?|fingers?|sliders?|tacos?|wings?)\\b|1/")

private val FITTED = listOf(Nutrient.ENERGY, Nutrient.PROTEIN, Nutrient.CARBS, Nutrient.FAT)
private val BREAKFAST_ENDS = LocalTime.of(10, 30)
private const val SHARE_DAYS = 28L
private const val ENOUGH_DAYS = 5
private const val MOST_ORDERS = 5
private const val MOST_OVER = 3
private const val TRIED_WITH_THIRD = 40
private const val MOST_WITHOUT_TARGET = 1200.0
