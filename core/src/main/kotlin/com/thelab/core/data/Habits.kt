package com.thelab.core.data

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * Questions about habits that more than one place asks: the Habits tab, Today, the widget, reminders, the weekly review
 * and Claude. docs/HABITS.md has the rules in words.
 */

/** Older unpaused days can't move the strength score by a whole percent, so they aren't read for it. */
private const val STRENGTH_DAYS = 400

/** After this many times in a row, a daily habit is halfway from where it was to 100%. */
private const val HALFWAY_TIMES = 13.0

/** A habit as it stands [today]. */
data class HabitNow(
    /** Every version of it, oldest first. */
    val versions: List<Habit>,
    val today: LocalDate,
    /** The days the owner ticked, or counted enough on. See [Reader.habits] for how far back these sets go. */
    val ticked: Set<LocalDate>,
    /** The days that ticked themselves. */
    val byItself: Set<LocalDate>,
    /** Planned for that very day, and it didn't happen. Days of a "times a week" habit are never in here. */
    val missed: Set<LocalDate>,
    val doneThisWeek: Int,
    /** From 0 to 100. */
    val strength: Int,
    /** True when it waits for a target the owner hasn't set, so it can't tick itself yet. */
    val needsTarget: Boolean,
    /** What the owner counted, on days with anything. It goes as far back as [ticked]. */
    val amounts: Map<LocalDate, Int> = emptyMap(),
    /** When everything was on hold. Nothing is planned on those days, and doing it anyway counts as extra. */
    val pauses: List<LifePause> = emptyList(),
) {
    /** The version that applies today. */
    val habit: Habit get() = versions.last()

    val done: Set<LocalDate> = ticked + byItself

    val isDoneToday get() = today in done

    /** Everything is on hold today, which the owner chose apart from pausing this one habit. */
    val isOnHold get() = pauses.cover(today)

    /** Belongs on today's list. A habit that was done stays on it, so that nothing jumps away when ticked. */
    val isForToday: Boolean
        get() = !habit.paused && !isOnHold && (isDoneToday || habit.weekdays?.contains(today.dayOfWeek) ?: (doneThisWeek < habit.perWeek))

    /** What the owner counts toward on [day], or `null` when one tick makes it done. */
    fun goalOn(day: LocalDate): HabitGoal? = versions.on(day).goal

    fun amountOn(day: LocalDate): Int = amounts[day] ?: 0

    /** False for days that are up to what was logged, by the rule the habit had then. */
    fun canChange(day: LocalDate): Boolean = day !in byItself && (day in ticked || versions.on(day).auto == null)
}

/** What one day was for a habit. */
enum class HabitDay {
    /** Done on a day it was planned for. Every day a "times a week" habit is done is one of these. */
    DONE,
    /** Done without being planned, such as on a pause. */
    EXTRA,
    MISSED,
    /** Nothing was planned, or the day isn't over. */
    NONE,
}

/** A habit in one week, up to today at most. */
data class HabitWeek(
    /** The version that applied at the end. */
    val habit: Habit,
    val from: LocalDate,
    /** One for each day from [from] on. */
    val days: List<HabitDay>,
    /** From 0 to 100, at the end of the last of the [days]. */
    val strength: Int,
    /**
     * What was counted on each of the [days], in the unit of [habit]. `null` for a day on which that wasn't counted,
     * and all of it is `null` when the habit has no goal.
     */
    val amounts: List<Int?>? = null,
    /** How many of the [days] were in a [LifePause]. */
    val daysOnHold: Int = 0,
) {
    /** All of the [amounts] together, or `null` without any. */
    val counted: Int? get() = amounts?.sumOf { it ?: 0 }

    /** What counts toward [planned]. Like the Habits tab, a "times a week" habit counts every day it was done. */
    val done: Int get() = days.count { it == HabitDay.DONE || it == HabitDay.EXTRA && habit.timesAWeek != null }

    /**
     * The planned days that are over or done, or the times in a full week for a "times a week" habit. A week with a
     * [LifePause] in it asks for no more than was done, because the strength score lets it go too.
     */
    val planned: Int get() = habit.timesAWeek?.let { if (daysOnHold > 0) minOf(it, done) else it } ?: days.count { it == HabitDay.DONE || it == HabitDay.MISSED }

    /** Done on days without a plan. */
    val extra: Int get() = days.count { it == HabitDay.DONE || it == HabitDay.EXTRA } - done
}

/** One habit's weeks, oldest first. Weeks from before it was made or first done are left out, so there can be none. */
data class HabitHistory(
    /** The [Record.rev] of the version that applies now, to notice when it changed. */
    val rev: Long,
    val now: HabitNow,
    val weeks: List<HabitWeek>,
)

/**
 * The [weeks] weeks up to the one that [last] is in, for every habit. The days are the same as in the habit's own
 * history, so a week looks back with what is known now: a tick filled in later counts.
 */
fun Reader.habitWeeks(last: LocalDate, weeks: Int, today: LocalDate): List<HabitHistory> {
    val startsOn = preferences().weekStartsOn
    val starts = List(weeks) { last.weekStart(startsOn).minusWeeks(weeks - 1L - it) }.filter { it <= today }
    if (starts.isEmpty()) return emptyList()
    val revs = all(HABIT).associate { it.data.habitId to it.rev }
    val all = habitVersions(today).groupBy { it.habitId }.values
    val pauses = lifePauses()
    val from = all.minOfOrNull { minOf(starts.first(), Timeline(it, pauses).strengthFrom(minOf(starts.first().plusDays(6), today))) } ?: return emptyList()
    val targets = dayTargets(from, today)
    return habitsNow(all, from, today).map { now ->
        val timeline = Timeline(now.versions, pauses) { rule, day -> targets.canTick(rule, day) }
        val began = minOf(timeline.since, now.done.minOrNull() ?: timeline.since)
        HabitHistory(
            rev = revs.getValue(now.habit.habitId),
            now = now,
            weeks = starts.filter { it.plusDays(6) >= began }.map { start ->
                val end = minOf(start.plusDays(6), today)
                HabitWeek(
                    habit = now.versions.on(end),
                    from = start,
                    days = start.daysThrough(end).map { day ->
                        when (day) {
                            in now.done -> if (timeline.counts(day)) HabitDay.DONE else HabitDay.EXTRA
                            in now.missed -> HabitDay.MISSED
                            else -> HabitDay.NONE
                        }
                    },
                    // A week that is over is judged the next morning, when its last day can be missed too.
                    strength = (end.plusDays(1).let { next -> if (next <= today) timeline.strength(now.done - next, next, startsOn) else timeline.strength(now.done, end, startsOn) } * 100).roundToInt(),
                    amounts = now.amountsOf(start.daysThrough(end), now.versions.on(end).goal),
                    daysOnHold = start.daysThrough(end).count(pauses::cover),
                )
            },
        )
    }
}

private fun HabitNow.amountsOf(days: List<LocalDate>, goal: HabitGoal?): List<Int?>? = goal?.let {
    days.map { day ->
        val rule = versions.on(day)
        when {
            rule.goal?.unit != goal.unit || rule.goal == null -> null
            day < versions.first().effectiveFrom || rule.paused || pauses.cover(day) -> amounts[day]
            else -> amountOn(day)
        }
    }
}

/**
 * Every habit in the order they were made, paused ones included. The days go back a little over a year, not counting
 * pauses, or to [since] if that is earlier.
 */
fun Reader.habits(today: LocalDate, since: LocalDate = today): List<HabitNow> {
    val all = habitVersions(today).groupBy { it.habitId }.values
    val pauses = lifePauses()
    return habitsNow(all, minOf(since, all.minOfOrNull { Timeline(it, pauses).strengthFrom(today) } ?: today), today)
}

/** One habit with its whole history, or `null` when it doesn't exist. */
fun Reader.habit(habitId: String, today: LocalDate): HabitNow? {
    val versions = habitVersions(today).filter { it.habitId == habitId }
    if (versions.isEmpty()) return null
    val firstTick = listOfNotNull(
        all(HABIT_CHECK).firstOrNull { it.data.habitId == habitId }?.data?.day,
        all(HABIT_COUNT).firstOrNull { it.data.habitId == habitId }?.data?.day,
    ).minOrNull()
    return habitsNow(listOf(versions), minOf(Timeline(versions, lifePauses()).strengthFrom(today), versions.first().effectiveFrom, firstTick ?: today), today).single()
}

/**
 * Oldest first. Nobody plans a version for later: one with a later date was saved while the phone's date was ahead, such
 * as before a flight west. It applies now, or a new habit would vanish and a change would seem to do nothing.
 */
private fun Reader.habitVersions(today: LocalDate): List<Habit> =
    all(HABIT).map { it.data }.map { if (it.effectiveFrom > today) it.copy(effectiveFrom = today) else it }

/**
 * Ticks a habit for a day, or takes the tick away. Setting what is already so changes nothing. For a day with a goal,
 * use [addToHabit] or [setHabitAmount].
 */
fun Editor.setHabitDone(habitId: String, day: LocalDate, done: Boolean) {
    if (done) return set(HABIT_CHECK, "$habitId-$day", HabitCheck(day, habitId))
    clear(HABIT_CHECK, "$habitId-$day")
    // Enough can have been counted that day before the habit went back to a single tick.
    clear(HABIT_COUNT, "$habitId-$day")
}

/** Says how much of a habit was done on a day. Nothing also takes away a tick from before the habit had a goal. */
fun Editor.setHabitAmount(habitId: String, day: LocalDate, amount: Int) {
    if (amount > 0) set(HABIT_COUNT, "$habitId-$day", HabitCount(day, habitId, minOf(amount, HabitCount.MOST_A_DAY))) else setHabitDone(habitId, day, false)
}

/** Adds to what was counted on a day, or takes off when [by] is below zero. Every tap counts, however fast they come. */
fun Editor.addToHabit(habitId: String, day: LocalDate, by: Int) =
    setHabitAmount(habitId, day, (get(HABIT_COUNT, "$habitId-$day")?.data?.amount ?: 0) + by)

/** Adds [habit], or a new version of it from its `effective_from` on when something about it changed. */
fun Editor.saveHabit(habit: Habit) {
    val old = all(HABIT).lastOrNull { it.data.habitId == habit.habitId }?.data
    // The phone's date can have been ahead before. An earlier version would never apply.
    val new = if (old == null) habit else habit.copy(effectiveFrom = maxOf(habit.effectiveFrom, old.effectiveFrom))
    if (new != old?.copy(effectiveFrom = new.effectiveFrom)) addVersion(HABIT, new)
}

/** When to remind the owner of each habit that has a reminder, by habit id. */
fun Reader.habitReminders(): Map<String, LocalTime> = all(HABIT_REMINDER).associate { it.data.habitId to it.data.time }

/** Sets the one reminder of a habit, or takes it away when [time] is `null`. */
fun Editor.setHabitReminder(habitId: String, time: LocalTime?) {
    if (time != null) set(HABIT_REMINDER, habitId, HabitReminder(habitId, time)) else clear(HABIT_REMINDER, habitId)
}

private fun Reader.habitsNow(all: Collection<List<Habit>>, from: LocalDate, today: LocalDate): List<HabitNow> {
    if (all.isEmpty()) return emptyList()
    val weekStartsOn = preferences().weekStartsOn
    val week = today.weekStart(weekStartsOn)
    val checks = between(HABIT_CHECK, from, today).groupBy({ it.data.habitId }, { it.data.day })
    val counts = between(HABIT_COUNT, from, today).groupBy { it.data.habitId }
    val targets = dayTargets(from, today)
    val pauses = lifePauses()
    val automatic = automaticDays(all.flatten(), from, today, targets)
    return all.map { versions ->
        val timeline = Timeline(versions, pauses) { rule, day -> targets.canTick(rule, day) }
        val amounts = counts[versions.first().habitId].orEmpty().associate { it.data.day to it.data.amount }
        val enough = amounts.filter { (day, amount) -> versions.goalFor(day)?.let { amount >= it.amount } == true }.keys
        val ticked = checks[versions.first().habitId].orEmpty().toSet() + enough
        val byItself = automatic.filter { (day, rules) -> day >= timeline.since && versions.on(day).auto in rules }.keys
        val done = ticked + byItself
        HabitNow(
            versions = versions,
            today = today,
            ticked = ticked,
            byItself = byItself,
            missed = maxOf(from, timeline.since).daysThrough(today.minusDays(1)).filter { it !in done && timeline.isPlanned(it) }.toSet(),
            doneThisWeek = done.count { it >= week },
            strength = (timeline.strength(done, today, weekStartsOn) * 100).roundToInt(),
            needsTarget = !targets.canTick(versions.last().auto, today),
            amounts = amounts,
            pauses = pauses,
        )
    }
}

/** What each day had that can tick a habit. Reads only what one of the [habits] asks for. */
private fun Reader.automaticDays(habits: List<Habit>, from: LocalDate, today: LocalDate, targets: DayTargetsLookup): Map<LocalDate, Set<AutoTick>> {
    val rules = habits.mapNotNull { it.auto }.toSet()
    if (rules.isEmpty()) return emptyMap()
    val start = maxOf(from, habits.filter { it.auto != null }.minOf { it.effectiveFrom })
    val found = mutableMapOf<LocalDate, MutableSet<AutoTick>>()
    fun tick(day: LocalDate, rule: AutoTick) = found.getOrPut(day, ::mutableSetOf).add(rule)

    if (AutoTick.WEIGH_IN in rules) between(WEIGH_IN, start, today).forEach { tick(it.data.day, AutoTick.WEIGH_IN) }
    if (AutoTick.WORKOUT in rules) {
        between(WORKOUT, start, today).map { it.data }.filter { it.endedAt != null && it.doneSets.isNotEmpty() }.forEach { tick(it.day, AutoTick.WORKOUT) }
    }
    if (rules.any { it == AutoTick.PROTEIN || it == AutoTick.CALORIES || it == AutoTick.FOOD_LOGGED }) {
        for (food in foodDays(start, today)) {
            if (food.status == DayStatus.LOGGED || food.status == DayStatus.FASTED) tick(food.day, AutoTick.FOOD_LOGGED)
            val target = targets.on(food.day)?.nutrients ?: continue
            if (food.reachedProtein(target)) tick(food.day, AutoTick.PROTEIN)
            if (food.isNearCalories(target)) tick(food.day, AutoTick.CALORIES)
        }
    }
    return found
}

/** False on days without the target that [rule] waits for. Such a day is nobody's miss. */
private fun DayTargetsLookup.canTick(rule: AutoTick?, day: LocalDate): Boolean = when (rule) {
    AutoTick.PROTEIN -> (on(day)?.nutrients?.proteinMg ?: 0) > 0
    AutoTick.CALORIES -> (on(day)?.nutrients?.energyCal ?: 0) > 0
    else -> true
}

/** Compares what the screens show, so that "175.0 / 175.0 g" is never short by a crumb. Enough is enough on a partial day too. */
private fun FoodDay.reachedProtein(target: Nutrients): Boolean {
    val wanted = target.proteinMg?.takeIf { it > 0 } ?: return false
    return Nutrient.PROTEIN.shown(totals.proteinMg ?: return false) >= Nutrient.PROTEIN.shown(wanted)
}

/** Needs the whole day: with a part of it missing, nobody knows the total. */
internal fun FoodDay.isNearCalories(target: Nutrients): Boolean {
    if (status != DayStatus.LOGGED || Nutrient.ENERGY in unknown) return false
    val wanted = target.energyCal?.takeIf { it > 0 } ?: return false
    val off = (Nutrient.ENERGY.shown(totals.energyCal ?: return false) - Nutrient.ENERGY.shown(wanted)).abs()
    return off * BigDecimal.TEN <= Nutrient.ENERGY.shown(wanted)
}

/** The version on [day]. Days from before the habit was made, ticked later, go by its first one. */
internal fun List<Habit>.on(day: LocalDate): Habit = lastOrNull { it.effectiveFrom <= day } ?: first()

/**
 * What to judge an amount counted on [day] by. On the day a goal was dropped, that is the goal it had: having done
 * enough must not come undone.
 */
private fun List<Habit>.goalFor(day: LocalDate): HabitGoal? = on(day).goal ?: lastOrNull { it.effectiveFrom <= day && it.goal != null }?.goal

/** All [versions] of one habit, oldest first. [canTick] is false on days when an automatic one has nothing to go by. */
private class Timeline(private val versions: List<Habit>, private val pauses: List<LifePause>, private val canTick: (AutoTick?, LocalDate) -> Boolean = { _, _ -> true }) {
    val since: LocalDate = versions.first().effectiveFrom

    private fun rests(day: LocalDate) = versions.on(day).paused || pauses.cover(day)

    private fun expects(day: LocalDate) = day >= since && !rests(day) && canTick(versions.on(day).auto, day)

    /** Planned for this very day. */
    fun isPlanned(day: LocalDate): Boolean = expects(day) && versions.on(day).weekdays?.contains(day.dayOfWeek) == true

    /** Planned for this day, or for any days of its week. */
    fun counts(day: LocalDate): Boolean = isPlanned(day) || expects(day) && versions.on(day).timesAWeek != null

    /** The day the strength score starts from. Paused days don't use up its reach, so a long pause can't wear it down. */
    fun strengthFrom(today: LocalDate): LocalDate {
        var day = today
        var left = STRENGTH_DAYS - 1
        while (left > 0) {
            day = day.minusDays(1)
            if (day < since || !rests(day)) left--
        }
        return day
    }

    /**
     * From 0 to 1. Each time it is done closes part of the gap to 1, and each planned time that is missed takes the
     * same part off. So one miss costs a little, never everything, and extra times always help. The part is larger
     * for a habit that comes up less often, because otherwise a weekly one would take years to build.
     *
     * Today only counts once it is done. A "times a week" habit is short only when its week is over.
     */
    fun strength(done: Set<LocalDate>, today: LocalDate, weekStartsOn: WeekStart): Double {
        var strength = 0.0
        val start = maxOf(strengthFrom(today), minOf(since, done.minOrNull() ?: since))
        for (day in start.daysThrough(today)) {
            val keep = 0.5.pow(1 / (HALFWAY_TIMES * sqrt(versions.on(day).perWeek / 7.0)))
            if (day in done) strength = strength * keep + 1 - keep
            if (day == today) break
            if (day !in done && isPlanned(day)) strength *= keep
            if (day.plusDays(1).dayOfWeek == weekStartsOn.day) strength *= keep.pow(shortInWeek(day, done, start))
        }
        return strength
    }

    /** How many times were left undone in the week that ends on [last]. Weeks with a change or a pause in them are let go. */
    private fun shortInWeek(last: LocalDate, done: Set<LocalDate>, start: LocalDate): Int {
        val days = last.minusDays(6).daysThrough(last)
        if (days.first() < start) return 0
        val times = days.map { day -> versions.on(day).timesAWeek.takeIf { expects(day) } ?: return 0 }
        return maxOf(0, times.min() - days.count { it in done })
    }
}
