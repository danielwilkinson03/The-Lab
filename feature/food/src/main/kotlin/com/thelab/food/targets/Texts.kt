package com.thelab.food.targets

import com.thelab.core.data.Burned
import com.thelab.core.data.DayTargets
import com.thelab.core.data.DayType
import com.thelab.core.data.Goal
import com.thelab.core.data.LoggedWeek
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.TargetCheck
import com.thelab.core.data.Targets
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.isReached
import com.thelab.core.data.shown
import com.thelab.core.data.shownPace
import com.thelab.core.data.weeksLeft
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

val Goal.Phase.label get() = when (this) {
    Goal.Phase.BULK -> "Bulk"
    Goal.Phase.MAINTAIN -> "Maintain"
    Goal.Phase.CUT -> "Cut"
}

/** For the middle of a sentence. */
internal val Goal.Phase?.noun get() = when (this) {
    Goal.Phase.BULK -> "bulk"
    Goal.Phase.CUT -> "cut"
    Goal.Phase.MAINTAIN, null -> "phase"
}

/** Such as "2,750 kcal". */
internal fun kcal(cal: Long) = "%,d kcal".format(Locale.US, Nutrient.ENERGY.shown(cal).toLong())

/** Such as "160 g", or "162.5 g" when it isn't whole. */
internal fun Nutrient.grams(mg: Long) = "${shown(mg).stripTrailingZeros().toPlainString()} g"

/** Such as "160 g protein, 330 g carbs, 80 g fat", leaving out what has no target. */
internal fun Nutrients.macros() = listOfNotNull(
    proteinMg?.let { "${Nutrient.PROTEIN.grams(it)} protein" },
    carbsMg?.let { "${Nutrient.CARBS.grams(it)} carbs" },
    fatMg?.let { "${Nutrient.FAT.grams(it)} fat" },
).joinToString(", ")

internal val WeightUnit.label get() = name.lowercase()

/** Such as "174.2 lb". */
internal fun WeightUnit.text(grams: Long) = "${shown(grams).toPlainString()} $label"

/** Such as "gain 0.5 lb a week". */
fun Goal.paceText(unit: WeightUnit): String {
    val pace = weeklyChangeG?.let(unit::shownPace) ?: return if (phase == Goal.Phase.MAINTAIN) "hold your weight" else "no pace set"
    val size = "${pace.abs().stripTrailingZeros().toPlainString()} ${unit.label} a week"
    return if (pace.signum() == 0) "hold your weight" else if (pace.signum() > 0) "gain $size" else "lose $size"
}

/** The goal weight, and how far off it is. `null` when there is none. */
internal fun Goal.goalWeightText(weightG: Long?, unit: WeightUnit): String? {
    val goalWeight = unit.text(goalWeightG ?: return null)
    val weeks = weightG?.let(::weeksLeft)
    return when {
        weightG != null && isReached(weightG) -> "You've reached your goal weight of $goalWeight. Change phase whenever you like."
        weeks != null -> "Goal weight $goalWeight, in about ${if (weeks == 1L) "1 week" else "$weeks weeks"} at this pace"
        else -> "Goal weight $goalWeight"
    }
}

/** Such as "2,750 kcal, 160 g protein, 330 g carbs, 80 g fat". */
internal fun Nutrients.text() = listOfNotNull(energyCal?.let(::kcal), macros().ifEmpty { null }).joinToString(", ")

/** Fiber, and separate targets for training and rest days, for those who have them. */
internal fun Targets.extras(): List<String> = listOfNotNull(
    everyDay.fiberMg?.let { "${Nutrient.FIBER.grams(it)} fiber" },
    trainingDay?.let { "Training days: ${it.text()}" },
    restDay?.let { "Rest days: ${it.text()}" },
)

internal val DayType.label
    get() = when (this) {
        DayType.TRAINING -> "training day"
        DayType.REST -> "rest day"
        DayType.ON_HOLD -> "on hold"
    }

/** Which targets a day has. A rest day can still become a training day, so today's says how. */
internal fun DayType.explained(isToday: Boolean): String =
    if (this == DayType.ON_HOLD) "On hold, so these calories hold your weight" else if (this == DayType.REST && isToday) "Rest day targets, until you log a set in a workout" else "${label.replaceFirstChar(Char::uppercase)} targets"

/** What a day has more or less than usual for a big day, or `null` on any other day. */
internal fun shiftText(shiftCal: Long): String? = when {
    shiftCal > 0 -> "Big day: ${kcal(shiftCal)} more than usual"
    shiftCal < 0 -> "${kcal(-shiftCal)} less than usual, for a big day"
    else -> null
}

/** Why a day has the targets it has. */
internal fun DayTargets.notes(isToday: Boolean): List<String> = listOfNotNull(type?.explained(isToday), shiftText(shiftCal))

/** The same for Claude, such as " (rest day, 150 kcal less than usual, for a big day)". */
internal fun DayTargets.inBrackets(): String =
    listOfNotNull(type?.label, shiftText(shiftCal)?.replaceFirstChar(Char::lowercase)).joinToString(", ").let { if (it.isEmpty()) "" else " ($it)" }

/** What the weekly update did, for the list of changes. */
internal fun TargetCheck.Update.title() = "Daily calories from ${kcal(old.everyDay.energyCal!!)} to ${kcal(new.everyDay.energyCal!!)}"

/** Why it isn't applied by itself, although the owner lets the app do that. */
internal fun TargetCheck.Waits.text(): String? = when (this) {
    TargetCheck.Waits.CHOSEN -> null
    TargetCheck.Waits.BIG -> "This is a big change, so it waits for your OK. Check that all your food was logged."
    TargetCheck.Waits.LOW_DAYS -> "Some of last week looks low, so this waits up to three days for your answer."
    TargetCheck.Waits.UNDONE -> "You undid the last update, so this one waits for your OK."
}

/** Why the weekly update has these targets. */
internal fun TargetCheck.Update.reason(): String {
    val difference = weeklyChangeG * CAL_PER_WEEKLY_GRAM
    return "You burn about ${kcal(burned.perDayCal)} a day. " + when {
        atLeast -> "Your pace would need less than ${kcal(new.everyDay.energyCal!!)}, which is as low as the app goes. Consider a slower cut."
        difference == 0L -> "Eating the same holds your weight."
        difference > 0 -> "Your pace needs about ${kcal(difference)} a day more than that."
        else -> "Your pace needs about ${kcal(-difference)} a day less than that."
    }
}

internal const val ON_HOLD = "Waits until you're back. You can turn that off on Today."
internal const val CALORIES_ON_HOLD = "Everything is on hold now, so your calories stay the same until you're back."
internal const val ON_TRACK = "Your targets still fit. Nothing to change."
internal const val TOO_LITTLE_DATA = "There's too little logged to judge your targets, so they stay as they are."

/** Such as "Apr 4", or "Apr 4, 2030" in another year. */
internal fun LocalDate.text(today: LocalDate): String = when {
    this == today -> "today"
    year == today.year -> format(DateTimeFormatter.ofPattern("MMM d", Locale.US))
    else -> format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US))
}

/** The whole sum in words, so the number never has to be taken on trust. */
internal fun Burned.reason(unit: WeightUnit): String {
    val days = ChronoUnit.DAYS.between(from, to) + 1
    val change = unit.shown(weightChangeG)
    val moved = when (change.signum()) {
        1 -> "gained about ${unit.text(weightChangeG)}"
        -1 -> "lost about ${unit.text(-weightChangeG)}"
        else -> "held your weight"
    }
    val worth = if (unit == WeightUnit.LB) "A pound is worth about 3,500 kcal." else "A kilogram is worth about 7,700 kcal."
    return "Over the last $days days you ate about ${kcal(eatenPerDayCal)} a day and $moved. $worth"
}

/** Such as "About 2,600 kcal a day". */
fun Burned.text() = "About ${kcal(perDayCal)} a day"

/** What the estimate rests on, and how sure it is. */
internal fun Burned.explained(unit: WeightUnit): List<String> = listOfNotNull(
    "${reason(unit)} This is an estimate, and can be off by 100 kcal or more.",
    when (daysLeftOut) {
        0 -> null
        1 -> "1 day without a full food log was taken as average."
        else -> "$daysLeftOut days without a full food log were taken as average."
    },
)

/** Such as "Mar 2 to Mar 8: food on 4 of 7 days, 2 weigh-ins". */
internal fun LoggedWeek.text(today: LocalDate): String {
    val weighIns = if (weighInDays == 1) "1 weigh-in" else "$weighInDays weigh-ins"
    return "${from.text(today)} to ${to.text(today)}: food on $foodDays of 7 days, $weighIns"
}

/** [part] of [whole] as a percentage with up to two decimals, such as "0.25%". */
internal fun percent(part: Long, whole: Long) =
    BigDecimal(part * 100).divide(BigDecimal(whole), 2, RoundingMode.HALF_UP).abs().stripTrailingZeros().toPlainString() + "%"
