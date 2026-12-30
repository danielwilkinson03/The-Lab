package com.thelab.food.today

import com.thelab.core.FeaturePart
import com.thelab.core.data.CUSTOM_FOOD
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Nutrient
import com.thelab.core.data.RECIPE
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.food.custom.CUSTOM_PREFIX
import com.thelab.food.custom.RECIPE_PREFIX
import com.thelab.food.custom.asFood
import com.thelab.food.library.Food
import com.thelab.food.library.FoodOrigin
import com.thelab.food.library.Measure
import com.thelab.food.library.Portion
import com.thelab.food.library.isUnit
import com.thelab.food.library.units
import com.thelab.food.library.usualPortion
import com.thelab.food.log.HISTORY_DAYS
import com.thelab.food.log.LogTime
import com.thelab.food.log.asFood
import com.thelab.food.log.foodKey
import com.thelab.food.log.hasAmount
import com.thelab.food.log.isClaudesEstimate
import com.thelab.food.log.mealsIn
import com.thelab.food.log.portionLike
import com.thelab.food.log.toEntry
import com.thelab.food.log.total
import com.thelab.food.log.usualFoods
import com.thelab.food.log.with
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.log2

/*
 * Works out a dinner or snack that takes up what is left of a day, from the owner's own foods and recipes. It only
 * suggests: nothing is saved until the owner logs or plans one.
 */

val FINISH_PART = FeaturePart("food.finish", "Finish my day", "Suggests a dinner or snack that fits what's left today")

/** Food to eat together, with amounts that fit. [after] is the day once all of it is eaten. */
internal data class Idea(val foods: List<FoodEntry>, val after: DayFood)

/** What the ideas are made of. [unlogged] foods were made by the owner but not eaten lately, with one usual serving. */
internal class Pantry(val history: List<Record<FoodEntry>>, private val own: Map<String, Food>, val unlogged: List<FoodEntry>) {
    /**
     * The food of [entry] as it is now, with last time's amount. `null` when it has no amount or numbers to work with,
     * or was deleted since. A plate that Claude estimated from a photo is left out too: its numbers are too rough to land on.
     */
    fun current(entry: FoodEntry): FoodEntry? {
        if (!entry.hasAmount || entry.isClaudesEstimate) return null
        val id = entry.foodId ?: return entry.takeIf { it.isKnown }
        if (!id.startsWith(CUSTOM_PREFIX) && !id.startsWith(RECIPE_PREFIX)) return entry.takeIf { it.isKnown }
        val food = own[id] ?: return null
        return (food.portionLike(entry) ?: food.usualPortion()).byWeight().toEntry(LogTime(entry.day, entry.at)).takeIf { it.isKnown }
    }
}

internal fun Reader.pantry(now: ZonedDateTime): Pantry {
    val today = now.toLocalDate()
    val history = between(FOOD_ENTRY, today.minusDays(HISTORY_DAYS), today)
    val recipes = all(RECIPE)
    val customs = all(CUSTOM_FOOD)
    // Something like flour, typed in only to cook with, is not a snack.
    val ingredients = recipes.flatMap { it.data.ingredients }.map { it.name to it.brand }.toSet()
    val logged = history.mapNotNull { it.data.foodId }.toSet()
    val unlogged = recipes.map { it.asFood() } + customs.filter { (it.data.name to it.data.brand) !in ingredients }.map { it.asFood() }
    return Pantry(
        history,
        own = (recipes.map { it.asFood() } + customs.map { it.asFood() }).associateBy { it.id },
        unlogged = unlogged.filter { it.id !in logged }
            .map { it.usualPortion().byWeight().toEntry(LogTime(today, now.toOffsetDateTime())) }.filter { it.isKnown },
    )
}

/** False when there is too little left to eat for, or when it isn't known. */
internal val DayFood.canBeFinished get() = (left().first().left ?: BigDecimal.ZERO) >= LEAST_KCAL

/**
 * The meals and snacks that come closest to what is left on this day, best first. None goes over the calories.
 *
 * @param now looks at what is usually eaten from about this time until the end of the day, or at any time when that gives nothing.
 * @param without the [foodKey]s of foods the owner doesn't want now.
 */
internal fun DayFood.ideas(pantry: Pantry, now: ZonedDateTime, without: Set<String> = emptySet()): List<Idea> {
    if (!canBeFinished) return emptyList()
    val today = now.toLocalDate()
    // Today's own food would only suggest the same meal twice in a row.
    val before = pantry.history.filter { it.data.day < today }
    return ideas(before.filter { it.data.isFrom(now.toLocalTime()) }, pantry, now, without).ifEmpty { ideas(before, pantry, now, without) }
}

private fun DayFood.ideas(history: List<Record<FoodEntry>>, pantry: Pantry, now: ZonedDateTime, without: Set<String>): List<Idea> {
    fun usable(entries: List<FoodEntry>) = entries.mapNotNull(pantry::current).filter { it.foodKey !in without }
    val meals = mealsIn(history.map { it.data })
    val alone = meals.mapNotNull { it.foods.singleOrNull() }.toSet()
    val usual = usable(usualFoods(history, now.toLocalDate(), now.toLocalTime(), limit = MOST_FOODS).map { it.data })
    val unlogged = usable(pantry.unlogged)

    // Oil or butter is never a meal by itself, so a food has to have been one before, or be the owner's own making.
    val mains = usual.filter { it.foodKey in alone || it.source == FoodOrigin.RECIPE.code } + unlogged
    val eaten = meals.filter { it.foods.size in 2..MOST_TOGETHER && it.entries.size == it.foods.size }
        // The latest amounts of each set of foods.
        .associateBy { it.foods }.values
        .map { usable(it.entries) to it.foods.size }.filter { (foods, size) -> foods.size == size }.map { it.first }
    val known = eaten.map { foods -> foods.map { it.foodKey }.toSet() }.toSet()
    val pairs = mains.take(MOST_FOODS * 2).flatMap { main -> usual.filter { it.foodKey != main.foodKey }.map { listOf(main, it) } }
        .distinctBy { pair -> pair.map { it.foodKey }.toSet() }.filter { pair -> pair.map { it.foodKey }.toSet() !in known }

    val ranked = (mains.map { listOf(it) to 0.0 } + eaten.map { it to 0.0 } + pairs.map { it to NEVER_TOGETHER })
        .mapNotNull { (foods, extra) -> fit(foods)?.let { (idea, miss) -> idea to miss + extra } }
        .sortedBy { it.second }
    val best = ranked.firstOrNull()?.second ?: return emptyList()
    val times = mutableMapOf<String, Int>()
    return buildList {
        for ((idea, miss) in ranked) {
            if (size == MOST_IDEAS || miss > best + MUCH_WORSE) break
            val keys = idea.foods.map { it.foodKey }
            // Otherwise every idea could be the same chicken with something else beside it.
            if (keys.any { (times[it] ?: 0) >= 2 }) continue
            keys.forEach { times[it] = (times[it] ?: 0) + 1 }
            add(idea)
        }
    }
}

/** One food of an idea: how many [step]s of it are sensible, and what one step adds. */
private class Choice(val entry: FoodEntry) {
    val portion: Portion = entry.asFood().let { it.portionLike(entry)!! }
    val step: BigDecimal = portion.step()
    private val usual = portion.amount.toDouble() / step.toDouble()
    private val least = maxOf(1, kotlin.math.ceil(usual / 2).toInt())
    val range = least..maxOf(least, (usual * 2).toInt())
    val start = Math.round(usual).toInt().coerceIn(range)
    val adds = FITTED.map { n -> (n.of(entry.nutrients) ?: 0) / 1000.0 / usual }

    /** How far from the usual amount this is, so that a normal plate wins from an odd one that fits as well. */
    fun oddness(steps: Int) = abs(log2(steps / usual))

    fun at(steps: Int) = entry.with(portion.copy(amount = step * BigDecimal(steps)))
}

/** The amounts of [foods] that come closest, and by how much they miss. `null` when even the least of it is too much. */
private fun DayFood.fit(foods: List<FoodEntry>): Pair<Idea, Double>? {
    val room = FITTED.map { n -> n.of(targets!!)?.let { target -> (target - (n.of(food.totals) ?: 0)) / 1000.0 }.takeIf { food.entries == 0 || n.of(food.totals) != null } }
    val choices = foods.map(::Choice)
    val steps = IntArray(choices.size) { choices[it].start }
    fun miss(): Double = FITTED.indices.sumOf { n -> room[n]?.let { missed(FITTED[n], it - choices.indices.sumOf { i -> choices[i].adds[n] * steps[i] }) } ?: 0.0 } +
        choices.indices.sumOf { choices[it].oddness(steps[it]) } * ODD

    // Moves one or two amounts at a time for as long as that helps, first by a lot and then by less. Moving two at
    // once finds the trade between foods that moving one can't.
    var best = miss()
    fun tryMove(moves: List<Pair<Int, Int>>): Boolean {
        if (moves.any { (i, by) -> steps[i] + by !in choices[i].range }) return false
        moves.forEach { (i, by) -> steps[i] += by }
        val now = miss()
        if (now < best - 1e-9) {
            best = now
            return true
        }
        moves.forEach { (i, by) -> steps[i] -= by }
        return false
    }
    val sizes = generateSequence(1) { it * 2 }.takeWhile { size -> choices.any { size <= it.range.last - it.range.first } }.toList().reversed()
    for (size in sizes) {
        do {
            var moved = false
            for (i in steps.indices) for (a in listOf(size, -size)) {
                if (tryMove(listOf(i to a))) moved = true
                for (j in 0 until i) for (b in listOf(size, -size, 1, -1)) if (tryMove(listOf(i to a, j to b))) moved = true
            }
        } while (moved)
    }
    val entries = choices.mapIndexed { i, choice -> choice.at(steps[i]) }
    if (entries.any { !it.canBeSaved }) return null
    val total = entries.map { it.nutrients }.total()
    val left = Nutrient.ENERGY.of(targets!!)!! - (Nutrient.ENERGY.of(food.totals) ?: 0)
    return if (total.energyCal!! > left) null else Idea(entries, plus(total)) to best
}

/**
 * How bad it is to end with [left] of [nutrient], in calories. Going over the calories is the worst. Protein is there
 * to be reached, and carbs and fat matter less than both.
 */
internal fun missed(nutrient: Nutrient, left: Double): Double = when (nutrient) {
    Nutrient.ENERGY -> if (left < 0) -left * 20 else left
    Nutrient.PROTEIN -> if (left < 0) -left * 2 else left * 8
    Nutrient.CARBS -> abs(left) * 2
    Nutrient.FAT -> if (left < 0) -left * 7 else left * 2
    Nutrient.FIBER -> 0.0
}

/** What is weighed changes by 5 g, and small amounts by 1 g. What is counted changes by halves, or by whole ones when there are several. */
private fun Portion.step(): BigDecimal {
    val one = BigDecimal.ONE
    val half = BigDecimal("0.5")
    val isFine = food.measure != Measure.SERVINGS && serving.isUnit
    return when {
        isFine && serving.size.compareTo(one) == 0 -> if (amount >= BigDecimal(50)) BigDecimal(5) else one
        isFine -> if (amount >= BigDecimal(2)) half else BigDecimal("0.1")
        amount < half -> amount
        amount >= BigDecimal(2) && amount.remainder(one).signum() == 0 -> one
        else -> half
    }
}

/** A recipe that was weighed can be served to the gram. */
private fun Portion.byWeight(): Portion =
    if (food.origin != FoodOrigin.RECIPE || food.measure != Measure.GRAMS || serving.isUnit) this
    else Portion(food, size.setScale(0, RoundingMode.HALF_UP).max(BigDecimal.ONE), Measure.GRAMS.units.first())

/** Eaten from about [time] until the end of its day, also when that was after midnight. */
internal fun FoodEntry.isFrom(time: LocalTime) = !at.toLocalDateTime().isBefore(day.atTime(time).minusMinutes(EARLY_MINUTES))

/** A sum with a gap in it can't land on anything. */
private val FoodEntry.isKnown get() = (energyCal ?: 0) > 0 && proteinMg != null && carbsMg != null && fatMg != null

private val FITTED = listOf(Nutrient.ENERGY, Nutrient.PROTEIN, Nutrient.CARBS, Nutrient.FAT)
private val LEAST_KCAL = BigDecimal(50)
private const val EARLY_MINUTES = 90L
private const val MOST_FOODS = 25
private const val MOST_TOGETHER = 5
private const val MOST_IDEAS = 4

/* All in calories, like [missed]. */
private const val ODD = 40.0
private const val NEVER_TOGETHER = 60.0
private const val MUCH_WORSE = 400.0
