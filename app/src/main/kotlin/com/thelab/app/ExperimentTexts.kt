package com.thelab.app

import com.thelab.core.data.Experiment
import com.thelab.core.data.Experiment.What
import com.thelab.core.data.ExperimentAnswer
import com.thelab.core.data.ExperimentCount
import com.thelab.core.data.ExperimentPlan
import com.thelab.core.data.LEAST_EACH_SIDE
import com.thelab.core.data.Verdict
import com.thelab.core.ui.asName
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.core.ui.text
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/* Experiments in words, for the pages, the card on Today, the morning message and Claude alike. */

private val HOUR: DateTimeFormatter = DateTimeFormatter.ofPattern("h a", Locale.US)
private val MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

/** Such as "11 PM" or "10:30 PM". */
internal val LocalTime.short: String get() = format(if (minute == 0) HOUR else MINUTE)

private val Experiment.grams get() = "${carbsMg!! / 1000} g of carbs"

/** What is tested, such as "Caffeine before lifting". */
internal val Experiment.title: String
    get() = when (what) {
        What.CAFFEINE -> "Caffeine before lifting"
        What.CARBS -> "$grams the day before"
        What.BEDTIME -> "In bed by ${bedBy!!.short}"
        What.SOMETHING_ELSE -> name!!
    }

/** What to do on a day of this kind. */
internal fun Experiment.instruction(with: Boolean): String = when (what) {
    What.CAFFEINE -> if (with) "Have caffeine before lifting" else "No caffeine before lifting"
    What.CARBS -> if (with) "Eat $grams or more" else "Stay under $grams"
    What.BEDTIME -> if (with) "Be in bed by ${bedBy!!.short}" else "Go to bed later than ${bedBy!!.short}"
    What.SOMETHING_ELSE -> if (with) "A week with: $name" else "A week without: $name"
}

/** One side, next to its workouts. */
internal fun Experiment.side(with: Boolean): String = when (what) {
    What.CAFFEINE -> if (with) "Caffeine" else "No caffeine"
    What.CARBS -> if (with) "$grams or more" else "Less than $grams"
    What.BEDTIME -> if (with) "By ${bedBy!!.short}" else "Later"
    What.SOMETHING_ELSE -> if (with) "With it" else "Without it"
}

/** The end of "4% stronger ...". */
private fun Experiment.whenText(with: Boolean): String = when (what) {
    What.CAFFEINE -> if (with) "with caffeine" else "without caffeine"
    What.CARBS -> if (with) "after $grams or more" else "after less than $grams"
    What.BEDTIME -> if (with) "after a night in bed by ${bedBy!!.short}" else "after a later night"
    What.SOMETHING_ELSE -> if (with) "with it" else "without it"
}

/** Which workout a day is for. */
internal val Experiment.forWhich get() = if (dayBefore) "For a workout tomorrow." else "On days you lift."

/** The headline for today, and the line below it. */
internal class DayText(val title: String, val details: String)

/** `null` once it is over. */
internal fun ExperimentPlan.textOn(today: LocalDate): DayText? {
    val day = on(today)
    return when {
        isOver(today) -> null
        day != null -> DayText(experiment.instruction(day.with), "Week ${day.week + 1} of ${experiment.weeks.size}, day ${day.dayOfWeek}. ${experiment.forWhich}")
        today < experiment.day -> DayText("Your experiment starts ${if (experiment.day == today.plusDays(1)) "tomorrow" else experiment.day.text(today)}", "${experiment.instruction(experiment.weeks.first())}.")
        lastDay != null && today > lastDay!! -> DayText("The last week is over", "A workout today still counts. The answer comes tomorrow.")
        else -> DayText("Your experiment is on hold", "It goes on where it was once you're back.")
    }
}

private fun workouts(count: Int) = if (count == 1) "1 workout" else "$count workouts"

internal val ExperimentCount.text get() = "${workouts(with)} with it, $without without."

internal val ExperimentCount.leftOutText: String?
    get() = if (leftOut == 0) null else "${workouts(leftOut)} left out: easier on purpose, or a day that went differently."

/** What came out, in a few words. */
internal fun Experiment.headline(answer: ExperimentAnswer): String {
    val size = "about ${(abs(answer.difference) * 100).roundToInt()}% stronger ${whenText(answer.difference > 0)}"
    return when (answer.verdict) {
        Verdict.TOO_FEW -> "Too early to say"
        Verdict.NO_DIFFERENCE -> "No clear difference"
        Verdict.MAYBE -> "Maybe $size"
        Verdict.REAL -> "Looks real: $size"
    }
}

/** How sure that is. */
internal fun ExperimentAnswer.explanation(): String {
    val with = times(true).of
    val without = times(false).of
    return when (verdict) {
        Verdict.TOO_FEW -> "Only ${workouts(with)} with it and $without without could be compared. It needs at least $LEAST_EACH_SIDE each way before it says anything."
        Verdict.NO_DIFFERENCE -> "If there is one, it's too small to stand out in $with workouts with it and $without without. That's an answer too."
        Verdict.MAYBE -> "If it did nothing, up to 1 of 5 experiments would still look like this. Run it again to be more sure."
        Verdict.REAL -> "If it did nothing, at most 1 of 20 experiments would look like this."
    }
}

internal val Experiment.stoppedText: String
    get() = (ChronoUnit.DAYS.between(day, lastDay!!) + 1).let { "You stopped it after ${if (it == 1L) "1 day" else "$it days"}, so there is no answer." }

/** Such as "Jan 6 to Mar 2, 2031". */
internal fun ExperimentPlan.dates(): String {
    val last = lastDay ?: return "Since ${experiment.day.format(DATE)}"
    return "${experiment.day.format(if (experiment.day.year == last.year) SHORT_DATE else DATE)} to ${last.format(DATE)}"
}

internal fun LocalDate.asDate(): String = format(SHORT_DATE)

private val SHORT_DATE = DateTimeFormatter.ofPattern("MMM d", Locale.US)
private val DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

internal val HOW_EXPERIMENTS_WORK = listOf(
    "The order of the weeks is drawn by chance, half with it and half without. That way nothing else can decide which workouts get it.",
    "What counts is the best set of each lift, next to the line that lift is on as you get stronger. Change as little else as you can.",
    "It needs at least $LEAST_EACH_SIDE workouts each way. You see no results before the end, because they would change how you train.",
    "Easier workouts, lighter weeks and weeks back after time off are left out. While you're sick, traveling or swamped, it waits.",
    "You always know which kind of week it is, and believing that something helps can help too. The app can't tell those apart.",
)

/** Things that build up over weeks. The weeks without them would still have them. */
private val SLOW = listOf("creatine", "beta-alanine", "beta alanine", "ashwagandha", "vitamin", "omega", "fish oil", "collagen", "iron")

internal fun wearsOffTooSlowly(name: String) = SLOW.any { Regex("\\b$it").containsMatchIn(name.lowercase(Locale.US)) }

/** The page of a finished experiment, for Claude. */
internal fun ExperimentPlan.forClaude(answer: ExperimentAnswer): String {
    // A name is typed, so it gets the same cleaning as everywhere else Claude reads one.
    val experiment = experiment.copy(name = experiment.name?.asName(100))
    return askClaudeText(
        "An experiment on myself, from ${experiment.day.inFull()} to ${lastDay!!.inFull()}. The app wrote this, so \"you\" is me.",
        "What I tested: ${experiment.title}. ${experiment.weeks.size} weeks in an order drawn by chance, half with it and half without.",
        "Result: ${experiment.headline(answer)}. ${answer.explanation()}",
        *listOf(true, false).map { with -> answer.times(with).let { "- ${experiment.side(with)}: ${it.good} of ${workouts(it.of)} better than usual." } }.toTypedArray(),
        answer.count.leftOutText?.let { "- $it" },
        "",
        "How it works:",
        *HOW_EXPERIMENTS_WORK.map { "- $it" }.toTypedArray(),
    )
}
