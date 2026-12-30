package com.thelab.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/*
 * A real test of one thing, on the owner. The order of the weeks is drawn by chance, so that nothing else can decide which
 * workouts got it. That is what "What works for me" can't do. docs/EXPERIMENTS.md has the rules in words.
 */

/** Every experiment, past ones included. Never two at the same time: see [startExperiment]. */
val EXPERIMENT = EntryKind("experiment", Experiment.serializer(), Experiment::check)

@Serializable
data class Experiment(
    /** The first day. */
    val day: Day,
    val what: What,
    /** What the owner called it, for [What.SOMETHING_ELSE] only. */
    val name: String?,
    /** It is done the day before a workout. Otherwise on the day itself, before the workout. */
    @SerialName("day_before") val dayBefore: Boolean,
    /** The least to eat in the weeks with it, for [What.CARBS] only. */
    @SerialName("carbs_mg") val carbsMg: Long?,
    /** For [What.BEDTIME] only. */
    @SerialName("bed_by") val bedBy: ClockTime?,
    /** Whether each week is one with it, in the order that was drawn when it started. */
    val weeks: List<Boolean>,
    /** Days that went differently than planned. */
    @SerialName("left_out") val leftOut: List<Day> = emptyList(),
    /** Days between the end and the moment the owner added more weeks. They belong to no week. */
    val waited: List<Day> = emptyList(),
    /** The last day, when the owner stopped it early. */
    @SerialName("last_day") val lastDay: Day? = null,
) {
    /** Only things that wear off within about a day. Otherwise the weeks without it aren't without it. */
    @Serializable
    enum class What {
        @SerialName("caffeine") CAFFEINE,
        @SerialName("carbs") CARBS,
        @SerialName("bedtime") BEDTIME,
        @SerialName("something_else") SOMETHING_ELSE,
    }

    internal fun check() {
        checkDay(day)
        (leftOut + waited + listOfNotNull(lastDay)).forEach(::checkDay)
        require((what == What.SOMETHING_ELSE) == (name != null)) { "only something else has a name" }
        name?.let(::checkName)
        require((what == What.CARBS) == (carbsMg != null)) { "only carbs have an amount" }
        require(carbsMg == null || carbsMg in 1_000..2_000_000) { "the carbs are out of range" }
        require((what == What.BEDTIME) == (bedBy != null)) { "only a bedtime has a time" }
        require(weeks.size in LEAST_WEEKS..MOST_WEEKS && weeks.count { it } * 2 == weeks.size) { "half of the weeks need to be with it" }
        require(lastDay == null || lastDay >= day) { "an experiment can't end before it starts" }
    }

    companion object {
        /** With fewer, even a perfect difference is too likely to be chance. */
        const val LEAST_WEEKS = 6
        const val MOST_WEEKS = 14

        /** More of the same kind in a row could be mistaken for getting stronger. */
        internal const val MOST_IN_A_ROW = 3
    }
}

/** Every order that could be drawn for this many weeks: half with and half without. */
internal fun weekOrders(weeks: Int): List<List<Boolean>> = (0 until (1 shl weeks))
    .filter { Integer.bitCount(it) * 2 == weeks }
    .map { bits -> List(weeks) { bits shr it and 1 == 1 } }
    .filter(::isMixed)

private fun isMixed(weeks: List<Boolean>) = weeks.windowed(Experiment.MOST_IN_A_ROW + 1).none { it.distinct().size == 1 }

fun drawWeeks(weeks: Int, random: Random = Random.Default): List<Boolean> = weekOrders(weeks).random(random)

/** Two more, one of each kind. */
private fun List<Boolean>.withTwoMore(random: Random): List<Boolean> =
    listOf(listOf(true, false), listOf(false, true)).map { this + it }.filter(::isMixed).random(random)

/** The place of a day in an experiment. [week] counts from 0, [dayOfWeek] from 1 to 7. */
data class ExperimentDay(val week: Int, val dayOfWeek: Int, val with: Boolean)

/**
 * Which kind each day is. A week is seven days that aren't on hold, so a pause moves everything after it.
 *
 * @property lastDay the last day that belongs to a week. `null` while a pause keeps anyone from knowing.
 */
class ExperimentPlan internal constructor(val experiment: Experiment, pauses: List<LifePause>) {
    private val days: Map<LocalDate, ExperimentDay>
    val lastDay: LocalDate?

    init {
        val days = LinkedHashMap<LocalDate, ExperimentDay>()
        val all = experiment.weeks.size * 7
        var day = experiment.day
        while (days.size < all) {
            if (pauses.any { it.lastDay == null && day in it }) break
            if (experiment.lastDay != null && day > experiment.lastDay) break
            if (!pauses.cover(day) && day !in experiment.waited) days[day] = ExperimentDay(days.size / 7, days.size % 7 + 1, experiment.weeks[days.size / 7])
            day = day.plusDays(1)
        }
        this.days = days
        lastDay = experiment.lastDay ?: days.keys.lastOrNull()?.takeIf { days.size == all }
    }

    val wasStopped get() = experiment.lastDay != null

    /** `null` before it starts, on hold, and after it is over. */
    fun on(day: LocalDate): ExperimentDay? = days[day]

    /** The newest week that began by then, also on hold. `null` before the first one. */
    fun weekUpTo(day: LocalDate): Int? = days.entries.lastOrNull { it.key <= day }?.value?.week

    /** What happens on this day no longer counts. The day after the last one can still have a workout that does. */
    fun isOver(day: LocalDate): Boolean = lastDay != null && day > (if (experiment.dayBefore && !wasStopped) lastDay.plusDays(1) else lastDay)

    /** The day to do it, or leave it, for a workout on [workoutDay]. */
    internal fun dayFor(workoutDay: LocalDate): LocalDate = if (experiment.dayBefore) workoutDay.minusDays(1) else workoutDay

    internal val lastWorkoutDay: LocalDate? get() = lastDay?.let { if (experiment.dayBefore) it.plusDays(1) else it }
}

fun Reader.experiments(): List<Record<Experiment>> = all(EXPERIMENT)

/** The newest one, unless it was over before [today]. It stays here until its answer can be shown. */
fun Reader.runningExperiment(today: LocalDate): Pair<Record<Experiment>, ExperimentPlan>? {
    val newest = experiments().lastOrNull() ?: return null
    return ExperimentPlan(newest.data, lifePauses()).takeIf { !it.isOver(today) }?.let { newest to it }
}

fun Reader.experimentPlan(experiment: Experiment) = ExperimentPlan(experiment, lifePauses())

/** The day a new one starts. After today's workout that is tomorrow, because nobody knew today's kind before it. */
fun Reader.experimentStart(today: LocalDate): LocalDate =
    if (between(WORKOUT, today, today).isEmpty()) today else today.plusDays(1)

/** Returns its id, or `null` without saving anything while another one is running. */
fun Editor.startExperiment(experiment: Experiment, today: LocalDate): String? =
    if (runningExperiment(today) != null) null else add(EXPERIMENT, experiment)

/** Yesterday was the last day. One that has no days behind it is gone, as if it never was. */
fun Editor.stopExperiment(id: String, today: LocalDate) {
    val (record, _) = runningExperiment(today)?.takeIf { it.first.id == id } ?: return
    if (record.data.day >= today) delete(EXPERIMENT, id) else change(EXPERIMENT, id, record.data.copy(lastDay = today.minusDays(1)))
}

/** For a while after it was stopped, as if it never was. */
fun Experiment.canGoOn(today: LocalDate) = lastDay == today.minusDays(1)

fun Editor.goOnWithExperiment(id: String, today: LocalDate) {
    val experiment = get(EXPERIMENT, id)?.data ?: return
    if (experiment.canGoOn(today) && experiments().last().id == id) change(EXPERIMENT, id, experiment.copy(lastDay = null))
}

/** Says whether [day] went differently than planned, so that its workout isn't compared. */
fun Editor.leaveOut(id: String, day: LocalDate, isOut: Boolean) {
    val experiment = get(EXPERIMENT, id)?.data ?: return
    change(EXPERIMENT, id, experiment.copy(leftOut = (if (isOut) experiment.leftOut + day else experiment.leftOut - day).distinct().sorted()))
}

/** How long after the end two more weeks still belong to the same experiment. */
private const val DAYS_TO_ADD = 28L

/**
 * Two more weeks can only be added when there were too few workouts for any answer. Adding them after seeing an answer,
 * until it is a nice one, would make chance win in the end.
 */
fun ExperimentPlan.canAddWeeks(answer: ExperimentAnswer, today: LocalDate): Boolean =
    answer.verdict == Verdict.TOO_FEW && !wasStopped && experiment.weeks.size < Experiment.MOST_WEEKS && isOver(today) && today <= lastDay!!.plusDays(DAYS_TO_ADD)

fun Editor.addExperimentWeeks(id: String, today: LocalDate, random: Random = Random.Default) {
    val experiment = get(EXPERIMENT, id)?.data ?: return
    val plan = experimentPlan(experiment)
    if (experiments().last().id != id || !plan.canAddWeeks(experimentAnswer(experiment), today)) return
    val from = experimentStart(today)
    change(EXPERIMENT, id, experiment.copy(weeks = experiment.weeks.withTwoMore(random), waited = experiment.waited + plan.lastDay!!.plusDays(1).daysThrough(from.minusDays(1))))
}

/** How many workouts there were on each side, whatever came out. All that is told while it is running. */
data class ExperimentCount(val with: Int, val without: Int, val leftOut: Int) {
    val each get() = minOf(with, without)
}

enum class Verdict {
    /** Fewer than [LEAST_EACH_SIDE] workouts on a side. */
    TOO_FEW,

    /** Nothing that stands out from chance, or too small to matter. */
    NO_DIFFERENCE,

    /** Chance alone gives this in at most 1 of 5 experiments. */
    MAYBE,

    /** Chance alone gives this in at most 1 of 20. */
    REAL,
}

/** One workout, with how it went next to the middle of both sides. 0.02 is 2% stronger. */
data class ExperimentWorkout(val day: LocalDate, val with: Boolean, val score: Double)

data class ExperimentAnswer(
    val verdict: Verdict,
    /** Those that could be compared, oldest first. */
    val workouts: List<ExperimentWorkout>,
    /** How much stronger the lifts were with it. Below 0 when it went better without. */
    val difference: Double,
    val count: ExperimentCount,
) {
    /** How many workouts were better than the middle. */
    fun times(with: Boolean): Times = workouts.filter { it.with == with }.let { side -> Times(side.count { it.score > 1e-9 }, side.size) }
}

private class Sided(val workouts: List<Pair<Workout, ExperimentDay>>, val leftOut: Int)

/** Each finished workout with the kind of day it had. Nothing that was light on purpose, and nothing that didn't go to plan. */
private fun Reader.sided(plan: ExperimentPlan): Sided {
    val first = plan.experiment.let { if (it.dayBefore) it.day.plusDays(1) else it.day }
    val last = plan.lastWorkoutDay ?: LocalDate.of(2099, 12, 31)
    if (last < first) return Sided(emptyList(), 0)
    val lighter = lighterWeeks()
    val easeBacks = easeBacks()
    val all = between(WORKOUT, first, last).map { it.data }.filter { it.endedAt != null && it.hasLifting }
        .mapNotNull { workout -> plan.on(plan.dayFor(workout.day))?.let { workout to it } }
    val eaten = if (plan.experiment.carbsMg == null || all.isEmpty()) emptyMap() else foodDays(first.minusDays(1), all.last().first.day).associateBy { it.day }
    val kept = all.filterNot { (workout, day) ->
        val on = plan.dayFor(workout.day)
        // The food log knows. A day that isn't fully logged is taken at the owner's word.
        val carbs = eaten[on]?.takeIf { it.isWhole(Nutrient.CARBS) }?.totals?.carbsMg
        workout.easier || lighter.any { workout.day in it } || easeBacks.any { workout.day in it } || on in plan.experiment.leftOut ||
            carbs != null && (carbs >= plan.experiment.carbsMg!!) != day.with
    }
    return Sided(kept, all.size - kept.size)
}

private fun Sided.count() = ExperimentCount(workouts.count { it.second.with }, workouts.count { !it.second.with }, leftOut)

/** How far it is. Never how it looks, because a glance halfway changes how hard anyone tries. */
fun Reader.experimentCount(experiment: Experiment): ExperimentCount = sided(experimentPlan(experiment)).count()

/** What came out. Only show it once the plan [ExperimentPlan.isOver]. Nothing of it is saved, so correcting a workout corrects it too. */
fun Reader.experimentAnswer(experiment: Experiment): ExperimentAnswer {
    val sided = sided(experimentPlan(experiment))
    val result = compare(sided.workouts, experiment.weeks)
    return ExperimentAnswer(result.verdict, result.workouts, result.difference, sided.count())
}

internal class Compared(val verdict: Verdict, val workouts: List<ExperimentWorkout>, val difference: Double)

/** One lift in one workout. [strength] is the logarithm of its estimated max, so that every lift counts in percent. */
private class Seen(val workout: Workout, val on: ExperimentDay, val strength: Double)

/** Below these, a difference is taken as real or as a maybe. */
private const val REAL_CHANCE = 0.05
private const val MAYBE_CHANCE = 0.20

/**
 * Every lift gets a straight line through its own workouts, because the owner gets stronger. What counts is how far each
 * workout is from that line. Two tests must then agree, and the more careful one decides:
 *
 * - All other orders of the weeks that could have been drawn. A good week lifts all of its workouts together, and only
 *   this one knows that.
 * - The rank-sum test over the workouts, so that one extraordinary workout can't decide.
 */
internal fun compare(workouts: List<Pair<Workout, ExperimentDay>>, weeks: List<Boolean>): Compared {
    val days = IdentityHashMap<Workout, ExperimentDay>().apply { workouts.forEach { (workout, day) -> put(workout, day) } }
    val lifts = liftTimes(workouts.map { it.first }).map { times ->
        val middle = times.map { it.max }.sorted().let { it[it.size / 2] }.toDouble()
        times.filter { abs(it.max / middle - 1) <= FAR_OFF }.map { Seen(it.workout, days.getValue(it.workout), ln(it.max.toDouble())) }
    }.filter { seen -> listOf(true, false).all { side -> seen.count { it.on.with == side } >= 2 } }

    val n = weeks.size
    val strengths = DoubleArray(n)
    val spreads = Array(n) { DoubleArray(n) }
    val offLines = lifts.map { seen ->
        val line = FittedLine(seen.map { it.workout.day.toEpochDay().toDouble() })
        val off = line.without(seen.map { it.strength })
        seen.forEachIndexed { i, it -> strengths[it.on.week] += off[i] }
        for (week in 0 until n) {
            val other = line.without(seen.map { if (it.on.week == week) 1.0 else 0.0 })
            seen.forEachIndexed { i, it -> spreads[it.on.week][week] += other[i] }
        }
        line to off
    }
    /** How well an order of the weeks explains what happened, and how large it says the difference is. */
    fun fit(order: List<Boolean>): Pair<Double, Double> {
        val with = order.indices.filter { order[it] }
        val shared = with.sumOf { strengths[it] }
        val spread = with.sumOf { a -> with.sumOf { b -> spreads[a][b] } }
        return if (spread < 1e-9) 0.0 to 0.0 else shared / sqrt(spread) to shared / spread
    }
    val (fits, effect) = fit(weeks)

    val scores = IdentityHashMap<Workout, MutableList<Double>>()
    lifts.zip(offLines).forEach { (seen, lineAndOff) ->
        val (line, off) = lineAndOff
        val sides = line.without(seen.map { if (it.on.with) 1.0 else 0.0 })
        seen.forEachIndexed { i, it -> scores.getOrPut(it.workout, ::mutableListOf) += off[i] - effect * sides[i] + effect * (if (it.on.with) 0.5 else -0.5) }
    }
    val scored = workouts.mapNotNull { (workout, on) -> scores[workout]?.average()?.let { ExperimentWorkout(workout.day, on.with, exp(it) - 1) } }
    val (with, without) = scored.partition { it.with }
    val difference = exp(effect) - 1
    if (minOf(with.size, without.size) < LEAST_EACH_SIDE) return Compared(Verdict.TOO_FEW, scored, difference)

    val orders = weekOrders(n)
    val shuffled = orders.count { abs(fit(it).first) >= abs(fits) - 1e-12 } / orders.size.toDouble()
    val order = rankSum(with.map { it.score }, without.map { it.score })
    val chance = maxOf(shuffled, chanceOf(order))
    return Compared(
        verdict = when {
            abs(difference) < Outcome.LIFTING.leastDifference || order * difference <= 0 -> Verdict.NO_DIFFERENCE
            chance <= REAL_CHANCE -> Verdict.REAL
            chance <= MAYBE_CHANCE -> Verdict.MAYBE
            else -> Verdict.NO_DIFFERENCE
        },
        workouts = scored,
        difference = difference,
    )
}

/** The straight line that fits best through values at these [times]. */
private class FittedLine(times: List<Double>) {
    private val fromMiddle = times.average().let { middle -> times.map { it - middle } }
    private val spread = fromMiddle.sumOf { it * it }

    /** How far each of [values] is from their line. */
    fun without(values: List<Double>): List<Double> {
        val middle = values.average()
        val slope = if (spread == 0.0) 0.0 else values.indices.sumOf { fromMiddle[it] * values[it] } / spread
        return values.mapIndexed { i, value -> value - middle - slope * fromMiddle[i] }
    }
}
