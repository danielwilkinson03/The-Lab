package com.thelab.core.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/*
 * A year or a month to look back on. Nothing here is saved: it is worked out from what was logged, by the same rules
 * as the other pages. docs/RECAP.md has the rules in words.
 */

/** Everything about the days from [from] through [through], which is today at most. */
data class Recap(
    val from: LocalDate,
    val through: LocalDate,
    /** The last day of the year or month, which can still be ahead. */
    val to: LocalDate,
    val unit: WeightUnit,
    /** The first day of it with anything logged, or `null` when there is none. */
    val firstDay: LocalDate?,
    val lifting: RecapLifting,
    val food: RecapFood,
    val weight: RecapWeight?,
    /** Only those that were done, most often first. */
    val habits: List<RecapHabit>,
) {
    val isYear: Boolean get() = from.plusMonths(1) <= to
    val isOver: Boolean get() = through == to
}

/** @property workouts the finished ones in which something was done. */
data class RecapLifting(
    val workouts: Int,
    /** For every month that has begun. */
    val perMonth: Map<YearMonth, Int>,
    val weeks: RecapWeeks,
    /** Weight times reps of every set but warm-ups, as it was logged: one dumbbell, and without the body's own weight. */
    val movedG: Long,
    val cardio: RecapCardio,
    /** By how often. Counted as [newRecords] does. */
    val records: List<RecapRecords>,
    /** The largest first. */
    val jumps: List<LiftJump>,
    val muscles: Map<Muscle, MuscleSets>,
    /** What stands out about how the owner trains, most telling first. Empty with too few workouts to say. */
    val styles: List<LifterStyle>,
) {
    val sets: Int get() = muscles.values.sumOf { it.main }
}

/**
 * @property trained weeks with a workout. @property of all weeks since the first workout. One that isn't over, that is
 * only partly in the year or month, or that had days on hold is only in it when it has a workout.
 */
data class RecapWeeks(val trained: Int, val of: Int, val longestRun: Int)

/** @property times how many workouts had cardio in them. */
data class RecapCardio(val times: Int, val seconds: Long, val distanceCm: Long)

data class RecapRecords(val exercise: String, val counts: Map<Best, Int>)

/**
 * How far the estimated max of a lift went up: from the best of its first few workouts to the best of those after.
 *
 * @property steps by how much the best so far went up in each month, for months in which it did.
 */
data class LiftJump(val exercise: String, val fromG: Long, val toG: Long, val steps: Map<YearMonth, Long>) {
    val gainG: Long get() = toG - fromG
}

/** [count] of [of] workouts, or for some kinds weeks, sets or records. */
data class LifterStyle(val type: LifterType, val count: Int, val of: Int)

/** In the order in which they say the most. */
enum class LifterType {
    /** Trained in nearly every week. */
    METRONOME,
    /** Mostly before 9 AM. */
    EARLY_BIRD,
    /** Mostly from 8 PM on. */
    NIGHT_OWL,
    WEEKENDER,
    /** Many sets of 5 reps or fewer. */
    POWERHOUSE,
    /** Cardio in many workouts. */
    ENGINE,
    RECORD_BREAKER,
    /** Many sets in a workout. */
    WORKHORSE,
    /** Many different exercises. */
    EXPLORER,
    ALL_ROUNDER,
}

/** @property average of finished days with a full log, like every average in the app. @property days with a full log. */
data class RecapFood(val days: Int, val average: FoodAverage, val favorites: List<FavoriteFood>)

/** @property days on how many days it was eaten. */
data class FavoriteFood(val name: String, val days: Int)

/** The first and last trend of it, which are at least two weeks apart. */
data class RecapWeight(val weighInDays: Int, val first: WeightTrendDay, val last: WeightTrendDay)

data class RecapHabit(val name: String, val days: Int)

private const val LEAST_WORKOUTS_FOR_A_STYLE = 10
private const val LEAST_SESSIONS_FOR_A_JUMP = 4
private const val DAYS_FOR_A_CHANGE = 14L

/** Entries without a name of their own. */
private const val NAMELESS_SOURCE = "quick_add"

fun Reader.yearRecap(year: Int, today: LocalDate): Recap = recap(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31), today)

fun Reader.monthRecap(month: YearMonth, today: LocalDate): Recap = recap(month.atDay(1), month.atEndOfMonth(), today)

/** The months with anything logged, newest first. Quick over years of records. */
fun Reader.recapMonths(today: LocalDate): List<YearMonth> = loggedDays(today).map { YearMonth.from(it) }.distinct().sortedDescending()

private fun Reader.loggedDays(today: LocalDate): Set<LocalDate> =
    daysWith(FOOD_ENTRY, today).keys + daysWith(WEIGH_IN, today).keys + daysWith(HABIT_CHECK, today).keys + daysWith(HABIT_COUNT, today).keys +
        daysWith(WORKOUT, today, with = "\"done_at\":\"", without = "\"ended_at\":null").keys

private fun Reader.recap(from: LocalDate, to: LocalDate, today: LocalDate): Recap {
    val through = minOf(to, today)
    return Recap(
        from = from,
        through = through,
        to = to,
        unit = preferences().weightUnit,
        firstDay = loggedDays(through).filter { it >= from }.minOrNull(),
        lifting = recapLifting(from, through),
        food = recapFood(from, through, today),
        weight = recapWeight(from, through),
        habits = habits(today, since = from)
            .map { habit -> RecapHabit(habit.habit.name, habit.done.count { it in from..through }) }
            .filter { it.days > 0 }.sortedByDescending { it.days },
    )
}

private fun Reader.recapFood(from: LocalDate, through: LocalDate, today: LocalDate): RecapFood {
    val days = foodDays(from, through)
    val favorites = between(FOOD_ENTRY, from, through).map { it.data }.filter { it.source != NAMELESS_SOURCE && it.name.isNotBlank() }
        .groupBy { it.name.trim().lowercase() }.values
        .sortedWith(compareByDescending<List<FoodEntry>> { eaten -> eaten.distinctBy { it.day }.size }.thenByDescending { it.size })
        .map { eaten -> FavoriteFood(eaten.last().name.trim(), eaten.distinctBy { it.day }.size) }
    return RecapFood(days.count { it.status == DayStatus.LOGGED || it.status == DayStatus.FASTED }, days.average(today), favorites)
}

private fun Reader.recapWeight(from: LocalDate, through: LocalDate): RecapWeight? {
    val trend = between(WEIGHT_TREND_DAY, from, through).map { it.data }
    val first = trend.firstOrNull() ?: return null
    if (first.day.plusDays(DAYS_FOR_A_CHANGE) > trend.last().day) return null
    return RecapWeight(between(WEIGH_IN, from, through).distinctBy { it.data.day }.size, first, trend.last())
}

private fun Reader.recapLifting(from: LocalDate, through: LocalDate): RecapLifting {
    // All of them, because a record has to beat everything before it.
    val all = between(WORKOUT, FIRST_DAY, through).filter { it.data.endedAt != null && it.data.doneSets.isNotEmpty() }
    val here = all.map { it.data }.filter { it.day >= from }
    val records = all.recordsSince(from)
    val weeks = weeksOf(here.map { it.day }.toSet(), all.firstOrNull()?.data?.day, from, through)
    val muscles = here.muscleSets()
    val byMonth = here.groupingBy { YearMonth.from(it.day) }.eachCount()
    val cardio = here.map { workout -> workout.doneSets.filter { (exercise, _) -> exercise.isCardio }.map { it.second } }.filter { it.isNotEmpty() }
    return RecapLifting(
        workouts = here.size,
        perMonth = generateSequence(YearMonth.from(from)) { it.plusMonths(1) }.takeWhile { it <= YearMonth.from(through) }.associateWith { byMonth[it] ?: 0 },
        weeks = weeks,
        movedG = here.sumOf { workout -> workout.doneSets.sumOf { (exercise, set) -> set.movedG(exercise) } },
        cardio = RecapCardio(cardio.size, cardio.flatten().sumOf { it.seconds ?: 0 }, cardio.flatten().sumOf { it.distanceCm ?: 0 }),
        records = records,
        jumps = jumps(all.filter { it.data.day >= from }),
        muscles = muscles,
        styles = here.styles(weeks, records.sumOf { it.counts.values.sum() }, muscles.values.sumOf { it.main }),
    )
}

/** Nothing is ever saved with an earlier day. See [checkDay]. */
private val FIRST_DAY: LocalDate = LocalDate.of(2000, 1, 1)

private fun WorkoutSet.movedG(exercise: WorkoutExercise): Long {
    if (type == SetType.WARM_UP || exercise.isCardio) return 0
    return maxOf(0, weightG ?: 0) * (reps ?: 0)
}

private fun Reader.weeksOf(trained: Set<LocalDate>, firstEver: LocalDate?, from: LocalDate, through: LocalDate): RecapWeeks {
    if (trained.isEmpty()) return RecapWeeks(0, 0, 0)
    val startsOn = preferences().weekStartsOn
    val pauses = lifePauses()
    val since = maxOf(from, firstEver ?: from)
    val weeks = generateSequence(since.weekStart(startsOn)) { it.plusWeeks(1) }.takeWhile { it <= through }.mapNotNull { start ->
        val days = start.daysThrough(start.plusDays(6))
        when {
            days.any { it in trained } -> true
            days.first() < since || days.last() > through || days.any(pauses::cover) -> null
            else -> false
        }
    }.toList()
    var run = 0
    val longest = weeks.maxOf { done -> (if (done) ++run else { run = 0; 0 }) }
    return RecapWeeks(weeks.count { it }, weeks.size, longest)
}

/** The records set from [from] on, by exercise. The same as asking [newRecords] about each workout, but in one go. */
private fun List<Record<Workout>>.recordsSince(from: LocalDate): List<RecapRecords> {
    val best = mutableMapOf<Pair<String, Best>, Long>()
    val counts = mutableMapOf<String, MutableMap<Best, Int>>()
    val names = mutableMapOf<String, String>()
    // Two workouts from the same moment, as an import makes them, are not before one another.
    for ((_, together) in groupBy { it.data.day to it.data.at.toInstant() }.toSortedMap(compareBy<Pair<LocalDate, Instant>>({ it.first }, { it.second }))) {
        val tops = together.sessions().flatMap { (id, sessions) ->
            sessions.flatMap { session ->
                names[id] = session.sets.last().first.exercise.name
                Best.entries.mapNotNull { session.top(it) }.map { id to it }
            }
        }
        for ((id, top) in tops) {
            val old = best[id to top.best] ?: continue
            if (top.day >= from && top.value > old) counts.getOrPut(id, ::mutableMapOf).merge(top.best, 1, Int::plus)
        }
        for ((id, top) in tops) best.merge(id to top.best, top.value, ::maxOf)
    }
    return counts.map { (id, counted) -> RecapRecords(names.getValue(id), counted) }.sortedByDescending { it.counts.values.sum() }
}

/** Without workouts that were light on purpose: they would make a lift start lower than it was. */
private fun Reader.jumps(workouts: List<Record<Workout>>): List<LiftJump> {
    val lighter = lighterWeeks()
    val easing = easeBacks()
    val full = workouts.filter { (_, _, workout) -> !workout.easier && lighter.none { workout.day in it } && easing.none { workout.day in it } }
    return full.sessions().values.mapNotNull { sessions ->
        val tops = sessions.mapNotNull { it.top(Best.ESTIMATED_MAX) }
        if (tops.size < LEAST_SESSIONS_FOR_A_JUMP) return@mapNotNull null
        val first = minOf(3, tops.size / 3)
        val start = tops.take(first).maxOf { it.value }
        var best = start
        val steps = mutableMapOf<YearMonth, Long>()
        for (top in tops.drop(first)) if (top.value > best) {
            steps.merge(YearMonth.from(top.day), top.value - best, Long::plus)
            best = top.value
        }
        LiftJump(sessions.last().sets.last().first.exercise.name, start, best, steps).takeIf { best > start }
    }.sortedByDescending { it.gainG }
}

private val MORNING_ENDS: LocalTime = LocalTime.of(9, 0)
private val NIGHT_STARTS: LocalTime = LocalTime.of(20, 0)

private fun List<Workout>.styles(weeks: RecapWeeks, records: Int, sets: Int): List<LifterStyle> {
    if (size < LEAST_WORKOUTS_FOR_A_STYLE) return emptyList()
    val times = mapNotNull { it.startTime }
    val working = flatMap { it.doneSets }.filter { (exercise, set) -> set.type == SetType.WORKING && exercise.countsForMuscles && (set.reps ?: 0) > 0 }
    val exercises = flatMap { workout -> workout.doneSets.map { it.first.exerciseId } }.distinct().size
    fun style(type: LifterType, count: Int, of: Int, applies: Boolean) = LifterStyle(type, count, of).takeIf { applies }
    fun share(type: LifterType, count: Int, of: Int, least: Double) = style(type, count, of, of > 0 && count >= of * least)
    val early = times.count { it < MORNING_ENDS }
    val late = times.count { it >= NIGHT_STARTS }
    // A few with a time, among many brought over without one, say nothing about the rest.
    val timed = if (times.size * 2 >= size) times.size else 0
    return listOfNotNull(
        style(LifterType.METRONOME, weeks.trained, weeks.of, weeks.of >= 8 && weeks.trained >= weeks.of * 0.9),
        share(LifterType.EARLY_BIRD, early, timed, 0.6),
        share(LifterType.NIGHT_OWL, late, timed, 0.6),
        share(LifterType.WEEKENDER, count { it.day.dayOfWeek == DayOfWeek.SATURDAY || it.day.dayOfWeek == DayOfWeek.SUNDAY }, size, 0.6),
        share(LifterType.POWERHOUSE, working.count { (_, set) -> set.reps!! <= 5 }, working.size, 0.4),
        share(LifterType.ENGINE, count { workout -> workout.doneSets.any { (exercise, _) -> exercise.isCardio } }, size, 0.5),
        share(LifterType.RECORD_BREAKER, records, size, 1.0),
        share(LifterType.WORKHORSE, sets, size, 25.0),
        style(LifterType.EXPLORER, exercises, size, exercises >= 40),
    ).ifEmpty { listOf(LifterStyle(LifterType.ALL_ROUNDER, exercises, size)) }
}
