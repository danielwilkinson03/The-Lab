package com.thelab.core.data

import java.time.LocalDate

/*
 * One week of everything, for the weekly review. It adds no sums of its own: every number comes from the function
 * that the number's own screen uses, so the two always match.
 */

/** Everything about one week, up to today at most. */
data class WeekReview(
    val from: LocalDate,
    /** The last day it covers. */
    val through: LocalDate,
    val unit: WeightUnit,
    val food: WeekFood,
    val weight: WeekWeight,
    val lifting: WeekLifting,
    /** Only habits that had something planned or done. */
    val habits: List<HabitWeek>,
) {
    /** False while days of it are still to come. */
    fun isOver(today: LocalDate): Boolean = from.plusDays(6) < today

    val isEmpty: Boolean get() = food.isEmpty && weight.weighInDays == 0 && lifting.workouts == 0 && habits.none { it.done + it.extra > 0 || (it.counted ?: 0) > 0 }
}

/** @property average leaves out today, like every average in the app. */
data class WeekFood(
    val average: FoodAverage,
    /** What to compare [average] with. When they differ by day, for training or for a big day, the average of the same days. */
    val targets: Nutrients?,
    /** True when [targets] is an average like that. */
    val targetsDiffer: Boolean,
    /** True when the week had more than one target. There is no single one to compare the average with then. */
    val targetsChanged: Boolean,
    /** What some of the averaged food has no value for, so that the real average may be higher. */
    val unknown: Set<Nutrient>,
    val burned: Burned?,
    /** Nothing was logged. It can be false without an average, such as when only today has food. */
    val isEmpty: Boolean,
)

/** @property trend where the trend stood at the end, or `null` when the week has none. */
data class WeekWeight(val weighInDays: Int, val days: Int, val trend: TrendNow?, val goal: Goal?)

/**
 * @property records how many new ones there were, as the pages of the workouts show them.
 * @property goals the goals for sets a week that applied, with what was done.
 */
data class WeekLifting(val workouts: Int, val muscles: Map<Muscle, MuscleSets>, val records: Map<Best, Int>, val goals: List<SetProgress>) {
    val sets: Int get() = muscles.values.sumOf { it.main }
}

/** The week that is [weeksAgo] weeks before the one [today] is in. */
fun Reader.weekReview(today: LocalDate, weeksAgo: Long): WeekReview {
    val preferences = preferences()
    val from = today.weekStart(preferences.weekStartsOn).minusWeeks(weeksAgo)
    val through = minOf(from.plusDays(6), today)
    return WeekReview(
        from = from,
        through = through,
        unit = preferences.weightUnit,
        food = weekFood(from, through, today),
        weight = WeekWeight(
            weighInDays = between(WEIGH_IN, from, through).distinctBy { it.data.day }.size,
            days = from.daysThrough(through).size,
            trend = trendNow(through)?.takeIf { it.day >= from },
            goal = inForce(GOAL, through)?.data,
        ),
        lifting = weekLifting(from, through),
        habits = habitWeeks(from, 1, today).flatMap { it.weeks }.filter { week -> !week.habit.paused && week.daysOnHold < week.days.size || week.days.any { it != HabitDay.NONE } || (week.counted ?: 0) > 0 },
    )
}

private fun Reader.weekFood(from: LocalDate, through: LocalDate, today: LocalDate): WeekFood {
    val days = foodDays(from, through)
    val lookup = dayTargets(from, through)
    val versions = days.map { day -> lookup.maintenanceOn(day.day)?.let(::listOf) ?: lookup.versionOn(day.day)?.let { listOf(it.everyDay, it.trainingDay, it.restDay) } }.distinct()
    val counted = days.filter { it.day < today && (it.status == DayStatus.LOGGED || it.status == DayStatus.FASTED) }.ifEmpty { days }
    val targets = counted.map { lookup.on(it.day) }
    return WeekFood(
        average = days.average(today),
        targets = if (versions.size > 1 || null in targets) null else targets.map { it!!.nutrients }.averaged(),
        targetsDiffer = versions.size == 1 && targets.distinctBy { it?.nutrients }.size > 1,
        targetsChanged = versions.size > 1,
        unknown = days.filter { it.day < today && it.status == DayStatus.LOGGED }.flatMap { it.unknown.keys }.toSet(),
        // From the morning after, which is the first estimate that has seen the whole week.
        burned = burned(minOf(through.plusDays(1), today)).estimate,
        isEmpty = days.all { it.status == DayStatus.MISSING },
    )
}

/** A nutrient without a target on one of the days has no average. */
private fun List<Nutrients>.averaged(): Nutrients =
    nutrients { n -> map(n.of).let { all -> if (null in all) null else Math.round(all.sumOf { it!! } / size.toDouble()) } }

private fun Reader.weekLifting(from: LocalDate, through: LocalDate): WeekLifting {
    val workouts = between(WORKOUT, from, through).filter { it.data.endedAt != null }
    val muscles = muscleSets(from, through)
    return WeekLifting(
        workouts = workouts.size,
        muscles = muscles,
        records = workouts.flatMap { (id, _, workout) -> newRecords(id, workout).values.flatten() }.groupingBy { it }.eachCount(),
        goals = setGoals(through)?.goals.orEmpty().progress(muscles),
    )
}

/** A lift whose heaviest working set is heavier than any before it. */
data class LiftUp(val name: String, val weightG: Long, val beforeG: Long)

/** The one that went up most for its weight, from [from] through [through]. The first time an exercise is done is no rise. */
fun Reader.topLiftUp(from: LocalDate, through: LocalDate): LiftUp? {
    val done = between(WORKOUT, from, through).filter { it.data.endedAt != null }.flatMap { it.data.doneSets }.map { (exercise, _) -> exercise }
    // Added weight on a bodyweight exercise is only part of what is lifted.
    return done.filter { it.exercise.tracking == Tracking.WEIGHT_REPS }.associate { it.exerciseId to it.exercise.name }.mapNotNull { (id, name) ->
        val (week, before) = liftSessions(id).filter { it.workout.day <= through }.partition { it.workout.day >= from }
        val top = week.mapNotNull { it.top(Best.WEIGHT)?.value }.maxOrNull() ?: return@mapNotNull null
        val old = before.mapNotNull { it.top(Best.WEIGHT)?.value }.maxOrNull() ?: return@mapNotNull null
        LiftUp(name, top, old).takeIf { top > old }
    }.maxByOrNull { it.weightG.toDouble() / it.beforeG }
}
