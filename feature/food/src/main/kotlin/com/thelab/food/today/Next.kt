package com.thelab.food.today

import androidx.compose.runtime.Composable
import com.thelab.core.NextStep
import com.thelab.core.NextSteps
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.NUTRITION_DAY
import com.thelab.core.data.NutritionDay
import com.thelab.core.data.USUAL_DAYS
import com.thelab.core.data.UsualTime
import com.thelab.core.data.closeness
import com.thelab.core.data.usualTime
import com.thelab.core.isShown
import com.thelab.food.log.FoodLog
import com.thelab.food.log.HISTORY_DAYS
import com.thelab.food.log.LocalNow
import com.thelab.food.log.Meal
import com.thelab.food.log.Slot
import com.thelab.food.log.UndoLine
import com.thelab.food.log.addNow
import com.thelab.food.log.at
import com.thelab.food.log.hourName
import com.thelab.food.log.isStillOpen
import com.thelab.food.log.kcalText
import com.thelab.food.log.macroText
import com.thelab.food.log.rememberFoodLog
import com.thelab.food.log.timesOf
import com.thelab.food.log.total
import com.thelab.food.log.usualMeals
import com.thelab.food.log.watch
import com.thelab.food.plan.PLAN_PART
import com.thelab.food.plan.PlannedMeal
import com.thelab.food.plan.isLoggedNow
import com.thelab.food.plan.log
import com.thelab.food.plan.plannedMeals
import com.thelab.food.plan.upToDate
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** A planned meal that wasn't logged stays on offer all day. */
private const val STILL_PLANNED = 0.25

/** [usual] is the meal most often eaten around this time, with the times it was and all the days that have food. */
private class FoodNow(
    val eaten: List<FoodEntry>,
    val planned: List<PlannedMeal>,
    val fasted: Boolean,
    val usual: Meal?,
    val times: Map<LocalDate, LocalTime>,
    val days: Set<LocalDate>,
)

/** The meals in today's plan, and the usual meal around now. Each is logged with one tap. */
@Composable
internal fun foodNextSteps(now: ZonedDateTime): NextSteps {
    val log = rememberFoodLog()
    val clock = LocalNow.current
    val today = now.toLocalDate()
    val planShown = isShown(PLAN_PART)
    // Water has its own Undo on its card, so logging some must not make this one appear and push that card down.
    val justDone: (@Composable () -> Unit)? = if ((log.lastChange?.ofWater ?: true) && log.failure == null) null else ({ UndoLine() })
    // Every half hour is a new question.
    val (food, failed) = watch("next-$today-${now.hour}-${now.minute / 30}-$planShown", {
        rev to Triple(
            between(FOOD_ENTRY, today.minusDays(HISTORY_DAYS), today).map { it.data },
            if (planShown) plannedMeals(today) else emptyList(),
            get(NUTRITION_DAY, today)?.data?.status == NutritionDay.Status.FASTED,
        )
    }) { (_, read) ->
        val (history, planned, fasted) = read
        val (eaten, before) = history.partition { it.day == today }
        val time = now.toLocalTime()
        val usual = usualMeals(before, today, time, limit = 1).firstOrNull()
        val recent = before.filter { it.day >= today.minusDays(USUAL_DAYS) }
        FoodNow(
            eaten, log.upToDate(planned), fasted,
            usual = usual?.let { meal -> Meal(meal.entries.map { log.current(it) }) },
            times = usual?.let { timesOf(it, recent, time) }.orEmpty(),
            days = recent.map { it.day }.toSet(),
        )
    }
    if (food == null) return NextSteps(if (failed) emptyList() else null, justDone)
    if (food.fasted) return NextSteps(emptyList(), justDone)
    val usual = food.usual?.takeIf { it.isStillOpen(now.toLocalTime(), food.eaten, food.planned) }
    val time = usual?.let { usualTime(food.times, food.days, now) }
    return NextSteps(
        food.planned.filter { !it.afterMidnight }.map { it.step(now, log, clock) } +
            if (time == null) emptyList() else listOf(usual.step(time, isFirst = food.eaten.isEmpty(), log, clock)),
        justDone,
    )
}

private fun PlannedMeal.step(now: ZonedDateTime, log: FoodLog, clock: () -> ZonedDateTime): NextStep {
    val name = hourName(hour)
    return NextStep(
        id = "planned-$hour",
        title = "Your plan for $name",
        details = entries.inWords(),
        action = if (isLoggedNow(now)) "Log it" else "Log it at $name",
        fit = closeness(now.toLocalTime(), LocalTime.of(hour, 0), STILL_PLANNED),
        at = LocalTime.of(hour, 0),
        act = { log.log(this, clock()) },
    )
}

private fun Meal.step(time: UsualTime, isFirst: Boolean, log: FoodLog, clock: () -> ZonedDateTime) = NextStep(
    id = "usual-${foods.sorted()}",
    title = "Your usual ${usualName(time.at, isFirst)}",
    details = entries.inWords(),
    action = "Log it",
    fit = time.fit,
    at = time.at,
    act = { log.addNow(entries, Slot().at(clock())) },
)

/** What to call a usual meal, such as "breakfast" or "4 PM meal". [isFirst] when nothing was eaten before it. */
internal fun usualName(at: LocalTime, isFirst: Boolean) = if (isFirst && at.hour in BREAKFAST) "breakfast" else "${hourName(at.hour)} meal"

/** The day's first food counts as breakfast in these hours. The log has no other names for meals. */
private val BREAKFAST = 4..10

private fun List<FoodEntry>.inWords() = listOf(joinToString { it.name }, map { it.nutrients }.total().let { "${it.kcalText()}  ·  ${it.macroText()}" })
