package com.thelab.core.data

import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

/*
 * Easing back in after time off: when the app brings it up, and how much lighter it starts. What it does to one lift is
 * in the workouts feature. docs/WORKOUTS.md has the rules in words.
 */

val EASE_BACK_IN = Automation(
    id = "ease-back-in",
    label = "Easing back in",
    description = "After two weeks or more without a workout, starts your weights lighter and builds them back up over a few workouts.",
)

/** How much lighter each step is, in percent of the usual weight. */
const val EASE_STEP_PERCENT = 5

/** Days without a workout, and how many steps lighter to start after that many. Strength holds up for a few weeks, and then fades slowly. */
private val STEPS_AFTER = listOf(112L to 6, 56L to 4, 28L to 3, 14L to 2)

/**
 * A break that is over once the owner trains again.
 *
 * @property since the day of the last workout before it.
 */
data class TimeOff(val since: LocalDate, val days: Long, val steps: Int)

/** Every time the owner came back, oldest first. Also those where they chose their usual weights. */
fun Reader.easeBacks(): List<EaseBack> = all(EASE_BACK).map { it.data }

/** The one that holds for a workout on [day]. */
fun Reader.easeBack(day: LocalDate): Record<EaseBack>? = all(EASE_BACK).lastOrNull { day in it.data }

/** The last day a set was done, also in a workout that is still open. A run or a ride doesn't keep up strength. */
private fun Reader.lastTrained(): LocalDate? {
    fun last(limit: Int) = newestWith(WORKOUT, "\"done_at\":\"", limit).firstOrNull { it.data.hasLifting }?.data?.day
    // Nearly always one of the newest few, so the rest isn't read.
    return last(10) ?: last(Int.MAX_VALUE)
}

/**
 * The break the owner is in on [today], if it is long enough to matter and they haven't said yet how to come back from
 * it. A break while still easing back in counts together with the one before.
 */
fun Reader.timeOff(today: LocalDate): TimeOff? {
    val last = lastTrained() ?: return null
    if (ChronoUnit.DAYS.between(last, today) < STEPS_AFTER.last().first) return null
    val backs = easeBacks()
    if (backs.any { it.day > last && (it.steps == 0 || it.lastDay >= today) }) return null
    if (automaticChanges(today, 1, EASE_BACK_IN).any { change -> change.data.undoneAt?.let { it.toLocalDate() > last } == true }) return null
    val since = backs.lastOrNull { last in it }?.offSince ?: last
    val days = ChronoUnit.DAYS.between(since, today)
    return TimeOff(since, days, STEPS_AFTER.first { (least, _) -> days >= least }.second)
}

/** Starts easing back in from [off]. Call it inside [doItself] or [doWhenAsked]. */
fun Editor.startEasingBack(off: TimeOff, today: LocalDate) {
    if (timeOff(today) == off) add(EASE_BACK, EaseBack(today, today.plusDays(7L * off.steps - 1), off.since, off.steps))
}

/** The same without asking, when the owner chose that. Call it right before a workout is made. */
fun Editor.easeBackByItself(now: OffsetDateTime, describe: (TimeOff) -> Pair<String, String>) {
    val today = now.toLocalDate()
    val off = timeOff(today) ?: return
    val (title, why) = describe(off)
    doItself(EASE_BACK_IN, title, why, now) { startEasingBack(off, today) }
}

/** Remembers that the owner goes on with their usual weights after this break, so that it isn't brought up again. */
fun Editor.keepUsualWeights(off: TimeOff, today: LocalDate) {
    if (timeOff(today) == off) add(EASE_BACK, EaseBack(today, today, off.since, steps = 0))
}

/** Back to the usual weights from the next set on. Days with a lighter set stay in it, because they are history. */
fun Editor.stopEasingBack(today: LocalDate) {
    val (id, _, back) = easeBack(today) ?: return
    val last = between(WORKOUT, back.day, today).filter { it.data.hasLifting }.maxOfOrNull { it.data.day }
    change(EASE_BACK, id, if (last == null) back.copy(lastDay = back.day, steps = 0) else back.copy(lastDay = last))
}

/** True once a workout was started with the lighter weights of the one with this id. */
internal fun Reader.easedSince(id: String): Boolean {
    val back = get(EASE_BACK, id)?.data ?: return false
    return between(WORKOUT, back.day, back.lastDay).any { it.data.endedAt == null || it.data.hasLifting }
}
