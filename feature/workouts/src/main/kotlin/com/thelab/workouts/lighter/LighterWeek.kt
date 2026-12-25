package com.thelab.workouts.lighter

import android.content.Context
import com.thelab.core.data.LiftCheck
import com.thelab.core.data.LighterWeek
import com.thelab.core.data.Reader
import com.thelab.core.data.SetType
import com.thelab.core.data.StuckLift
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.checkLifts
import com.thelab.core.data.lighterWeek
import com.thelab.core.data.preferences
import com.thelab.core.data.trainedOn
import com.thelab.core.data.weekStart
import com.thelab.core.ui.asName
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.core.ui.text
import com.thelab.workouts.session.text
import java.time.LocalDate

/**
 * Half of the working sets, rounded up: the first ones, with all warm-ups. Drop sets and rest-pauses are left out,
 * because they are there to make a set harder.
 */
internal fun <T> List<T>.half(type: (T) -> SetType): List<T> {
    val keep = (count { type(it) == SetType.WORKING } + 1) / 2
    var kept = 0
    return filter {
        when (type(it)) {
            SetType.WARM_UP -> true
            SetType.WORKING -> kept++ < keep
            SetType.DROP, SetType.REST_PAUSE -> false
        }
    }
}

/**
 * What the card and the page show.
 *
 * @property week the one going on or planned.
 * @property nextWeek the first day of the next calendar week.
 * @property soonest today, or tomorrow once something was logged today.
 */
internal data class LighterNews(val week: LighterWeek?, val check: LiftCheck, val nextWeek: LocalDate, val soonest: LocalDate, val unit: WeightUnit)

internal fun Reader.lighterNews(today: LocalDate): LighterNews {
    val week = lighterWeek(today)?.data
    val (unit, startsOn) = preferences()
    return LighterNews(
        week = week,
        check = if (week == null) checkLifts(today) else LiftCheck(emptyList(), 0),
        nextWeek = today.weekStart(startsOn).plusWeeks(1),
        soonest = if (trainedOn(today)) today.plusDays(1) else today,
        unit = unit,
    )
}

/** Remembers a "Not now". It is only about what is on screen, so it isn't part of the saved data. */
internal class NotNow(context: Context) {
    private val saved = context.applicationContext.getSharedPreferences("lighter_week", Context.MODE_PRIVATE)

    fun say(today: LocalDate) = saved.edit().putLong(QUIET_UNTIL, today.plusDays(QUIET_DAYS).toEpochDay()).apply()

    /** A date far ahead can only come from a clock that was wrong. */
    fun isQuiet(today: LocalDate) = saved.getLong(QUIET_UNTIL, 0) - today.toEpochDay() in 1..QUIET_DAYS

    private companion object {
        const val QUIET_UNTIL = "quiet_until"
        const val QUIET_DAYS = 14L
    }
}

/** Such as "Bench press, Squat and Cable row", or with "2 more" at the end of a long list. */
internal fun List<StuckLift>.names(): String {
    val names = map { it.name }.let { if (it.size > 4) it.take(3) + "${it.size - 3} more" else it }
    return if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()
}

internal fun StuckLift.trendText() = if (dropped) "Down over $workouts workouts" else "No better in $workouts workouts"

/** Such as "80 kg × 8, 8, 7". The weight is only repeated when it changes. */
internal fun List<WorkoutSet>.text(tracking: Tracking, unit: WeightUnit): String = mapIndexed { i, set ->
    if (i > 0 && set.weightG == this[i - 1].weightG) "${set.reps}" else set.text(tracking, unit)
}.joinToString(", ")

internal fun LighterWeek.text(today: LocalDate) =
    if (today < day) "Starts ${day.text(today)}, through ${lastDay.text(today)}." else if (lastDay == today) "Today is the last day." else "Through ${lastDay.text(today)}."

internal const val WHAT_CHANGES =
    "Each exercise has half its sets, at your usual weight and with reps to spare. Drop sets are left out."
internal const val WHAT_STAYS =
    "Your program stays as you wrote it. After the week it goes on where it left off, and next weights are worked out from before it."

/** The page for Claude, or `null` when there is nothing on it. */
internal fun LighterNews.forClaude(today: LocalDate): String? {
    if (week != null) return askClaudeText("I have a lighter week from ${week.day.inFull()} through ${week.lastDay.inFull()}.", WHAT_CHANGES)
    if (check.stuck.isEmpty()) return null
    return askClaudeText(
        "Should I take a lighter week? As of ${today.inFull()}, ${check.countText()}:",
        *check.stuck.map {
            "- ${it.name.asName(100)}: ${it.trendText().replaceFirstChar(Char::lowercase)}, " +
                "from ${it.before.text(it.tracking, unit)} on ${it.beforeOn.inFull()} to ${it.now.text(it.tracking, unit)} on ${it.nowOn.inFull()}"
        }.toTypedArray(),
    )
}

/** Such as "3 of 5 lifts are stuck". */
internal fun LiftCheck.countText() = "${stuck.size} of ${if (compared == 1) "1 lift" else "$compared lifts"} ${if (stuck.size == 1) "is" else "are"} stuck"
