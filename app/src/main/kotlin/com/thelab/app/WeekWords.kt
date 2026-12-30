package com.thelab.app

import com.thelab.core.Voice
import com.thelab.core.data.LiftUp
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Reader
import com.thelab.core.data.WeekReview
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.lifePauses
import com.thelab.core.data.shownLoad
import com.thelab.core.data.topLiftUp
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

/* What stood out in a week, said in the voice the owner picked. */

/** Fewer days with a full food log than this say little about a week. */
private const val DAYS_FOR_PROTEIN = 4

/** An average closer to its target than this is close enough to say nothing. */
private val CLOSE = BigDecimal("0.95")

/** The best thing about a week. */
internal sealed interface Win {
    /** @property up and [now] with their unit, such as "5 lb" and "190 lb". */
    data class Lift(val name: String, val up: String, val now: String) : Win
    data class Records(val count: Int) : Win

    /** @property average grams a day, such as "176.2 g". */
    data class Protein(val average: String) : Win
    data class Workouts(val count: Int) : Win
}

/**
 * The two things worth saying about a week: the best of it, and what one change would help most.
 *
 * @property proteinShort how far the daily average was under its target, such as "22 g".
 */
internal data class WeekWords(val win: Win?, val proteinShort: String?) {
    /** `null` when nothing stood out. [turn] picks between ways to say it, such as the number of the week. */
    fun inVoice(voice: Voice, turn: Long): String? =
        listOfNotNull(win?.let { voice.say(it, turn) }, proteinShort?.let { voice.sayShort(it, turn, alone = win == null) }).joinToString(" ").ifEmpty { null }
}

/** For a week that is over. [checkIn] is what the owner is still asked about it. */
internal fun Reader.weekWords(review: WeekReview, checkIn: CheckIn, shown: Shown): WeekWords {
    // A day that may miss food makes the average too low. A sick or swamped week is no time for advice.
    val pauses = lifePauses()
    val onHold = generateSequence(review.from) { it.plusDays(1) }.takeWhile { it <= review.through.plusDays(1) }.any { day -> pauses.any { day in it } }
    val protein = if (!shown.targets || checkIn.lowDays.isNotEmpty() || review.food.average.daysCounted < DAYS_FOR_PROTEIN) null
    else review.food.averages(targetsShown = true).find { it.nutrient == Nutrient.PROTEIN }?.takeIf { it.target != null && it.target.signum() > 0 }
    val lifting = review.lifting
    val records = lifting.newRecords(shown.estimatedMax)
    val lift = if (shown.workouts) topLiftUp(review.from, review.through)?.words(review.unit) else null
    return WeekWords(
        win = when {
            lift != null -> lift
            shown.workouts && records > 0 -> Win.Records(records)
            protein != null && protein.amount >= protein.target -> Win.Protein(protein.amount.grams())
            shown.workouts && lifting.workouts > 0 -> Win.Workouts(lifting.workouts)
            else -> null
        },
        proteinShort = protein?.takeIf { !onHold && Nutrient.PROTEIN !in review.food.unknown && it.amount < it.target!! * CLOSE }?.let { (it.target!! - it.amount).grams() },
    )
}

/** The difference between the two weights as they are shown, so that it always adds up. */
private fun LiftUp.words(unit: WeightUnit): Win.Lift? {
    val up = unit.shownLoad(weightG) - unit.shownLoad(beforeG)
    if (up.signum() <= 0) return null
    return Win.Lift(name, "${up.short()} ${unit.name.lowercase()}", "${unit.shownLoad(weightG).short()} ${unit.name.lowercase()}")
}

private fun BigDecimal.grams() = "${short()} g"
private fun BigDecimal.short() = stripTrailingZeros().toPlainString()

private fun Voice.say(win: Win, turn: Long): String = when (win) {
    is Win.Lift -> when (this) {
        Voice.PLAIN -> "${win.name} went up ${win.up}, to ${win.now}. That's your heaviest yet."
        Voice.HYPE -> pick(
            turn,
            "${win.name.uppercase(Locale.US)} IS UP ${win.up}! ${win.now}, your heaviest EVER. That bar is scared of you.",
            "${win.now} on ${win.name}! Up ${win.up}, your heaviest EVER. Who even are you?!",
            "NEW HEAVIEST! ${win.name}, ${win.now}, up ${win.up}. The gym is still shaking.",
        )
        Voice.SERGEANT -> pick(
            turn,
            "${win.name} up ${win.up}, to ${win.now}. Heaviest yet. Good.",
            "Report: ${win.name}, ${win.now}. Up ${win.up}, heaviest yet. That's how it's done.",
            "${win.now} on ${win.name}. ${win.up} more than ever before. Outstanding.",
        )
        Voice.SCIENTIST -> pick(
            turn,
            "Observation: ${win.name} +${win.up}, to ${win.now}, the highest value on record (n = 1, the best kind).",
            "Result: ${win.name} reached ${win.now}, up ${win.up} from the previous maximum. The method appears to work.",
            "Finding: a new maximum of ${win.now} on ${win.name}, +${win.up}. Gravity has been notified.",
        )
    }
    is Win.Records -> (if (win.count == 1) "1 new record" else "${win.count} new records").let { records ->
        when (this) {
            Voice.PLAIN -> "You set $records."
            Voice.HYPE -> pick(turn, "${records.uppercase(Locale.US)}! You're on FIRE.", "${records.uppercase(Locale.US)} in one week! Who's stopping you? NOBODY.")
            Voice.SERGEANT -> pick(turn, "$records. Outstanding.", "$records on the board. Good work.")
            Voice.SCIENTIST -> pick(turn, "Observation: $records. The method appears to work.", "Result: $records. Worth repeating the experiment.")
        }
    }
    is Win.Protein -> when (this) {
        Voice.PLAIN -> "Protein averaged ${win.average} a day, and reached your target."
        Voice.HYPE -> pick(turn, "PROTEIN: NAILED IT! ${win.average} a day on average.", "${win.average} of protein a day! Target? SMASHED.")
        Voice.SERGEANT -> pick(turn, "Protein: ${win.average} a day. Target reached. Good.", "${win.average} of protein a day, as ordered. Good work.")
        Voice.SCIENTIST -> pick(turn, "Finding: protein averaged ${win.average} a day, and reached its target.", "Protein intake: ${win.average} a day on average. Target reached, hypothesis confirmed.")
    }
    is Win.Workouts -> (if (win.count == 1) "1 workout" else "${win.count} workouts").let { workouts ->
        when (this) {
            Voice.PLAIN -> "You did $workouts."
            Voice.HYPE -> pick(turn, "${workouts.uppercase(Locale.US)} IN THE BANK! Every rep counts.", "$workouts DONE! Look at you go.")
            Voice.SERGEANT -> pick(turn, "$workouts done. Good.", "$workouts on the board. Good work.")
            Voice.SCIENTIST -> pick(turn, "Data collected: $workouts.", "Observation: $workouts completed. Every one is a data point.")
        }
    }
}

/** What to eat more of, never what was done wrong. */
private fun Voice.sayShort(grams: String, turn: Long, alone: Boolean): String = when (this) {
    Voice.PLAIN -> "Protein averaged $grams a day under your target."
    Voice.HYPE -> "${if (alone) "Go" else "Now go"} get those last $grams of protein a day. LET'S GO!"
    Voice.SERGEANT -> "This week's orders: $grams more protein a day. " + pick(turn, "Chicken exists. Use it.", "Greek yogurt exists. Use it.", "Eggs exist. Use them.")
    Voice.SCIENTIST -> "Protein averaged $grams a day under target. " + pick(turn, "Recommend more yogurt.", "Suggested treatment: chicken.", "Further eggs are needed.")
}

/** When the review has nothing to suggest. */
internal fun Voice.nothingToChange(): String = "Nothing needs to change. " + when (this) {
    Voice.PLAIN -> "Carry on as you are."
    Voice.HYPE -> "KEEP IT ROLLING!"
    Voice.SERGEANT -> "Carry on."
    Voice.SCIENTIST -> "Continue the experiment."
}

/** Stays the same all week, and is another one the week after. */
internal fun WeekReview.turn(): Long = Math.floorDiv(from.toEpochDay(), 7L)

/** Made-up numbers, to hear a voice before picking it. */
internal val VOICE_EXAMPLE = WeekWords(Win.Lift("Bench press", "5 lb", "190 lb"), "22 g")
