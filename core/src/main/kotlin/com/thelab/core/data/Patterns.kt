package com.thelab.core.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/*
 * What the owner's better workouts and on-target days have in common. Nothing here is saved. docs/PATTERNS.md has the
 * rules in words, and why they are this strict: with enough comparisons, chance alone always finds something.
 */

/** How far back it looks. Habits, programs and the owner change, so what held a year ago says little about now. */
private const val DAYS_BACK = 182L

/** Each side of a comparison needs this many workouts or days. */
const val LEAST_EACH_SIDE = 8

/** What gets compared. */
enum class Outcome(
    /** Smaller average differences aren't worth changing anything for, however sure. In parts of 1. */
    internal val leastDifference: Double,
) {
    /** How a workout went, next to the ones around it. */
    LIFTING(0.01),
    /** Days within 10% of the calorie target, like the habit that ticks itself. */
    EATING(0.10),
}

/** Something that was so before some workouts, or on some days, and not on others. */
sealed interface Factor {
    /** At least [atLeast] was eaten the day before, in the units of [Nutrients]. `null` until there is enough to pick the middle. */
    data class DayBefore(val nutrient: Nutrient, val atLeast: Long?) : Factor

    /** There was no workout the day before. */
    data object AfterRest : Factor

    /** It started at [from] or later. `null` until there is enough to pick the middle. */
    data class StartedFrom(val from: LocalTime?) : Factor

    /** The owner gave the night before at least [atLeast] of 5. `null` until there is enough to split. */
    data class Slept(val atLeast: Int?) : Factor

    /** The habit was done the day before. */
    data class HabitBefore(val habitId: String, val name: String) : Factor

    /** There was a workout that day. */
    data object WorkoutDay : Factor

    data object Weekend : Factor

    /** There was a weigh-in that day. */
    data object WeighedIn : Factor
}

/** How many times it went well, [of] all times. */
data class Times(val good: Int, val of: Int)

/** One difference that chance doesn't easily explain. It never says what caused it. */
data class Pattern(
    val factor: Factor,
    /** True when it went better with [factor], and false when it went better without. */
    val with: Boolean,
    /** The better side. */
    val better: Times,
    val other: Times,
    /** Between the averages of both sides, and always above 0. 0.02 is 2%. */
    val difference: Double,
    /** False when it could still easily be chance. */
    val isSure: Boolean,
    /** A stronger pattern that was often there at the same times, so that nobody can tell which of the two matters. */
    val goesWith: Pattern? = null,
)

data class OutcomePatterns(
    /** The workouts or days that could be compared. */
    val compared: Int,
    /** The surest first. */
    val found: List<Pattern>,
    /** Compared, without a difference worth mentioning. */
    val unclear: List<Factor>,
    /** One of the sides had fewer than [LEAST_EACH_SIDE]. */
    val waiting: List<Factor>,
)

/** What to look at. Something the owner hid is left out, as a cause and as a result. */
data class PatternParts(val food: Boolean = true, val targets: Boolean = true, val weight: Boolean = true, val workouts: Boolean = true, val habits: Boolean = true, val feeling: Boolean = true)

/** Looks for patterns in the last half year. An outcome that [parts] leaves out isn't there. */
fun Reader.patterns(today: LocalDate, parts: PatternParts = PatternParts()): Map<Outcome, OutcomePatterns> {
    val from = today.minusDays(DAYS_BACK)
    val workouts = between(WORKOUT, from.minusDays(1), today).map { it.data }.filter { it.endedAt != null && it.doneSets.isNotEmpty() }
    val days = if (parts.food) foodDays(from.minusDays(1), today) else emptyList()
    val sleep = if (parts.feeling) between(FEELING, from, today).mapNotNull { (_, _, feeling) -> feeling.sleep?.let { feeling.day to it } }.toMap() else emptyMap()
    val lifting = if (parts.workouts) liftingTests(workouts, lighterWeeks(), easeBacks(), days, if (parts.habits) habits(today) else emptyList(), sleep) else emptyList()
    val eating = if (parts.food && parts.targets) eatingTests(days.filter { it.day in from..<today }, workouts, from, today) else emptyList()
    return judge(lifting + eating.filter { (parts.workouts || it.factor != Factor.WorkoutDay) && (parts.weight || it.factor != Factor.WeighedIn) })
}

/** @property score above 0 when it went better than what is around it. */
internal class Scored<T>(val item: T, val score: Double, val good: Boolean)

/** One comparison. [sides] has `null` where nobody knows, and one place for each of the [scores]. */
internal class Test(val outcome: Outcome, val factor: Factor, val scores: List<Scored<*>>, val sides: List<Boolean?>)

private fun <T> List<Scored<T>>.test(outcome: Outcome, factor: Factor, side: (T) -> Boolean?) = Test(outcome, factor, this, map { side(it.item) })

internal fun liftingTests(
    workouts: List<Workout>, lighter: List<LighterWeek>, easeBacks: List<EaseBack>, days: List<FoodDay>, habits: List<HabitNow>, sleep: Map<LocalDate, Int> = emptyMap(),
): List<Test> {
    // Workouts that were light on purpose say nothing about how the owner did, but they are still no rest.
    val scores = workoutScores(workouts.filterNot { it.easier || easeBacks.any { back -> it.day in back } }.withoutLighter(lighter))
    val trained = workouts.map { it.day }.toSet()
    val eaten = days.associateBy { it.day }
    val tests = mutableListOf(scores.test(Outcome.LIFTING, Factor.AfterRest) { it.day.minusDays(1) !in trained })

    val from = scores.mapNotNull { it.item.startTime }.map { it.toSecondOfDay() / 60L }.middle(30)?.let { LocalTime.MIN.plusMinutes(it) }
    tests += scores.test(Outcome.LIFTING, Factor.StartedFrom(from)) { workout -> from?.let { workout.startTime?.let { start -> start >= it } } }

    if (days.isNotEmpty()) for ((nutrient, step) in listOf(Nutrient.CARBS to 10_000L, Nutrient.PROTEIN to 5_000L, Nutrient.ENERGY to 50_000L)) {
        fun before(workout: Workout) = eaten[workout.day.minusDays(1)]?.takeIf { it.isWhole(nutrient) }?.let { nutrient.of(it.totals) }
        val atLeast = scores.mapNotNull { before(it.item) }.middle(step)
        tests += scores.test(Outcome.LIFTING, Factor.DayBefore(nutrient, atLeast)) { workout -> atLeast?.let { least -> before(workout)?.let { it >= least } } }
    }
    if (sleep.isNotEmpty()) {
        val atLeast = scores.mapNotNull { sleep[it.item.day] }.evenSplit()
        tests += scores.test(Outcome.LIFTING, Factor.Slept(atLeast)) { workout -> atLeast?.let { least -> sleep[workout.day]?.let { it >= least } } }
    }
    // Habits that tick themselves only repeat what is compared already.
    for (habit in habits.filter { it.habit.auto == null && !it.habit.paused }) {
        tests += scores.test(Outcome.LIFTING, Factor.HabitBefore(habit.habit.habitId, habit.habit.name)) { habit.sideOn(it.day.minusDays(1)) }
    }
    return tests
}

/** Whether it was done, or `null` on a day it was paused or on hold, didn't exist yet or ticked itself. */
private fun HabitNow.sideOn(day: LocalDate): Boolean? = when {
    day in done -> true
    pauses.cover(day) -> null
    versions.lastOrNull { it.effectiveFrom <= day }?.let { !it.paused && it.auto == null } == true -> false
    else -> null
}

/** Everything eaten that day is logged, with a value for [nutrient]. */
internal fun FoodDay.isWhole(nutrient: Nutrient) = (status == DayStatus.LOGGED || status == DayStatus.FASTED) && nutrient !in unknown

private fun Reader.eatingTests(days: List<FoodDay>, workouts: List<Workout>, from: LocalDate, today: LocalDate): List<Test> {
    val targets = dayTargets(from, today)
    val onTarget = days.filter { it.status == DayStatus.LOGGED && it.isWhole(Nutrient.ENERGY) }
        .mapNotNull { day -> targets.on(day.day)?.nutrients?.takeIf { (it.energyCal ?: 0) > 0 }?.let { day.day to day.isNearCalories(it) } }
    val scores = dayScores(onTarget)
    val trained = workouts.map { it.day }.toSet()
    val weighed = between(WEIGH_IN, from, today).map { it.data.day }.toSet()
    return listOf(
        scores.test(Outcome.EATING, Factor.WorkoutDay) { it in trained },
        scores.test(Outcome.EATING, Factor.Weekend) { it.dayOfWeek == DayOfWeek.SATURDAY || it.dayOfWeek == DayOfWeek.SUNDAY },
        scores.test(Outcome.EATING, Factor.WeighedIn) { it in weighed },
    )
}

/** The median, rounded to a [step] that reads well. `null` with too few for two sides. */
private fun List<Long>.middle(step: Long): Long? =
    if (size < 2 * LEAST_EACH_SIDE) null else Math.floorDiv(sorted()[size / 2] + step / 2, step) * step

/** Where answers from 1 to 5 split into two sides as equal as they get. The middle one won't do, because many are the same. */
private fun List<Int>.evenSplit(): Int? =
    if (size < 2 * LEAST_EACH_SIDE) null else (2..5).minBy { least -> abs(2 * count { it >= least } - size) }

/** A lift is only compared with itself in the same place of the program, where it has the same sets before it. */
private data class Lift(val exerciseId: String, val routineId: String?, val repsMin: Long?, val repsMax: Long?, val percent: Long?)

internal class Lifted(val workout: Workout, val weightG: Long, val max: Long)

/** How far away a workout with the same lift can be to say what was usual at the time. */
private const val AROUND_DAYS = 42

/**
 * How each workout went: the average over its lifts of the best set, next to the same lift in the one or two workouts
 * before and as many after. Looking at both sides takes out getting stronger, which would otherwise make everything
 * that was different lately look good. So the newest workout has no score until its lifts are done again.
 */
internal fun workoutScores(workouts: List<Workout>): List<Scored<Workout>> {
    val scores = IdentityHashMap<Workout, MutableList<Double>>()
    for (times in liftTimes(workouts)) {
        times.forEachIndexed { i, now ->
            val around = (minOf(2, i, times.lastIndex - i) downTo 1).map { times.subList(i - it, i) + times.subList(i + 1, i + it + 1) }
                .firstOrNull { near -> near.all { abs(ChronoUnit.DAYS.between(it.workout.day, now.workout.day)) <= AROUND_DAYS } } ?: return@forEachIndexed
            val score = now.max / around.map { it.max }.average() - 1
            // A quarter more or less than usual is a typing mistake or an injury, and says nothing about yesterday's food.
            if (abs(score) <= FAR_OFF) scores.getOrPut(now.workout, ::mutableListOf) += score
        }
    }
    return workouts.mapNotNull { workout -> scores[workout]?.average()?.let { Scored(workout, it, good = it > 1e-9) } }
}

/** More than this from what is usual isn't a better or worse day, but a mistake. In parts of 1. */
internal const val FAR_OFF = 0.25

/** Every lift with its best set in each workout, oldest first, without those that were light on purpose. */
internal fun liftTimes(workouts: List<Workout>): List<List<Lifted>> {
    val lifts = mutableMapOf<Lift, MutableList<Lifted>>()
    for (workout in workouts.sortedBy { it.at.toInstant() }) {
        for ((exerciseId, exercises) in workout.exercises.groupBy { it.exerciseId }) {
            val sets = exercises.flatMap { exercise -> exercise.sets.mapNotNull { set -> set.strength(exercise.exercise.tracking)?.let { set to it } } }
            val plan = sets.firstOrNull()?.first?.plan
            val lift = Lift(exerciseId, workout.routineId, plan?.repsMin, plan?.repsMax, plan?.percentTenths)
            val best = sets.filter { (set) -> set.plan?.repsMin == lift.repsMin && set.plan?.repsMax == lift.repsMax && set.plan?.percentTenths == lift.percent }
                .maxByOrNull { it.second } ?: continue
            lifts.getOrPut(lift, ::mutableListOf) += Lifted(workout, best.first.weightG ?: 0, best.second)
        }
    }
    return lifts.values.map { it.withoutLightOnes() }
}

/** The estimated max. Without weight it is that of some weight that is always the same, because only the reps differ then. */
private fun WorkoutSet.strength(tracking: Tracking): Long? = when {
    tracking == Tracking.WEIGHT_REPS -> estimatedMaxG(tracking)
    tracking == Tracking.BODYWEIGHT_REPS && doneAt != null && type == SetType.WORKING && (weightG ?: 0) == 0L -> estimatedMaxG(100_000, reps ?: 0, rirTenths)
    else -> null
}

/** Leaves out more than 10% less weight than around it: light on purpose, like the advice on the next weight sees it. */
private fun List<Lifted>.withoutLightOnes() = filterIndexed { i, now ->
    val around = subList(maxOf(0, i - 2), minOf(size, i + 3)).map { it.weightG }.sorted()
    now.weightG * 10 >= around[around.size / 2] * 9
}

/** How far around a day to look for how often the owner was on target at the time. */
private const val EATING_AROUND_DAYS = 14L

/** Each day next to those around it, so that a good month with more of everything in it doesn't make everything look good. */
internal fun dayScores(days: List<Pair<LocalDate, Boolean>>): List<Scored<LocalDate>> = days.mapNotNull { (day, onTarget) ->
    val around = days.filter { (other) -> other != day && abs(ChronoUnit.DAYS.between(other, day)) <= EATING_AROUND_DAYS }
    if (around.size < 4) null else Scored(day, (if (onTarget) 1.0 else 0.0) - around.count { it.second } / around.size.toDouble(), onTarget)
}

private class Result(val test: Test, val pattern: Pattern?, val chance: Double)

/** Below these, a pattern is shown as an early one or as a sure one. They hold for all comparisons together. */
private const val EARLY = 0.20
private const val SURE = 0.02

/** Even an unlikely difference stays an early one with fewer than this on a side. */
private const val SURE_EACH_SIDE = 12

/** All comparisons are judged together, whatever they are about, because each one is another try for chance. */
internal fun judge(tests: List<Test>): Map<Outcome, OutcomePatterns> {
    val (enough, tooFew) = tests.partition { test -> listOf(true, false).all { side -> test.sides.count { it == side } >= LEAST_EACH_SIDE } }
    val results = enough.map { it.compare() }.sortedBy { it.chance }
    // Benjamini and Hochberg: the share of wrong ones to expect among everything up to here.
    val wrong = results.mapIndexed { i, result -> result.chance * results.size / (i + 1) }.lowestToTheEnd()
    val found = mutableListOf<Pair<Test, Pattern>>()
    results.forEachIndexed { i, result ->
        val pattern = result.pattern?.takeIf { wrong[i] <= EARLY } ?: return@forEachIndexed
        val stronger = found.firstOrNull { (other) -> other.outcome == result.test.outcome && result.test.goesWith(other) }
        found += result.test to pattern.copy(
            isSure = wrong[i] <= SURE && minOf(pattern.better.of, pattern.other.of) >= SURE_EACH_SIDE,
            goesWith = stronger?.second,
        )
    }
    val shown = found.map { it.first }.toSet()
    return tests.groupBy { it.outcome }.mapValues { (outcome, all) ->
        OutcomePatterns(
            compared = all.first().scores.size,
            found = found.filter { it.first.outcome == outcome }.map { it.second }.sortedByDescending { it.isSure },
            unclear = all.filter { it !in tooFew && it !in shown }.map { it.factor },
            waiting = all.filter { it in tooFew }.map { it.factor },
        )
    }
}

/** The lowest from each place to the end. */
private fun List<Double>.lowestToTheEnd(): List<Double> = asReversed().runningReduce { lowest, next -> minOf(lowest, next) }.asReversed()

private fun Test.compare(): Result {
    fun side(which: Boolean) = scores.filterIndexed { i, _ -> sides[i] == which }
    val with = side(true)
    val without = side(false)
    val difference = with.map { it.score }.average() - without.map { it.score }.average()
    val order = rankSum(with.map { it.score }, without.map { it.score })
    val (better, other) = (if (difference > 0) with to without else without to with).let { (a, b) -> a.times() to b.times() }
    // The averages, the order and the counts on the page must all tell the same story.
    val agrees = order * difference > 0 && better.good.toLong() * other.of > other.good.toLong() * better.of
    val pattern = Pattern(factor, difference > 0, better, other, abs(difference), isSure = false)
    return Result(this, pattern.takeIf { agrees && abs(difference) >= outcome.leastDifference }, chanceOf(order))
}

internal fun List<Scored<*>>.times() = Times(count { it.good }, size)

/** True when both split the same workouts or days in nearly the same way, or the other way around: a correlation of 0.5. */
private fun Test.goesWith(other: Test): Boolean {
    val both = sides.zip(other.sides).filter { (a, b) -> a != null && b != null }
    val a = both.count { it.first == true }.toDouble()
    val b = both.count { it.second == true }.toDouble()
    val n = both.size
    val spread = sqrt(a * (n - a) * b * (n - b))
    return spread > 0 && abs(n * both.count { it.first == true && it.second == true } - a * b) / spread >= 0.5
}

/**
 * The rank-sum test of Mann and Whitney, as a number of standard deviations. Above 0 when [a] is mostly higher. It only
 * looks at the order, so one extraordinary workout can't make a pattern.
 */
internal fun rankSum(a: List<Double>, b: List<Double>): Double {
    val n = a.size + b.size
    val places = (a + b).groupingBy { it }.eachCount().toSortedMap()
    var before = 0
    val ranks = places.mapValues { (_, count) -> (before + (count + 1) / 2.0).also { before += count } }
    val above = a.sumOf { ranks.getValue(it) } - a.size * (a.size + 1) / 2.0 - a.size * b.size / 2.0
    val ties = places.values.sumOf { it.toDouble() * it * it - it } / (n * (n - 1.0))
    val spread = sqrt(a.size * b.size / 12.0 * (n + 1 - ties))
    if (spread == 0.0) return 0.0
    return (if (above > 0) maxOf(0.0, above - 0.5) else minOf(0.0, above + 0.5)) / spread
}

/** How likely chance alone gives [deviations] or more, to either side: the tails of the normal curve, by a formula of Abramowitz and Stegun. */
internal fun chanceOf(deviations: Double): Double {
    val x = abs(deviations)
    val t = 1 / (1 + 0.2316419 * x)
    val tail = t * (0.319381530 + t * (-0.356563782 + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))))
    return (2 * exp(-x * x / 2) / sqrt(2 * Math.PI) * tail).coerceIn(0.0, 1.0)
}
