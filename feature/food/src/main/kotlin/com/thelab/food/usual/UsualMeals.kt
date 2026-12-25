package com.thelab.food.usual

import com.thelab.core.data.FoodEntry
import com.thelab.core.data.USUAL_DAYS
import com.thelab.core.data.usualTime
import com.thelab.food.log.ALIKE
import com.thelab.food.log.Meal
import com.thelab.food.log.SAME_MEAL
import com.thelab.food.log.foodKey
import com.thelab.food.log.isAround
import com.thelab.food.log.isNamed
import com.thelab.food.log.isStillOpen
import com.thelab.food.log.mealsIn
import com.thelab.food.log.total
import com.thelab.food.log.weight
import com.thelab.food.plan.PlannedMeal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/*
 * Which meals are regular enough to bring up without being asked, and when. Stricter than the suggestions inside the
 * app: those wait to be looked at, but this one interrupts. Worked out from the log alone, so nothing extra is saved.
 */

/** A meal that is eaten on most days it could be, at about the same time. [weekdays] are the days it belongs to. */
data class UsualMeal(val meal: Meal, val at: LocalTime, val weekdays: Set<DayOfWeek>) {
    /** The same for this meal all day long, even when its numbers change. */
    val key = meal.foods.sorted().joinToString("\n")
}

/**
 * The meals to expect on [today], going by the days before it. A meal that is only eaten on some weekdays, such as a
 * shake on training days or pancakes on Saturday, is only expected on those.
 */
fun mealsToExpect(history: List<FoodEntry>, today: LocalDate): List<UsualMeal> {
    val recent = history.filter { it.day < today && it.day >= today.minusDays(USUAL_DAYS) }
    val days = recent.map { it.day }.toSet()
    // What was eaten after midnight counts toward the day before, which is over by then.
    val meals = mealsIn(recent.filter { it.isNamed }).filter { it.entries.first().at.toLocalDate() == it.day }
    val regular = meals.mapNotNull { meal ->
        val similar = meals.filter { it.entries.first().isAround(meal.time) && meal.alike(it) >= ALIKE }
        regular(meal, similar, days, today)?.let { it to similar.sumOf { other -> meal.alike(other) * other.day.weight(today) } }
    }.sortedWith(compareByDescending<Pair<Regular, Double>> { it.second }.thenByDescending { it.first.usual.meal.day }).map { it.first }

    val chosen = mutableListOf<Regular>()
    for (next in regular) {
        val taken = chosen.filter { it.takesPlaceOf(next) }.flatMap { it.usual.weekdays }.toSet()
        val weekdays = next.usual.weekdays - taken
        if (weekdays.isNotEmpty()) chosen += next.copy(usual = next.usual.copy(weekdays = weekdays))
    }
    return chosen.map { it.usual }.sortedBy { it.at }
}

/** [eatenOn] are the days it was eaten. */
private data class Regular(val usual: UsualMeal, val eatenOn: Set<LocalDate>) {
    /** Two breakfasts that take turns are one or the other. Lunch and the shake that follows it are both. */
    fun takesPlaceOf(other: Regular) = usual.at.isAround(other.usual.at) &&
        (usual.meal.alike(other.usual.meal) >= ALIKE || (eatenOn intersect other.eatenOn).size * 2 < other.eatenOn.size)
}

/** `null` when [meal] isn't regular enough. [similar] are all the times it was eaten, itself included. */
private fun regular(meal: Meal, similar: List<Meal>, days: Set<LocalDate>, today: LocalDate): Regular? {
    val times = similar.associate { it.day to it.time }
    if (times.size < TIMES_EATEN) return null
    val weekdays = DayOfWeek.entries.filter { weekday ->
        val latest = days.filter { it.dayOfWeek == weekday }.sortedDescending().take(WEEKS)
        // After a week or less, nothing is known about single weekdays yet.
        latest.size < 2 || latest.count { it in times } * 3 >= latest.size
    }.toSet()
    val on = days.filter { it.dayOfWeek in weekdays }
    // The time zone doesn't matter: these are all times on the clock.
    fun likelyAt(time: LocalTime) = usualTime(times, on, today.atTime(time).atZone(ZoneOffset.UTC))
    val at = likelyAt(LocalTime.NOON)!!.at.truncatedTo(ChronoUnit.MINUTES)
    return if (likelyAt(at)!!.fit < OFTEN) null else Regular(UsualMeal(meal, at, weekdays), times.keys)
}

/** Whether to bring up this meal now: its time has come, and neither it nor anything in its place was eaten or planned. */
fun UsualMeal.isOpen(now: LocalDateTime, eaten: List<FoodEntry>, planned: List<PlannedMeal>, others: List<UsualMeal>): Boolean {
    val time = now.toLocalDate().atTime(at)
    if (now < time || now >= time.plusHours(HOURS_SHOWN)) return false
    val onTime = Meal(meal.entries.map { it.copy(at = time.atOffset(it.at.offset)) })
    if (!onTime.isStillOpen(now.toLocalTime(), eaten, planned)) return false
    // Something else of some size around its time was likely this meal, only different today. Coffee before breakfast isn't.
    val expected = others.filter { it.key != key }.flatMap { it.meal.foods }.toSet()
    val instead = eaten.filter { it.foodKey !in expected && it.at.toLocalDateTime() >= time - SAME_MEAL }
    return instead.isEmpty() || instead.kcal() * 2 < meal.entries.kcal()
}

/** Whether it is still early enough to interrupt for this meal, also when the phone was off at its time. */
fun UsualMeal.isOnTime(now: LocalDateTime) = now < now.toLocalDate().atTime(at).plusHours(1)

/** The first time after [now] that one of these meals comes up, within a week. */
fun List<UsualMeal>.next(now: LocalDateTime): LocalDateTime? = (0L..7L).firstNotNullOfOrNull { days ->
    val day = now.toLocalDate().plusDays(days)
    filter { day.dayOfWeek in it.weekdays }.map { day.atTime(it.at) }.filter { it > now }.minOrNull()
}

private val Meal.time get() = entries.first().at.toLocalTime()

private fun List<FoodEntry>.kcal() = map { it.nutrients }.total().energyCal ?: 0

/** Eaten on fewer days than this, it may be chance. */
private const val TIMES_EATEN = 3

/** The share of days on which it has to be eaten around its time, with recent days counting more. */
private const val OFTEN = 0.5

/** How many of the latest Mondays say whether it is eaten on Mondays. */
private const val WEEKS = 4

/** How long it stays on offer. */
internal const val HOURS_SHOWN = 3L
