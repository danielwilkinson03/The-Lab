package com.thelab.core.data

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * Questions about habits that more than one place asks: the Habits tab, Today, and later the widget, reminders, the
 * weekly review and Claude. docs/HABITS.md has the rules in words.
 */

/** Days further back can't move the strength score by a whole percent, so they aren't read for it. */
private const val STRENGTH_DAYS = 400L

/** After this many times in a row, a daily habit is halfway from where it was to 100%. */
private const val HALFWAY_TIMES = 13.0

/** A habit as it stands [today]. */
data class HabitNow(
    /** The version that applies today. */
    val habit: Habit,
    /** The day it was made. */
    val since: LocalDate,
    val today: LocalDate,
    /** The days it was done, by the owner or by itself. See [Reader.habits] for how far back they go. */
    val done: Set<LocalDate>,
    /** Planned for that very day, and it didn't happen. Days of a "times a week" habit are never in here. */
    val missed: Set<LocalDate>,
    val doneThisWeek: Int,
    /** From 0 to 100. */
    val strength: Int,
    /** True when it waits for a target the owner hasn't set, so it can't tick itself yet. */
    val needsTarget: Boolean,
) {
    val isDoneToday get() = today in done

    /** Belongs on today's list. A habit that was done stays on it, so that nothing jumps away when ticked. */
    val isForToday: Boolean
        get() = !habit.paused && (isDoneToday || habit.weekdays?.contains(today.dayOfWeek) ?: (doneThisWeek < habit.perWeek))
}

/** Every habit in the order they were made, paused ones included. The days go back a little over a year. */
fun Reader.habits(today: LocalDate): List<HabitNow> {
    val versions = all(HABIT).map { it.data }.filter { it.effectiveFrom <= today }.groupBy { it.habitId }
    if (versions.isEmpty()) return emptyList()
    return habitsNow(versions.values, today.minusDays(STRENGTH_DAYS - 1), today)
}

/** One habit with its whole history, or `null` when it doesn't exist. */
fun Reader.habit(habitId: String, today: LocalDate): HabitNow? {
    val versions = all(HABIT).map { it.data }.filter { it.effectiveFrom <= today && it.habitId == habitId }
    if (versions.isEmpty()) return null
    val firstCheck = all(HABIT_CHECK).firstOrNull { it.data.habitId == habitId }?.data?.day
    return habitsNow(listOf(versions), minOf(versions.first().effectiveFrom, firstCheck ?: today), today).single()
}

/** Ticks a habit for a day, or takes the tick away. Setting what is already so changes nothing. */
fun Editor.setHabitDone(habitId: String, day: LocalDate, done: Boolean) {
    if (done) set(HABIT_CHECK, "$habitId-$day", HabitCheck(day, habitId)) else clear(HABIT_CHECK, "$habitId-$day")
}

/** Adds [habit], or a new version of it from its `effective_from` on when something about it changed. */
fun Editor.saveHabit(habit: Habit) {
    val old = all(HABIT).lastOrNull { it.data.habitId == habit.habitId }?.data
    // The phone's date can have been ahead before. An earlier version would never apply.
    val new = if (old == null) habit else habit.copy(effectiveFrom = maxOf(habit.effectiveFrom, old.effectiveFrom))
    if (new != old?.copy(effectiveFrom = new.effectiveFrom)) addVersion(HABIT, new)
}

private fun Reader.habitsNow(all: Collection<List<Habit>>, from: LocalDate, today: LocalDate): List<HabitNow> {
    val weekStartsOn = preferences().weekStartsOn
    val checks = between(HABIT_CHECK, from, today).groupBy({ it.data.habitId }, { it.data.day })
    val automatic = automaticDays(all.flatten(), from, today)
    val targets = inForce(TARGETS, today)?.data?.everyDay
    return all.map { versions ->
        val timeline = Timeline(versions)
        val now = versions.last()
        val byItself = automatic.filter { (day, rules) -> day >= timeline.since && timeline.on(day).auto in rules }.keys
        val done = checks[now.habitId].orEmpty().toSet() + byItself
        val week = today.weekStart(weekStartsOn)
        HabitNow(
            habit = now,
            since = timeline.since,
            today = today,
            done = done,
            missed = maxOf(from, timeline.since).daysThrough(today.minusDays(1)).filter { it !in done && timeline.isPlanned(it) }.toSet(),
            doneThisWeek = done.count { it >= week },
            strength = (timeline.strength(done, maxOf(from, today.minusDays(STRENGTH_DAYS - 1)), today, weekStartsOn) * 100).roundToInt(),
            needsTarget = when (now.auto) {
                AutoTick.PROTEIN -> targets?.proteinMg == null
                AutoTick.CALORIES -> targets?.energyCal == null
                else -> false
            },
        )
    }
}

/** What each day had that can tick a habit. Reads only what one of the [habits] asks for. */
private fun Reader.automaticDays(habits: List<Habit>, from: LocalDate, today: LocalDate): Map<LocalDate, Set<AutoTick>> {
    val rules = habits.mapNotNull { it.auto }.toSet()
    if (rules.isEmpty()) return emptyMap()
    val start = maxOf(from, habits.filter { it.auto != null }.minOf { it.effectiveFrom })
    val found = mutableMapOf<LocalDate, MutableSet<AutoTick>>()
    fun tick(day: LocalDate, rule: AutoTick) = found.getOrPut(day, ::mutableSetOf).add(rule)

    val hasTargets = AutoTick.PROTEIN in rules || AutoTick.CALORIES in rules
    val trained = if (hasTargets || AutoTick.WORKOUT in rules) trainedDays(start, today) else emptySet()
    trained.forEach { tick(it, AutoTick.WORKOUT) }
    if (AutoTick.WEIGH_IN in rules) between(WEIGH_IN, start, today).forEach { tick(it.data.day, AutoTick.WEIGH_IN) }
    if (hasTargets || AutoTick.FOOD_LOGGED in rules) {
        val targets = all(TARGETS).map { it.data }
        for (food in foodDays(start, today)) {
            if (food.status == DayStatus.LOGGED || food.status == DayStatus.FASTED) tick(food.day, AutoTick.FOOD_LOGGED)
            val target = targets.lastOrNull { it.effectiveFrom <= food.day }?.forDay(food.day in trained) ?: continue
            if (food.reachedProtein(target)) tick(food.day, AutoTick.PROTEIN)
            if (food.isNearCalories(target)) tick(food.day, AutoTick.CALORIES)
        }
    }
    return found
}

private fun Reader.trainedDays(from: LocalDate, to: LocalDate): Set<LocalDate> =
    between(WORKOUT, from, to).map { it.data }.filter { it.endedAt != null && it.doneSets.isNotEmpty() }.map { it.day }.toSet()

private fun Targets.forDay(trained: Boolean): Nutrients = (if (trained) trainingDay else restDay) ?: everyDay

/** Compares what the screens show, so that "175.0 / 175.0 g" is never short by a crumb. Enough is enough on a partial day too. */
private fun FoodDay.reachedProtein(target: Nutrients): Boolean {
    val wanted = target.proteinMg?.takeIf { it > 0 } ?: return false
    return Nutrient.PROTEIN.shown(totals.proteinMg ?: return false) >= Nutrient.PROTEIN.shown(wanted)
}

/** Needs the whole day: with a part of it missing, nobody knows the total. */
private fun FoodDay.isNearCalories(target: Nutrients): Boolean {
    if (status != DayStatus.LOGGED || Nutrient.ENERGY in unknown) return false
    val wanted = target.energyCal?.takeIf { it > 0 } ?: return false
    val off = (Nutrient.ENERGY.shown(totals.energyCal ?: return false) - Nutrient.ENERGY.shown(wanted)).abs()
    return off * BigDecimal.TEN <= Nutrient.ENERGY.shown(wanted)
}

/** All [versions] of one habit, oldest first. */
private class Timeline(private val versions: List<Habit>) {
    val since: LocalDate = versions.first().effectiveFrom

    /** Days from before the habit was made, ticked later, go by its first version. */
    fun on(day: LocalDate): Habit = versions.lastOrNull { it.effectiveFrom <= day } ?: versions.first()

    /** Planned for this very day. */
    fun isPlanned(day: LocalDate): Boolean = day >= since && on(day).let { !it.paused && it.weekdays?.contains(day.dayOfWeek) == true }

    /**
     * From 0 to 1. Each time it is done closes part of the gap to 1, and each planned time that is missed takes the
     * same part off. So one miss costs a little, never everything, and extra times always help. The part is larger
     * for a habit that comes up less often, because otherwise a weekly one would take years to build.
     *
     * Today only counts once it is done. A "times a week" habit is short only when its week is over.
     */
    fun strength(done: Set<LocalDate>, from: LocalDate, today: LocalDate, weekStartsOn: WeekStart): Double {
        var strength = 0.0
        val start = maxOf(from, minOf(since, done.minOrNull() ?: since))
        for (day in start.daysThrough(today)) {
            val habit = on(day)
            val keep = 0.5.pow(1 / (HALFWAY_TIMES * sqrt(habit.perWeek / 7.0)))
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
        if (days.first() < maxOf(start, since)) return 0
        val times = days.map { day -> on(day).let { habit -> habit.timesAWeek.takeIf { !habit.paused } ?: return 0 } }
        return maxOf(0, times.min() - days.count { it in done })
    }
}
