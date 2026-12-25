package com.thelab.core.data

import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

/*
 * When habits are really done, and what that says about their reminders. Nothing is saved for this: a record already
 * knows when it was saved. docs/HABITS.md has the rules in words.
 */

val REMINDER_TIMES = Automation(
    "reminder-times", "Reminder times",
    "Moves a habit's reminder toward the time you really do the habit, once there is a clear pattern.",
)

/** How far back to look, in days and in times done. */
private const val DAYS_BACK = 60L
private const val LOOK_AT = 10

/** Fewer times than this could be chance. */
private const val ENOUGH = 5

/** A time is usual when this share of the times is within [NEAR] minutes of it. */
private const val MOST = 0.7
private const val NEAR = 45

/** A reminder this many minutes from the usual time is fine. After it, there has to be time to act on it. */
private const val TOO_LATE = 15
private const val TOO_EARLY = 30

private const val STEP = 5
private const val LAST_OF_DAY = 23 * 60 + 55

/** A better time for the reminder of a habit: the habit was done around [to] on [near] of the last [of] times. */
data class ReminderMove(val now: HabitNow, val from: LocalTime, val to: LocalTime, val near: Int, val of: Int) {
    /** False when moving it at [clock] would skip today's reminder, or remind twice. */
    fun leavesTodayAlone(clock: LocalTime) = now.isDoneToday || !now.isForToday || (from > clock) == (to > clock)
}

/**
 * The reminders that should come at another time. Empty when the owner switched [REMINDER_TIMES] off, and during a
 * [LifePause].
 *
 * Only days since the reminder got the time it has now count, so what the owner set or put back stays until there is a
 * new pattern. [zoneSince] is the day the phone came to [zone]: earlier ticks would be read by the wrong clock.
 */
fun Reader.reminderMoves(today: LocalDate, zone: ZoneId, zoneSince: LocalDate? = null): List<ReminderMove> {
    if (modeOf(REMINDER_TIMES) == AutoMode.OFF || lifePause() != null) return emptyList()
    val reminders = raw("kind = ? AND json IS NOT NULL", arrayOf(HABIT_REMINDER.name), "id").associateBy { it.id }
    if (reminders.isEmpty()) return emptyList()
    val changes by lazy { automaticChanges(today, 200, REMINDER_TIMES).flatMap { change -> change.data.touched.map { it to (change.data.undoneAt != null) } } }
    return habits(today).filterNot { it.habit.paused }.mapNotNull { now ->
        val id = now.habit.habitId
        val reminder = reminders[id] ?: return@mapNotNull null
        val from = listOfNotNull(today.minusDays(DAYS_BACK), reminder.savedOn(zone).plusDays(1), zoneSince?.plusDays(1)).max()
        val move = move(now, HABIT_REMINDER.fromJson(reminder.json!!).time, timesDone(now, from, today.minusDays(1), zone)) ?: return@mapNotNull null
        val moves = changes.filter { (touched) -> touched.id == id }
            .mapNotNull { (touched, undone) -> Moved(touched.before?.reminderTime() ?: return@mapNotNull null, touched.after?.reminderTime() ?: return@mapNotNull null, undone) }
        move.takeUnless { moves.any { it.undone && abs(it.to.minutes - move.to.minutes) <= TOO_EARLY } || moves.wouldKeepRunningLater(move) }
    }
}

private class Moved(val from: LocalTime, val to: LocalTime, val undone: Boolean)

private fun JsonObject.reminderTime(): LocalTime = HABIT_REMINDER.fromJson(toString()).time

/**
 * Someone who acts a while after each reminder would push it later and later. So after a move to a later time, the next
 * one can only be to an earlier time, until the owner sets it. The newest comes first.
 */
private fun List<Moved>.wouldKeepRunningLater(move: ReminderMove): Boolean {
    val last = firstOrNull { !it.undone } ?: return false
    return last.to == move.from && last.from < last.to && move.to > move.from
}

private fun move(now: HabitNow, reminder: LocalTime, times: Map<LocalDate, LocalTime>): ReminderMove? {
    val latest = times.toSortedMap().values.toList().takeLast(LOOK_AT).map { it.minutes }.sorted()
    if (latest.size < ENOUGH) return null
    val usual = (latest[(latest.size - 1) / 2] + latest[latest.size / 2]) / 2
    val near = latest.count { abs(it - usual) <= NEAR }
    val isFine = usual - reminder.minutes in -(TOO_LATE - 1)..TOO_EARLY
    if (isFine || near < MOST * latest.size) return null
    val to = ((usual + STEP / 2) / STEP * STEP).coerceAtMost(LAST_OF_DAY)
    return ReminderMove(now, reminder, LocalTime.of(to / 60, to % 60), near, latest.size)
}

private val LocalTime.minutes get() = hour * 60 + minute

/**
 * The time on each day the habit was done. A day that was filled in on another day has none, because nobody knows when
 * it really happened. Reaching a protein or calorie target is no moment of its own, so those habits have none at all.
 */
private fun Reader.timesDone(now: HabitNow, from: LocalDate, to: LocalDate, zone: ZoneId): Map<LocalDate, LocalTime> {
    fun <T : Any> saved(kind: Kind<T>): List<Pair<T, Instant>> =
        raw("kind = ? AND json IS NOT NULL AND day BETWEEN ? AND ?", arrayOf(kind.name, from.toString(), to.toString()), "saved_at")
            .map { kind.fromJson(it.json!!) to Instant.ofEpochMilli(it.savedAt) }

    val found = when (now.habit.auto) {
        null -> saved(HABIT_CHECK).filter { it.first.habitId == now.habit.habitId }.map { it.first.day to it.second } +
            saved(HABIT_COUNT).filter { it.first.habitId == now.habit.habitId }.map { it.first.day to it.second }
        AutoTick.WEIGH_IN -> saved(WEIGH_IN).map { it.first.day to it.second }
        AutoTick.FOOD_LOGGED -> saved(FOOD_ENTRY).map { it.first.day to it.second }
        // Its start: a reminder that comes when it is usually over is no help.
        AutoTick.WORKOUT -> return between(WORKOUT, from, to).map { it.data }
            .filter { it.day in now.done && !now.pauses.cover(it.day) && it.at.toLocalDate() == it.day }
            .mapNotNull { workout -> workout.startTime?.let { workout.day to it } }
            .groupBy({ it.first }, { it.second }).mapValues { (_, times) -> times.min() }
        AutoTick.PROTEIN, AutoTick.CALORIES -> return emptyMap()
    }
    // Days on hold are no usual days.
    return found.map { (day, at) -> day to at.atZone(zone) }
        .filter { (day, at) -> day in now.done && !now.pauses.cover(day) && at.toLocalDate() == day }
        .groupBy({ it.first }, { it.second.toLocalTime() }).mapValues { (_, times) -> times.min() }
}

private fun RawRecord.savedOn(zone: ZoneId): LocalDate = Instant.ofEpochMilli(savedAt).atZone(zone).toLocalDate()
