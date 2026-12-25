package com.thelab.food.plan

import com.thelab.core.FeaturePart
import com.thelab.core.data.DayTargets
import com.thelab.core.data.FoodDay
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.PLANNED_FOOD
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.dayTargets
import com.thelab.core.data.daysThrough
import com.thelab.core.data.foodDays
import com.thelab.core.data.withPlanned
import com.thelab.food.log.FoodLog
import com.thelab.food.log.LATE_NIGHT_ENDS
import com.thelab.food.log.LogTime
import com.thelab.food.log.Meal
import com.thelab.food.log.isAround
import com.thelab.food.log.kcalText
import com.thelab.food.log.macroText
import com.thelab.food.log.moved
import com.thelab.food.today.DayFood
import com.thelab.food.today.left
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/*
 * Food planned ahead. It is saved apart from the food log and never counts as eaten until the owner logs it, which
 * moves it from the plan to the log.
 */

val PLAN_PART = FeaturePart("food.plan", "Meal plan", "Plan food for later. It counts once you log it")

/** How far ahead food can be planned. */
const val PLAN_DAYS = 7L

/** The food planned for one hour of a day. */
data class PlannedMeal(val day: LocalDate, val hour: Int, val foods: List<Record<FoodEntry>>) {
    val entries get() = foods.map { it.data }
    val afterMidnight get() = foods.first().data.at.toLocalDate() > day
}

/** Everything still in the plan, by day and in the order it will be eaten. Show it only after [FoodLog.upToDate]. */
fun Reader.plannedMeals(from: LocalDate, to: LocalDate = from): List<PlannedMeal> =
    between(PLANNED_FOOD, from, to)
        .sortedWith(compareBy({ it.data.day }, { it.data.at.toLocalDateTime() }))
        .groupBy { it.data.day to it.data.at.toLocalDateTime().run { toLocalDate() to hour } }
        .map { (key, foods) -> PlannedMeal(key.first, key.second.second, foods) }

/** The same meals with the current numbers of the owner's own foods and recipes, which is also what logging them saves. */
suspend fun FoodLog.upToDate(meals: List<PlannedMeal>): List<PlannedMeal> =
    meals.map { meal -> meal.copy(foods = meal.foods.map { it.copy(data = current(it.data)) }) }

/** Whether it can be logged already. Tomorrow's food can't have been eaten. */
fun PlannedMeal.canBeLogged(now: ZonedDateTime) = day <= now.toLocalDate()

/** True when it is logged as eaten now, and false when its time passed a while ago, so that it was likely eaten then. */
fun PlannedMeal.isLoggedNow(now: ZonedDateTime): Boolean {
    val today = now.toLocalDate()
    val stillThatDay = day == today || (day == today.minusDays(1) && now.hour < LATE_NIGHT_ENDS)
    return stillThatDay && now.toOffsetDateTime() <= foods.last().data.at.plusMinutes(FORGOTTEN_AFTER)
}

/** The one tap that turns a planned meal, or only some of its [foods], into food that was eaten. It can be undone. */
fun FoodLog.log(meal: PlannedMeal, now: ZonedDateTime, foods: List<Record<FoodEntry>> = meal.foods) {
    if (meal.canBeLogged(now)) logPlanned(foods, LogTime(meal.day, now.toOffsetDateTime()).takeIf { meal.isLoggedNow(now) })
}

/** Plans copies of [entries] on each of [days], at the same times. */
internal fun FoodLog.planOn(days: List<LocalDate>, entries: List<FoodEntry>, now: ZonedDateTime, text: String) =
    add(days.flatMap { day -> entries.map { it.copy(day = day, at = it.at.moved(it.day, day, now)) } }, plan = true, text = text)

/** One day in the weekly plan. [food] is what was logged, without the plan. */
internal data class PlanDay(val food: FoodDay, val targets: DayTargets?, val planned: List<PlannedMeal>) {
    val day get() = food.day
    val isEmpty get() = planned.isEmpty() && food.entries == 0
}

internal fun Reader.planDays(from: LocalDate, to: LocalDate): List<PlanDay> {
    val meals = plannedMeals(from, to).groupBy { it.day }
    val targets = dayTargets(from, to)
    val food = foodDays(from, to).associateBy { it.day }
    return from.daysThrough(to).map { PlanDay(food.getValue(it), targets.on(it), meals[it].orEmpty()) }
}

internal fun PlanDay.withPlan(targetsShown: Boolean) =
    DayFood(food.withPlanned(planned.flatMap { it.entries }), targets?.nutrients.takeIf { targetsShown }, targets?.type.takeIf { targetsShown }, targets?.shiftCal?.takeIf { targetsShown } ?: 0)

/** What is left of the targets once the plan is eaten: calories, then macros. Without targets, what it adds up to. */
internal fun DayFood.openText(): Pair<String, String> {
    val open = left().filter { it.left != null }
    if (open.isEmpty()) return "${food.totals.kcalText()} in all" to food.totals.macroText()
    val calories = open.first()
    return calories.text to open.drop(1).joinToString(" · ") { "${it.label} ${it.text}" }
}

/** The hour to suggest for another meal: the first usual one that has nothing planned, and isn't over today. */
internal fun openHour(day: LocalDate, planned: List<PlannedMeal>, usual: List<Meal>, now: ZonedDateTime): Int {
    val first = if (day == now.toLocalDate()) minOf(now.hour + 1, 23) else 0
    val hours = usual.map { it.entries.first().at.hour }.ifEmpty { listOf(8, 12, 18) }.filter { it >= first }
    return hours.firstOrNull { hour -> planned.none { it.isAround(LocalTime.of(hour, 0)) } } ?: maxOf(first, planned.lastOrNull()?.hour ?: 12)
}

internal fun PlannedMeal.isAround(time: LocalTime) = entries.any { it.isAround(time) }

/** After this many minutes, a meal was more likely eaten on time and not logged than eaten late. */
internal const val FORGOTTEN_AFTER = 90L
