package com.thelab.core.data

import java.time.LocalDate

/*
 * Which days something was done, for the calendars in the Habits tab. Nothing here is saved: it is worked out from what
 * was logged. docs/HABITS.md has the rules in words.
 */

/** What a calendar shows on a day. A day without one is blank. */
enum class DayMark {
    DONE,
    /** Food that isn't all of it, or a part of a habit's amount. */
    PART,
    /** Only for a habit that was planned for that very day. */
    MISSED,
}

/** Days or weeks in a row. The [current] one lives on until today, or this week, is over. */
data class Streak(val current: Int, val longest: Int, val inWeeks: Boolean)

data class DayCalendar(
    val today: LocalDate,
    val marks: Map<LocalDate, DayMark>,
    val streak: Streak,
    /** The latest record of each day, to open it. Empty for habits. */
    val ids: Map<LocalDate, String> = emptyMap(),
) {
    /** The first day with anything done, or `null` when there is none. */
    val since: LocalDate? = marks.filterValues { it != DayMark.MISSED }.keys.minOrNull()

    val total: Int get() = marks.values.count { it == DayMark.DONE }

    /** The days done from [from] through [to]. */
    fun done(from: LocalDate, to: LocalDate): Int = marks.count { (day, mark) -> mark == DayMark.DONE && day in from..to }

    /** How many days from [from] through [to] could have been done: none from before the first one or after today. */
    fun possible(from: LocalDate, to: LocalDate): Int {
        val first = maxOf(from, since ?: return 0)
        return maxOf(0, minOf(to, today).toEpochDay() - first.toEpochDay() + 1).toInt()
    }
}

/** Days with food logged. A fasted day counts, as everywhere else. */
fun Reader.foodCalendar(today: LocalDate): DayCalendar {
    val eaten = daysWith(FOOD_ENTRY, today)
    val status = all(NUTRITION_DAY).associate { it.data.day to it.data.status }
    val fasted = status.filter { (day, it) -> it == NutritionDay.Status.FASTED && day <= today }.keys
    val marks = eaten.keys.associateWith { if (status[it] == NutritionDay.Status.PARTIAL) DayMark.PART else DayMark.DONE } + (fasted - eaten.keys).associateWith { DayMark.DONE }
    return daily(marks, today, lifePauses(), eaten)
}

fun Reader.weighInCalendar(today: LocalDate): DayCalendar {
    val days = daysWith(WEIGH_IN, today)
    return daily(days.mapValues { DayMark.DONE }, today, lifePauses(), days)
}

/** Days with a finished workout in which at least one set was done. Nobody trains every day, so its streak is in weeks. */
fun Reader.workoutCalendar(today: LocalDate): DayCalendar {
    val days = daysWith(WORKOUT, today, with = "\"done_at\":\"", without = "\"ended_at\":null")
    val pauses = lifePauses()
    val streak = weeksInARow(days.keys, today, preferences().weekStartsOn) { week ->
        when {
            week.any { it in days } -> true
            week.any(pauses::cover) -> null
            else -> false
        }
    }
    return DayCalendar(today, days.mapValues { DayMark.DONE }, streak, days)
}

/**
 * A habit for a number of times a week has a streak of weeks, and any other one of days. A day it wasn't planned for
 * never ends a streak, and doing it anyway adds to it.
 */
fun HabitNow.calendar(weekStartsOn: WeekStart): DayCalendar {
    val done = done.filter { it <= today }.toSet()
    val marks = missed.associateWith { DayMark.MISSED } +
        amounts.filterValues { it > 0 }.keys.filter { it <= today && goalOn(it) != null }.associateWith { DayMark.PART } +
        done.associateWith { DayMark.DONE }
    if (habit.timesAWeek == null) return DayCalendar(today, marks, daysInARow(done, today) { it in missed })
    val since = versions.first().effectiveFrom
    val streak = weeksInARow(done, today, weekStartsOn) { week ->
        val times = versions.on(week.last()).timesAWeek
        when {
            if (times != null) week.count { it in done } >= times else week.any { it in done } && week.none { it in missed } -> true
            week.any { it < since || versions.on(it).paused || pauses.cover(it) || versions.on(it).timesAWeek != times } -> null
            times == null -> if (week.any { it in missed }) false else null
            else -> false
        }
    }
    return DayCalendar(today, marks, streak)
}

/** For something that belongs to every day. A day with a part of it, or on hold, neither adds to a streak nor ends one. */
private fun daily(marks: Map<LocalDate, DayMark>, today: LocalDate, pauses: List<LifePause>, ids: Map<LocalDate, String>): DayCalendar {
    val done = marks.filterValues { it == DayMark.DONE }.keys
    return DayCalendar(today, marks, daysInARow(done, today) { it !in marks && !pauses.cover(it) }, ids)
}

private fun daysInARow(done: Set<LocalDate>, today: LocalDate, ends: (LocalDate) -> Boolean): Streak {
    val first = done.minOrNull() ?: return Streak(0, 0, inWeeks = false)
    return inARow(first.daysThrough(today).map { day -> if (day in done) true else if (day != today && ends(day)) false else null }, inWeeks = false)
}

/** [counts] says whether a week adds to the streak. `false` ends it, and `null` does neither. */
private fun weeksInARow(done: Set<LocalDate>, today: LocalDate, startsOn: WeekStart, counts: (List<LocalDate>) -> Boolean?): Streak {
    val first = done.minOrNull() ?: return Streak(0, 0, inWeeks = true)
    val thisWeek = today.weekStart(startsOn)
    val weeks = generateSequence(first.weekStart(startsOn)) { it.plusWeeks(1) }.takeWhile { it <= thisWeek }
    return inARow(weeks.map { week -> counts(week.daysThrough(week.plusDays(6))).takeIf { it == true || week != thisWeek } }.toList(), inWeeks = true)
}

private fun inARow(steps: List<Boolean?>, inWeeks: Boolean): Streak {
    var current = 0
    var longest = 0
    for (step in steps) {
        if (step == true) longest = maxOf(longest, ++current) else if (step == false) current = 0
    }
    return Streak(current, longest, inWeeks)
}
