package com.thelab.app

import com.thelab.core.data.Factor
import com.thelab.core.data.LEAST_EACH_SIDE
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Outcome
import com.thelab.core.data.OutcomePatterns
import com.thelab.core.data.Pattern
import com.thelab.core.data.Times
import com.thelab.core.ui.asName
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/* What works for me in words, for the page, the card on Today and Claude alike. */

internal val Outcome.title get() = when (this) {
    Outcome.LIFTING -> "Better workouts"
    Outcome.EATING -> "Days on your calorie target"
}

/** What went well, next to the number of times it did. */
internal val Outcome.good get() = when (this) {
    Outcome.LIFTING -> "better than usual"
    Outcome.EATING -> "on target"
}

/** What it takes for a workout or day to be compared at all. */
private val Outcome.basis get() = when (this) {
    Outcome.LIFTING -> "A workout counts once its lifts were done both before and after it. That's how the app knows what was usual at the time."
    Outcome.EATING -> "A day counts when you had a calorie target and logged everything. On target is within 10%."
}

private fun Outcome.times(count: Int) = when (this) {
    Outcome.LIFTING -> if (count == 1) "1 workout" else "$count workouts"
    Outcome.EATING -> if (count == 1) "1 day" else "$count days"
}

/** The better side of a pattern, such as "After 300 g+ of carbs the day before". */
internal val Pattern.title get() = factor.side(with)

private fun Factor.side(with: Boolean): String = when (this) {
    is Factor.DayBefore -> atLeast.let { least ->
        val amount = least?.let { nutrient.amount(it) }.orEmpty()
        val of = if (nutrient == Nutrient.ENERGY) "" else " of ${nutrient.name.lowercase()}"
        if (with) "After $amount or more$of the day before" else "After less than $amount$of the day before"
    }
    Factor.AfterRest -> if (with) "After a rest day" else "The day after another workout"
    is Factor.StartedFrom -> from?.let { CLOCK.format(it) }.orEmpty().let { if (with) "Starting at $it or later" else "Starting before $it" }
    is Factor.Slept -> atLeast.let { least -> if (with) "After sleep you gave ${least ?: 0} or more of 5" else "After sleep you gave ${(least ?: 1) - 1} or less of 5" }
    is Factor.HabitBefore -> "${if (with) "With" else "Without"} \"$name\" done the day before"
    Factor.WorkoutDay -> if (with) "On days with a workout" else "On days without a workout"
    Factor.Weekend -> if (with) "On weekends" else "On weekdays"
    Factor.WeighedIn -> if (with) "On days you weigh in" else "On days without a weigh-in"
}

/** What was looked at, whichever way it goes. */
internal val Factor.topic: String get() = when (this) {
    is Factor.DayBefore -> "${if (nutrient == Nutrient.ENERGY) "calories" else nutrient.name.lowercase()} the day before"
    Factor.AfterRest -> "a rest day before"
    is Factor.StartedFrom -> "time of day"
    is Factor.Slept -> "sleep"
    is Factor.HabitBefore -> "\"$name\" the day before"
    Factor.WorkoutDay -> "workout days"
    Factor.Weekend -> "weekends"
    Factor.WeighedIn -> "weighing in"
}

private fun Nutrient.amount(saved: Long) = "%,d %s".format(Locale.US, saved / 1000, if (this == Nutrient.ENERGY) "kcal" else "g")

private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

/** Such as "17 of 22 workouts". */
internal fun Outcome.text(times: Times) = "${times.good} of ${times(times.of)}"

/** How large the difference is. */
internal fun Pattern.size(outcome: Outcome): String = when (outcome) {
    Outcome.LIFTING -> "Your lifts were about ${BigDecimal(difference * 100).setScale(1, RoundingMode.HALF_UP)}% stronger on average."
    Outcome.EATING -> "That's ${Math.round(100.0 * better.good / better.of)}% of days next to ${Math.round(100.0 * other.good / other.of)}%."
}

internal val Pattern.sureness get() = if (isSure) "Holds up well" else "Early, keep logging"

internal val Pattern.doubt get() = if (isSure) "Chance alone would rarely do this." else "This could still be chance."

/** The warning about another pattern that is there at the same times. */
internal val Pattern.overlap get() = goesWith?.let { "Often at the same times as \"${it.title}\", so it may be only one of the two." }

/** What the page says when an outcome has no patterns to show. */
internal fun OutcomePatterns.nothing(outcome: Outcome): String? = when {
    found.isNotEmpty() -> null
    unclear.isEmpty() -> "Too early to tell. ${outcome.times(compared).replaceFirstChar(Char::uppercase)} can be compared so far, and it takes at least ${2 * LEAST_EACH_SIDE}. A couple of months of logging works best."
    else -> "Nothing stands out in ${outcome.times(compared)}. That's an answer too: none of this seems to make a big difference for you."
}

internal val OutcomePatterns.unclearText get() = unclear.ifEmpty { null }?.let { "No clear difference: ${it.list()}." }

internal val OutcomePatterns.waitingText get() = waiting.ifEmpty { null }?.let { "Not enough to compare yet: ${it.list()}." }

private fun List<Factor>.list() = joinToString(", ") { it.topic }

internal val HOW_IT_WORKS = listOf(
    "It looks at the last half year. ${Outcome.LIFTING.basis}",
    Outcome.EATING.basis,
    "Each comparison needs at least $LEAST_EACH_SIDE on both sides. The more things are compared, the stricter it gets, because chance always finds something.",
    "A pattern doesn't prove a cause. To be sure, try it on purpose for a few weeks.",
)

/** The one line on Today. */
internal fun Map<Outcome, OutcomePatterns>.highlight(): String {
    val best = entries.flatMap { (outcome, patterns) -> patterns.found.map { outcome to it } }.sortedByDescending { it.second.isSure }.firstOrNull()
    if (best != null) return best.let { (outcome, pattern) -> "${pattern.title}: ${outcome.good} in ${outcome.text(pattern.better)}. How sure: ${pattern.sureness.replaceFirstChar(Char::lowercase)}." }
    return if (values.all { it.unclear.isEmpty() }) "Looks for patterns in your logging. It needs a couple of months." else "Nothing stands out so far."
}

/** The page for Claude, or `null` while nothing could be compared. */
internal fun askAbout(patterns: Map<Outcome, OutcomePatterns>, today: LocalDate): String? {
    if (patterns.values.all { it.found.isEmpty() && it.unclear.isEmpty() }) return null
    val lines = mutableListOf("Patterns in the half year up to ${today.inFull()}. The app wrote this, so \"you\" is me.")
    for ((outcome, found) in patterns) {
        lines += ""
        lines += "${outcome.title}:"
        val clean = found.cleaned()
        clean.found.forEach { pattern ->
            lines += "- " + listOfNotNull(
                "${pattern.title}: ${outcome.good} in ${outcome.text(pattern.better)}, otherwise ${outcome.text(pattern.other)}.",
                pattern.size(outcome), "How sure: ${pattern.sureness.replaceFirstChar(Char::lowercase)}.", pattern.doubt, pattern.overlap,
            ).joinToString(" ")
        }
        lines += listOfNotNull(clean.nothing(outcome), clean.unclearText, clean.waitingText).map { "- $it" }
    }
    lines += ""
    lines += "How it works:"
    lines += HOW_IT_WORKS.map { "- $it" }
    return askClaudeText(*lines.toTypedArray())
}

/** Habit names are typed, so they get the same cleaning as everywhere else Claude reads them. */
private fun OutcomePatterns.cleaned() = copy(found = found.map { it.cleaned() }, unclear = unclear.map { it.cleaned() }, waiting = waiting.map { it.cleaned() })

private fun Pattern.cleaned(): Pattern = copy(factor = factor.cleaned(), goesWith = goesWith?.cleaned())

private fun Factor.cleaned() = if (this is Factor.HabitBefore) copy(name = name.asName(100)) else this
