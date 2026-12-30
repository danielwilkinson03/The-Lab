package com.thelab.app

import com.thelab.core.FeatureVisibility
import com.thelab.core.data.Best
import com.thelab.core.data.HabitWeek
import com.thelab.core.data.LowDay
import com.thelab.core.data.Nutrient
import com.thelab.core.data.WeekFood
import com.thelab.core.data.WeekLifting
import com.thelab.core.data.WeekReview
import com.thelab.core.data.WeekWeight
import com.thelab.core.data.WeightUnit
import com.thelab.core.ui.asName
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.buildWithClaudeText
import com.thelab.core.ui.inFull
import com.thelab.core.ui.progressText
import com.thelab.food.FoodFeature
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.targets.comparison
import com.thelab.food.targets.label
import com.thelab.food.targets.paceText
import com.thelab.food.targets.text
import com.thelab.habits.HabitsFeature
import com.thelab.habits.withUnit
import com.thelab.weight.WeightFeature
import com.thelab.weight.changeOrWhyNot
import com.thelab.weight.changes
import com.thelab.weight.text
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.feeling.FEELING_PART
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import com.thelab.workouts.history.WEEKLY_SETS_PART
import com.thelab.workouts.library.label
import com.thelab.workouts.setgoals.SET_GOALS_PART
import com.thelab.workouts.setgoals.summary
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/* The weekly review in words, for the page and for Claude alike. */

/** Which pieces the owner hasn't hidden. A piece hidden on its own screen is hidden here too. */
internal class Shown(visibility: FeatureVisibility) {
    val food = visibility.isShown(FoodFeature.id)
    val targets = food && visibility.isShown(TARGETS_PART.id)
    val weight = visibility.isShown(WeightFeature.id)
    val workouts = visibility.isShown(WorkoutsFeature.id)
    val weeklySets = visibility.isShown(WEEKLY_SETS_PART.id)
    val setGoals = visibility.isShown(SET_GOALS_PART.id)
    val estimatedMax = visibility.isShown(ESTIMATED_MAX_PART.id)
    val feeling = visibility.isShown(FEELING_PART.id)
    val habits = visibility.isShown(HabitsFeature.id)
    val strength = visibility.isShown(HabitsFeature.STRENGTH.id)
}

/** One number of the review. */
internal data class Fact(val label: String, val value: String) {
    val text get() = "$label: $value"
}

/** A nutrient's daily average. */
internal class Average(val label: String, val amount: BigDecimal, val target: BigDecimal?, val nutrient: Nutrient) {
    val unit = if (nutrient == Nutrient.ENERGY) "kcal" else "g"
    val decimals = if (nutrient == Nutrient.ENERGY) 0 else 1
    val text get() = "$label: ${progressText(amount, target, unit, decimals)}"
}

private val LISTED = listOf(Nutrient.ENERGY to "Calories", Nutrient.PROTEIN to "Protein", Nutrient.CARBS to "Carbs", Nutrient.FAT to "Fat")

internal fun WeekFood.averages(targetsShown: Boolean): List<Average> = LISTED.mapNotNull { (n, label) ->
    average.perDay[n]?.let { Average(label, it, targets.takeIf { targetsShown }?.let(n.of)?.let { target -> n.shown(target) }, n) }
}

internal fun WeekFood.basis(): String = when {
    average.daysCounted > 0 -> "Daily average of the ${days(average.daysCounted)} with a full food log"
    isEmpty -> "Nothing logged."
    else -> "There's no finished day with a full food log to average."
}

internal fun WeekFood.notes(targetsShown: Boolean): List<String> {
    if (isEmpty) return emptyList()
    val missingValues = LISTED.filter { it.first in unknown }.joinToString(", ") { it.second.lowercase() }
    return listOfNotNull(
        "The real average may be higher. Some food has no value for: $missingValues.".takeIf { missingValues.isNotEmpty() },
        "Left out: ${days(average.daysMissing)} without anything logged.".takeIf { average.daysMissing > 0 },
        "Left out: ${days(average.daysPartial)} you marked as partial.".takeIf { average.daysPartial > 0 },
        "Your target differed by day. This is the average of the same days.".takeIf { targetsShown && targetsDiffer },
        "Your targets changed this week, so there isn't one to compare with.".takeIf { targetsShown && targetsChanged },
    )
}

internal fun WeekWeight.facts(unit: WeightUnit, today: LocalDate): List<Fact> = listOfNotNull(
    trend?.let { Fact("Trend, ${it.day.short(today)}", unit.text(it.weightG)) },
    trend?.changes?.first()?.let { (label, change) -> Fact(label, unit.changeOrWhyNot(change)) },
    Fact("Weigh-ins", "$weighInDays of ${days(days)}"),
)

/** What the change can be compared with, such as "Bulk: gain 0.5 lb a week". */
internal fun WeekWeight.plan(unit: WeightUnit): String? = goal?.let { "${it.phase.label}: ${it.paceText(unit)}" }

internal fun WeekLifting.newRecords(estimatedMaxShown: Boolean): Int = records.filterKeys { estimatedMaxShown || it != Best.ESTIMATED_MAX }.values.sum()

internal fun WeekLifting.facts(estimatedMaxShown: Boolean): List<Fact> = listOfNotNull(
    Fact("Workouts", "$workouts"),
    Fact("Sets", "$sets").takeIf { workouts > 0 },
    newRecords(estimatedMaxShown).takeIf { it > 0 }?.let { Fact("New records", "$it") },
)

/** Such as "Chest 12, Lats 10", most first. */
internal fun WeekLifting.perMuscle(): String? = muscles.filterValues { it.main > 0 }.entries.sortedByDescending { it.value.main }
    .joinToString(", ") { (muscle, sets) -> "${muscle.label} ${sets.main}" }.ifEmpty { null }

/** What was short of the owner's goals for weekly sets, or over them. A week without workouts gets no list of everything it missed. */
internal fun WeekReview.setGoals(shown: Shown): String? =
    if (shown.setGoals && lifting.workouts > 0) lifting.goals.summary(going = through < from.plusDays(6)) else null

internal fun HabitWeek.fact(): Fact = Fact(
    habit.name,
    when {
        planned == 0 && done + extra == 0 && daysOnHold > 0 -> "On hold"
        habit.timesAWeek != null && planned > 0 -> "$done of ${if (planned == 1) "1 time" else "$planned times"}"
        planned > 0 -> "$done of ${days(planned)}"
        extra > 0 -> days(extra)
        else -> "Nothing planned yet"
    },
)

internal fun HabitWeek.note(strengthShown: Boolean): String? = listOfNotNull(
    habit.goal?.let { goal -> "${goal.withUnit(counted ?: 0)} in all" },
    if (strengthShown) "strength $strength%" else null,
    if (planned > 0 && extra > 0) "${days(extra)} more without a plan" else null,
    if (habit.paused) "paused" else null,
    if (daysOnHold > 0) "on hold for ${days(daysOnHold)}" else null,
).joinToString(" · ").ifEmpty { null }

/** Such as "Last week · Mar 30 to Apr 5". */
internal fun WeekReview.title(weeksAgo: Long, today: LocalDate): String {
    val dates = "${from.short(today)} to ${from.plusDays(6).short(today)}"
    return when (weeksAgo) {
        0L -> "This week so far"
        1L -> "Last week"
        else -> null
    }?.let { "$it · $dates" } ?: dates
}

/** The line on the Today screen, such as "3 workouts · 5 weigh-ins". */
internal fun WeekReview.highlights(shown: Shown): String = listOfNotNull(
    food.average.daysCounted.takeIf { shown.food && it > 0 }?.let { "food on ${days(it)}" },
    weight.weighInDays.takeIf { shown.weight && it > 0 }?.let { if (it == 1) "1 weigh-in" else "$it weigh-ins" },
    lifting.workouts.takeIf { shown.workouts && it > 0 }?.let { if (it == 1) "1 workout" else "$it workouts" },
    habits.sumOf { it.done + it.extra }.takeIf { shown.habits && it > 0 }?.let { if (it == 1) "1 habit tick" else "$it habit ticks" },
).joinToString(" · ").replaceFirstChar(Char::uppercase)

/** What waits for the owner in the review, such as "1 day looks low · 2 suggestions". `null` when nothing does. */
internal fun CheckIn.summary(): String? = listOfNotNull(
    lowDays.size.takeIf { it > 0 }?.let { if (it == 1) "1 day looks low" else "$it days look low" },
    tips.size.takeIf { it > 0 }?.let { if (it == 1) "1 suggestion" else "$it suggestions" },
).joinToString(" · ").ifEmpty { null }

/** The review page for Claude, or `null` when the page has no numbers. */
internal fun askAbout(review: WeekReview, today: LocalDate, shown: Shown, checkIn: CheckIn = CheckIn.NOTHING): String? =
    numbers(review, today, shown, checkIn)?.let { askClaudeText(*it.toTypedArray()) }

/** Asks Claude to go through the week like a coach, with the numbers of [askAbout]. */
internal fun askForCoaching(review: WeekReview, today: LocalDate, shown: Shown, checkIn: CheckIn = CheckIn.NOTHING): String? {
    val numbers = numbers(review, today, shown, checkIn) ?: return null
    val changeable = listOfNotNull("my targets".takeIf { shown.targets }, "my program".takeIf { shown.workouts }, "my habits".takeIf { shown.habits })
    val to = when (changeable.size) {
        0 -> ""
        1 -> ", to ${changeable.single()}"
        else -> ", to ${changeable.dropLast(1).joinToString(", ")} or ${changeable.last()}"
    }
    val request = listOfNotNull(
        "Go through my week with me, like a coach.",
        "Start with what went well and what stands out, in a few sentences. Compare it with the weeks before if you can see them.",
        "Then suggest at most three changes for the week ahead$to, and ask me about each one.",
        "One odd week is no reason to change anything, so tell me when it's best to carry on as I am.",
        "The app already suggests new calories when my weight trend calls for it, so leave that to the app.".takeIf { shown.targets },
        "Tell me whether you agree with what the app suggests below, instead of suggesting the same.".takeIf { checkIn.tips.isNotEmpty() },
    ).joinToString(" ")
    return buildWithClaudeText(request, *numbers.toTypedArray())
}

private fun numbers(review: WeekReview, today: LocalDate, shown: Shown, checkIn: CheckIn): List<String>? {
    if (review.isEmpty) return null
    val so = if (review.through == today) ", so far" else ""
    val lines = mutableListOf("My week from ${review.from.inFull()} to ${review.through.inFull()}$so. The app wrote this, so \"you\" is me.")
    fun section(title: String, vararg parts: String?) {
        lines += ""
        lines += "$title:"
        lines += parts.filterNotNull().map { "- $it" }
    }
    if (shown.food) review.food.let { food ->
        section(
            "Food",
            food.basis(),
            *food.averages(shown.targets).map { it.text }.toTypedArray(),
            food.burned?.takeIf { shown.targets }?.let { "Calories burned, estimated: ${it.text()}" },
            *food.notes(shown.targets).toTypedArray(),
        )
    }
    if (shown.weight) review.weight.let { weight ->
        section("Weight", *weight.facts(review.unit, today).map { it.text }.toTypedArray(), weight.plan(review.unit)?.takeIf { shown.targets })
    }
    if (shown.workouts) review.lifting.let { lifting ->
        section("Lifting", *lifting.facts(shown.estimatedMax).map { it.text }.toTypedArray(), lifting.perMuscle()?.takeIf { shown.weeklySets }?.let { "Sets for each main muscle: $it" }, *review.setGoals(shown)?.lines().orEmpty().toTypedArray())
    }
    if (shown.habits && review.habits.isNotEmpty()) {
        section("Habits", *review.habits.map { week -> listOfNotNull(week.fact().run { "${label.asName(100)}: $value" }, week.note(shown.strength)).joinToString(" · ") }.toTypedArray())
    }
    if (checkIn.lowDays.isNotEmpty()) {
        section("Days that look low. I haven't said yet whether I logged everything", *checkIn.lowDays.map { it.forClaude() }.toTypedArray())
    }
    if (checkIn.tips.isNotEmpty()) section("What the app suggests for the week ahead", *checkIn.tips.map { "${it.title.asName(200)}. ${it.why.asName(600)}" }.toTypedArray())
    return lines
}

private fun LowDay.forClaude() = "${day.inFull()}: ${Nutrient.ENERGY.shown(energyCal).toLong()} kcal. ${comparison()}"

private fun days(count: Int) = if (count == 1) "1 day" else "$count days"

/** Such as "Apr 4", or "Apr 4, 2030" in another year. */
private fun LocalDate.short(today: LocalDate): String =
    format(DateTimeFormatter.ofPattern(if (year == today.year) "MMM d" else "MMM d, yyyy", Locale.US))
