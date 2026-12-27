package com.thelab.food.today

import com.thelab.core.FeatureVisibility
import com.thelab.core.WeekTip
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.LoggedWeek
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Reader
import com.thelab.core.data.TargetCheck
import com.thelab.core.data.WeekReview
import com.thelab.core.data.checkTargets
import com.thelab.core.data.cover
import com.thelab.core.data.dayTargets
import com.thelab.core.data.daysThrough
import com.thelab.core.data.foodDays
import com.thelab.core.data.isReached
import com.thelab.core.data.lifePauses
import com.thelab.core.data.lowDays
import com.thelab.core.data.preferences
import com.thelab.core.data.shown
import com.thelab.core.data.trendWeight
import com.thelab.core.data.updatedByItself
import com.thelab.core.ui.asName
import com.thelab.food.FinishDay
import com.thelab.food.FoodHome
import com.thelab.food.WeekPlan
import com.thelab.food.log.isNamed
import com.thelab.food.plan.PLAN_PART
import com.thelab.food.targets.BIG_DAY_PART
import com.thelab.food.targets.ChoosePhase
import com.thelab.food.targets.PlanBigDay
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.targets.TargetsHome
import com.thelab.food.targets.bigDayWeeks
import com.thelab.food.targets.kcal
import com.thelab.food.targets.noun
import com.thelab.food.targets.reason
import com.thelab.food.targets.text
import com.thelab.food.targets.title
import com.thelab.food.targets.use
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/* What the Food tab suggests for the week ahead, in the weekly review. */

/** An average of fewer days says little about how the week went. */
private const val DAYS_FOR_AN_AVERAGE = 4

/** Closer to the target than this is close enough, in percent. */
private const val CLOSE_ENOUGH = 10

/** A day this far over its target, in percent, is one to save up for. */
private const val BIG_DAY_OVER = 25

/** How far back to look for foods with a lot of protein, and the least of it in one of them. */
private const val FOODS_DAYS = 28L
private const val MUCH_PROTEIN_MG = 15_000L

/** At least this share of its calories has to come from protein, in percent. */
private const val MOSTLY_PROTEIN = 25

internal fun Reader.foodWeekTips(week: WeekReview, today: LocalDate, visibility: FeatureVisibility): List<WeekTip> {
    if (!visibility.isShown(TARGETS_PART.id)) return emptyList()
    val tips = mutableListOf<WeekTip>()
    val goal = inForce(GOAL, today)?.data ?: return tips
    val startsOn = preferences().weekStartsOn
    val check = checkTargets(today, startsOn)
    if (check is TargetCheck.Update && check.waits != null && check.waits != TargetCheck.Waits.LOW_DAYS) {
        tips += WeekTip("food.update", check.title(), listOfNotNull(check.reason(), check.waits?.text()).joinToString(" "), TargetsHome, "Use from today") { now -> use(check, now) }
    }
    updatedByItself(today, startsOn)?.let { tips += WeekTip("food.updated", "Updated: ${it.data.title.replaceFirstChar(Char::lowercase)}", it.data.why, TargetsHome) }

    val hasNext = all(GOAL).any { it.data.effectiveFrom > today }
    if (!hasNext && trendWeight(today)?.let(goal::isReached) == true) {
        tips += WeekTip("food.goal-reached", "Choose your next phase", "You've reached the goal weight of your ${goal.phase.noun}.", ChoosePhase)
    }

    // What the week was like says something only when it is over, was an ordinary one, and is known.
    if (!week.isOver(today) || lifePauses().let { pauses -> week.from.daysThrough(week.through).any(pauses::cover) }) return tips
    if (lowDays(week.from, week.through, today).isNotEmpty()) return tips
    val average = week.food.average
    if (average.daysCounted < LoggedWeek.FOOD_DAYS_NEEDED && latest(FOOD_ENTRY, week.from.minusDays(1)) != null) {
        val had = if (average.daysCounted == 1) "1 full day" else "${average.daysCounted} full days"
        tips += WeekTip(
            "food.log-days", "Log all your food on at least ${LoggedWeek.FOOD_DAYS_NEEDED} days",
            "Last week had $had. The app needs ${LoggedWeek.FOOD_DAYS_NEEDED} a week to work out what you burn and keep your calories right.", FoodHome,
        )
    }
    // Last week was about another phase then. And an average with unknown values in it is really higher.
    if (week.weight.goal?.phase != goal.phase || average.daysCounted < DAYS_FOR_AN_AVERAGE || Nutrient.ENERGY in week.food.unknown) return tips
    protein(week, today, visibility)?.let { tips += it }
    calories(week, goal, today, visibility)?.let { tips += it }
    return tips
}

private fun Reader.protein(week: WeekReview, today: LocalDate, visibility: FeatureVisibility): WeekTip? {
    val n = Nutrient.PROTEIN
    val target = week.food.targets?.proteinMg?.let { n.shown(it) } ?: return null
    val got = week.food.average.perDay[n]?.takeIf { n !in week.food.unknown } ?: return null
    if (got.toDouble() * 100 >= target.toDouble() * (100 - CLOSE_ENOUGH)) return null
    val foods = proteinFoods(today)
    val which = if (foods.isEmpty()) "" else " Of what you often eat, ${foods.joinToString(" and ")} ${if (foods.size == 1) "has" else "have"} the most protein for the calories."
    return WeekTip(
        "food.protein", "Eat about ${target.toLong() - got.toLong()} g more protein a day",
        "You averaged ${got.toLong()} of ${target.toLong()} g.$which", if (visibility.isShown(FINISH_PART.id)) FinishDay.now() else FoodHome,
    )
}

/** Up to two foods that were eaten more than once lately, those with the most protein for their calories first. */
private fun Reader.proteinFoods(today: LocalDate): List<String> =
    between(FOOD_ENTRY, today.minusDays(FOODS_DAYS), today).map { it.data }
        .filter { it.isNamed && (it.proteinMg ?: 0) >= MUCH_PROTEIN_MG && (it.energyCal ?: 0) > 0 && it.proteinMg!! * 4 * 100 >= it.energyCal!! * MOSTLY_PROTEIN }
        .groupBy { it.name }.values.filter { it.size > 1 }
        .sortedByDescending { same -> same.last().let { it.proteinMg!!.toDouble() / it.energyCal!! } }
        .take(2).map { it.last().name.asName(60) }

private fun Reader.calories(week: WeekReview, goal: Goal, today: LocalDate, visibility: FeatureVisibility): WeekTip? {
    val target = week.food.targets?.energyCal ?: return null
    val got = week.food.average.perDay[Nutrient.ENERGY]?.let { it.toLong() * 1000 } ?: return null
    val off = (got - target) * 100 / target
    if (goal.phase == Goal.Phase.BULK) {
        if (off > -CLOSE_ENOUGH) return null
        return WeekTip(
            "food.calories-under", "Eat about ${kcal(target - got)} more a day",
            "You averaged ${kcal(got)}, and your bulk needs ${kcal(target)}. A snack you like at a fixed time, planned ahead, makes that easier.",
            if (visibility.isShown(PLAN_PART.id)) WeekPlan else FoodHome,
        )
    }
    if (off < CLOSE_ENOUGH) return null
    val targets = dayTargets(week.from, week.through)
    val (day, over) = foodDays(week.from, week.through).mapNotNull { day ->
        val aim = targets.on(day.day)?.nutrients?.energyCal ?: return@mapNotNull null
        val over = (day.totals.energyCal ?: return@mapNotNull null) - aim
        (day.day to over).takeIf { over * 100 >= aim * BIG_DAY_OVER }
    }.maxByOrNull { it.second } ?: (null to 0L)
    if (day != null && visibility.isShown(BIG_DAY_PART.id) && bigDayWeeks(today).none { it.isPlanned }) {
        val name = day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
        val next = generateSequence(day.plusWeeks(1)) { it.plusWeeks(1) }.first { it >= today }
        return WeekTip(
            "food.big-day", "Save up for $name",
            "$name was ${kcal(over)} over its target, and the week averaged ${kcal(got - target)} a day over. Eating a little less on the other days makes room for it.",
            PlanBigDay(next.toString()),
        )
    }
    return WeekTip(
        "food.calories-over", "Eat about ${kcal(got - target)} less a day",
        "You averaged ${kcal(got)}, and your target is ${kcal(target)}. Planning a few meals ahead makes that easier.",
        if (visibility.isShown(PLAN_PART.id)) WeekPlan else FoodHome,
    )
}
