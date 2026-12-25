package com.thelab.workouts.goals

import com.thelab.core.data.GoalProgress
import com.thelab.core.data.LEAST_PACE_WEEKS
import com.thelab.core.data.Outlook
import com.thelab.core.data.WeightUnit
import com.thelab.core.ui.asName
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.core.ui.textWithin
import com.thelab.workouts.history.from
import com.thelab.workouts.history.valueText
import com.thelab.workouts.session.loadText
import com.thelab.workouts.session.text
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

internal fun WeightUnit.goalText(grams: Long) = loadText(grams, bodyweight = false)

/** When the goal is reached, in a few words. Never a day, because it isn't that exact. */
internal fun Outlook.shortText(today: LocalDate): String = when (this) {
    is Outlook.Lifted -> "Reached"
    Outlook.WithinReach -> "Within reach"
    is Outlook.Expected -> "About ${lengthText(ChronoUnit.DAYS.between(today, day))}"
    Outlook.OverAYear -> "Over a year"
    is Outlook.NotRising -> "Not going up"
    Outlook.Uneven -> "Too uneven to say"
    is Outlook.TooEarly -> "Too early to say"
    is Outlook.Away -> "No forecast"
}

/** What is behind [shortText], or what is missing. */
internal fun GoalProgress.reason(unit: WeightUnit, today: LocalDate): String = when (val outlook = outlook) {
    is Outlook.Lifted -> "You lifted ${outlook.set.set.text(outlook.set.tracking, unit)}, ${outlook.set.day.textWithin(today)}."
    Outlook.WithinReach -> "Your estimated max is there. Your goal is reached once you log a set with ${unit.goalText(goal.weightG)}."
    is Outlook.Expected -> "Around ${outlook.day.format(MONTH)}. Progress usually slows down over time, so it can take longer."
    Outlook.OverAYear -> "That's too far off for a forecast. A smaller goal on the way there gets one."
    is Outlook.NotRising -> "Your estimated max hasn't gone up over the last ${outlook.weeks} weeks."
    Outlook.Uneven -> "Your estimated max is going up, but with too many ups and downs for a forecast."
    is Outlook.TooEarly -> "It takes sets of 12 reps or fewer in $LEAST_PACE_WEEKS different weeks. So far: ${outlook.weeks}."
    is Outlook.Away -> "Last done ${outlook.lastDone.textWithin(today)}. The forecast starts over when you're back."
}

private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)

private fun lengthText(days: Long): String {
    val weeks = (days / 7.0).roundToInt()
    val months = (days / 30.44).roundToInt()
    return if (weeks <= 1) "a week" else if (weeks <= 12) "$weeks weeks" else "$months months"
}

/** The Strength goals page for Claude, or `null` when there are none. */
internal fun askAbout(goals: List<ExerciseGoal>, unit: WeightUnit, today: LocalDate): String? {
    if (goals.isEmpty()) return null
    val lines = goals.flatMap { (_, name, progress) ->
        listOf(
            "",
            "${name.asName(100)}: ${unit.goalText(progress.goal.weightG)}, set on ${progress.goal.since.inFull()}",
            progress.recent.let { best ->
                if (best == null) "- Estimated max now: none in the last 4 weeks"
                else "- Estimated max now: ${listOfNotNull(best.valueText(unit), best.from(unit)?.let { "from $it" }, best.day.inFull()).joinToString(", ")}"
            },
            "- At this pace: ${progress.outlook.shortText(today)}. ${progress.reason(unit, today)}",
        )
    }
    return askClaudeText("My strength goals for one rep, as of ${today.inFull()}", *lines.toTypedArray())
}
