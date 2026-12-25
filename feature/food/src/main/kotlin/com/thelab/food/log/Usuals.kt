package com.thelab.food.log

import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Record
import com.thelab.food.plan.PlannedMeal
import com.thelab.food.plan.isAround
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.pow

/*
 * Works out what the owner usually eats around a time of day, from the log alone. Nothing extra is saved, so
 * it can never disagree with the log.
 */

/** How far back to look. Older habits have faded to almost nothing by then. */
const val HISTORY_DAYS = 90L

/** Food eaten together: each entry within [SAME_MEAL] of the one before. */
data class Meal(val entries: List<FoodEntry>) {
    val day = entries.first().day
    val foods = entries.map { it.foodKey }.toSet()

    fun alike(other: Meal) = (foods intersect other.foods).size.toDouble() / (foods union other.foods).size
}

/** The same for every entry of one food. */
val FoodEntry.foodKey get() = foodId ?: "$source|${name.trim().lowercase()}|${brand?.trim()?.lowercase().orEmpty()}"

/** The name of an entry that holds the total of a day brought over from MacroFactor. */
const val WHOLE_DAY_NAME = "Whole day in MacroFactor"

/** Numbers typed in without a name say nothing about what was eaten, and neither does the total of a day. */
internal val FoodEntry.isNamed get() = (source != QUICK_ADD || name != QUICK_ADD_NAME) && name != WHOLE_DAY_NAME

fun mealsIn(entries: List<FoodEntry>): List<Meal> = entries.groupBy { it.day }.values.flatMap { day ->
    val meals = mutableListOf<MutableList<FoodEntry>>()
    for (entry in day.sortedBy { it.at }) {
        val last = meals.lastOrNull()
        if (last != null && Duration.between(last.last().at, entry.at) <= SAME_MEAL) last += entry else meals += mutableListOf(entry)
    }
    meals.map(::Meal)
}

/**
 * Each food once, the most usual around [time] first, with the serving eaten last around then. A food eaten
 * often lately comes before one eaten long ago, and other times of day count a little. Food logged [today]
 * doesn't change the order, so the list never moves under a thumb that is adding several.
 */
fun usualFoods(history: List<Record<FoodEntry>>, today: LocalDate, time: LocalTime, limit: Int = 15): List<Record<FoodEntry>> =
    history.filter { it.data.isNamed }.groupBy { it.data.foodKey }.values
        .map { times ->
            val latest = times.filter { it.data.isAround(time) }.ifEmpty { times }.maxBy { it.data.at }
            val score = times.map { it.data }.filter { it.day != today }
                .sumOf { it.day.weight(today) * if (it.isAround(time)) 1.0 else OTHER_TIMES }
            latest to score
        }
        .sortedByDescending { it.second }
        .take(limit)
        .map { it.first }

/**
 * Meals that were eaten more than once around [time], the most usual first. Each is a real meal from the log, so
 * two breakfasts that take turns are never mixed into one.
 */
fun usualMeals(history: List<FoodEntry>, today: LocalDate, time: LocalTime, limit: Int = 3): List<Meal> {
    val meals = mealsIn(history.filter { it.isNamed }).filter { it.entries.first().isAround(time) }
    val ranked = meals
        .mapNotNull { meal ->
            val similar = meals.filter { meal.alike(it) >= ALIKE }
            if (similar.size < 2) null else meal to similar.sumOf { meal.alike(it) * it.day.weight(today) }
        }
        .sortedWith(compareByDescending<Pair<Meal, Double>> { it.second }.thenByDescending { it.first.entries.first().at })
        .map { it.first }
    return buildList {
        for (meal in ranked) if (size < limit && none { it.alike(meal) >= ALIKE }) add(meal)
    }
}

/** When [meal] or one like it was eaten around [time], on each day it was. */
fun timesOf(meal: Meal, history: List<FoodEntry>, time: LocalTime): Map<LocalDate, LocalTime> =
    mealsIn(history).filter { it.entries.first().isAround(time) && meal.alike(it) >= ALIKE }.associate { it.day to it.entries.first().at.toLocalTime() }

/**
 * Whether this usual meal is worth offering at [now]: none of it is in [eaten], and nothing in [planned] takes its place.
 * Eaten a little early still counts, so this looks around the meal's usual time as well as around now.
 */
fun Meal.isStillOpen(now: LocalTime, eaten: List<FoodEntry>, planned: List<PlannedMeal>): Boolean {
    val times = listOf(now, entries.first().at.toLocalTime())
    return eaten.none { it.foodKey in foods && times.any(it::isAround) } && planned.none { times.any(it::isAround) }
}

/**
 * The meals of an ordinary day in the order they are eaten, for planning one ahead. At most one for each time of day,
 * and none that is rare next to the others: a dinner that is always different is left open.
 */
fun usualDay(history: List<FoodEntry>, today: LocalDate): List<Meal> {
    val meals = mealsIn(history.filter { it.isNamed && it.day <= today })
    val ranked = meals
        .mapNotNull { meal ->
            val time = meal.entries.first().at.toLocalTime()
            val similar = meals.filter { it.entries.first().isAround(time) && meal.alike(it) >= ALIKE }
            if (similar.size < 2) null else meal to similar.sumOf { meal.alike(it) * it.day.weight(today) }
        }
        .sortedWith(compareByDescending<Pair<Meal, Double>> { it.second }.thenByDescending { it.first.entries.first().at })
    val chosen = buildList<Meal> {
        for ((meal, score) in ranked) {
            if (score >= ranked.first().second * RARE && none { it.entries.first().isAround(meal.entries.first().at.toLocalTime()) }) add(meal)
        }
    }
    return chosen.sortedBy { meal -> meal.entries.first().at.toLocalDateTime().minusDays(meal.day.toEpochDay()) }
}

fun FoodEntry.isAround(time: LocalTime) = at.toLocalTime().isAround(time)

internal fun LocalTime.isAround(time: LocalTime): Boolean {
    val apart = abs(ChronoUnit.MINUTES.between(this, time))
    return minOf(apart, 24 * 60 - apart) <= AROUND_MINUTES
}

internal fun LocalDate.weight(today: LocalDate) = 0.5.pow(abs(ChronoUnit.DAYS.between(this, today)) / HALF_AS_MUCH_DAYS)

internal val SAME_MEAL: Duration = Duration.ofMinutes(45)
private const val AROUND_MINUTES = 90
private const val HALF_AS_MUCH_DAYS = 21.0
private const val OTHER_TIMES = 0.15
internal const val ALIKE = 0.5
private const val RARE = 0.25
