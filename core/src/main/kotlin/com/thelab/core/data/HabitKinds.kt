package com.thelab.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * What the app saves for habits. docs/HABITS.md explains the rules, and docs/SAVED_DATA.md has the steps for changing
 * a class here. The strength score is never saved: [Reader.habits] works it out.
 */

/** Versions of every habit. [Reader.habits] picks the current one of each. */
val HABIT = VersionedKind("habit", Habit.serializer(), Habit::check)

/** Saved with [setHabitDone]. A day without one wasn't ticked by the owner. */
val HABIT_CHECK = KeyedKind("habit_check", HabitCheck.serializer(), HabitCheck::check)

/**
 * How much of a habit with a [HabitGoal] was done on a day. Saved with [setHabitAmount] or [addToHabit], under the same
 * ids as [HABIT_CHECK]. A day without one has nothing counted.
 */
val HABIT_COUNT = KeyedKind("habit_count", HabitCount.serializer(), HabitCount::check)

/** When to remind the owner of a habit, saved under the habit's id with [setHabitReminder]. Not part of its history, so it has no versions. */
val HABIT_REMINDER = KeyedKind("habit_reminder", HabitReminder.serializer(), HabitReminder::check)

/** A change adds a version with the same [habitId], so past days keep the schedule they had. */
@Serializable
data class Habit(
    @SerialName("effective_from") val effectiveFrom: Day,
    @SerialName("habit_id") val habitId: String,
    val name: String,
    /** The days it is planned for, all seven for every day. `null` when [timesAWeek] is set. */
    val weekdays: List<Weekday>?,
    /** For a habit that can be done on any day. `null` when [weekdays] is set. */
    @SerialName("times_a_week") val timesAWeek: Int?,
    /** What ticks it. `null` when the owner does. */
    val auto: AutoTick? = null,
    /** Nothing is planned until a later version goes on. Its history stays. */
    val paused: Boolean = false,
    /** How much makes a day done. `null` when one tick does. Only for a habit the owner ticks. */
    val goal: HabitGoal? = null,
) {
    /** How often it is planned in a full week. */
    val perWeek: Int get() = timesAWeek ?: weekdays!!.size

    internal fun check() {
        checkDay(effectiveFrom)
        checkId(habitId)
        checkName(name)
        require((weekdays == null) != (timesAWeek == null)) { "a habit has weekdays or a number of times a week" }
        require(weekdays == null || weekdays.isNotEmpty() && weekdays.distinct() == weekdays) { "weekdays are missing or listed twice" }
        require(timesAWeek == null || timesAWeek in 1..7) { "times a week is out of range" }
        require(goal == null || auto == null) { "a habit that ticks itself has nothing to count" }
        goal?.check()
    }
}

/** Such as 8 glasses a day. */
@Serializable
data class HabitGoal(
    /** What makes a day done. */
    val amount: Int,
    /** Such as "glasses", or `null` for a bare number. */
    val unit: String?,
    /** What one tap adds. */
    val step: Int = 1,
) {
    internal fun check() {
        require(amount in 1..MOST) { "the daily amount is out of range" }
        require(step in 1..MOST) { "the step is out of range" }
        unit?.let(::checkName)
    }

    companion object {
        /** For [amount] and [step]. */
        const val MOST = 99_999
    }
}

/** Things the app already knows, which can tick a habit. */
@Serializable
enum class AutoTick {
    /** At least the day's protein target. */
    @SerialName("protein") PROTEIN,
    /** Within 10% of the day's calorie target, above or below. */
    @SerialName("calories") CALORIES,
    /** Something was logged, or the day is marked as fasted. Not on a day marked partial. */
    @SerialName("food_logged") FOOD_LOGGED,
    @SerialName("weigh_in") WEIGH_IN,
    /** A finished workout with at least one set done. */
    @SerialName("workout") WORKOUT,
}

/** The owner ticked this habit on this day. */
@Serializable
data class HabitCheck(val day: Day, @SerialName("habit_id") val habitId: String) {
    internal fun check() {
        checkDay(day)
        checkId(habitId)
    }
}

/** Never zero: a day with nothing has no record. */
@Serializable
data class HabitCount(val day: Day, @SerialName("habit_id") val habitId: String, val amount: Int) {
    internal fun check() {
        checkDay(day)
        checkId(habitId)
        require(amount in 1..MOST_A_DAY) { "the amount is out of range" }
    }

    internal companion object {
        const val MOST_A_DAY = 999_999
    }
}

/** On each day the habit is on the list and not done by [time]. */
@Serializable
data class HabitReminder(@SerialName("habit_id") val habitId: String, val time: ClockTime) {
    internal fun check() = checkId(habitId)
}
