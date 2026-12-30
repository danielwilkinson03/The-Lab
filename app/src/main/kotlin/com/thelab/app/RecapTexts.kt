package com.thelab.app

import com.thelab.core.data.Best
import com.thelab.core.data.LiftJump
import com.thelab.core.data.LifterStyle
import com.thelab.core.data.LifterType
import com.thelab.core.data.MuscleSets
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Recap
import com.thelab.core.data.RecapLifting
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.shown
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.ShareCard
import com.thelab.core.ui.ShareExtra
import com.thelab.core.ui.ShareSubject
import com.thelab.core.ui.asName
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.core.ui.percentUp
import com.thelab.food.FoodFeature
import com.thelab.habits.HabitsFeature
import com.thelab.weight.WeightFeature
import com.thelab.weight.text
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.library.MuscleGroup
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/* A year or month to look back on in words, for the page and for Claude alike. */

/**
 * One card of it.
 *
 * @property big the number or name it is about. @property unit what [big] counts.
 * @property bars one for each month, by its first letter. Only on the card about workouts.
 * @property forFriends those of [lines] that go on a picture for friends. @property withoutWeights the same card for a
 * picture without weights. `null` only when it has none in it.
 */
internal data class RecapCard(
    val title: String,
    val big: String,
    val unit: String?,
    val lines: List<String>,
    val icon: Int,
    val hue: LabHue,
    val bars: List<Pair<String, Int>> = emptyList(),
    /** Offers to bring over history from before the app. */
    val offersImport: Boolean = false,
    val forFriends: List<String> = lines,
    val withoutWeights: RecapCard? = null,
) {
    val text: String get() = "$title: ${listOfNotNull(big, unit).joinToString(" ")}. ${lines.joinToString(" ")}".trim()
}

/** What a friend gets to see of it. `null` for the card that is only about how much was logged. */
internal fun RecapCard.toShare(period: String): ShareSubject? =
    if (title == ONLY_THE_START) null else ShareSubject(title, title.fromMe(), forFriends(period), withoutWeights?.forFriends(period))

private fun RecapCard.forFriends(period: String) =
    ShareCard(title.fromMe(), big, unit?.fromMe(), listOfNotNull(forFriends.map { it.fromMe() }.takeIf { it.isNotEmpty() }?.let { ShareExtra("Details", it) }), period)

/** Turns "You trained" into "I trained". Only at the start, because a name further on can have the same words in it. */
private fun String.fromMe() = replace(FROM_YOU) { (it.groupValues[1] + if (it.groupValues[2].equals("you", ignoreCase = true)) "I" else if (it.groupValues[1].isEmpty()) "My" else "my") }

private val FROM_YOU = Regex("^(on |\\d+% of )?([Yy]our|You)\\b")

/** Such as "2030" or "March". A month of another year has the year too. */
internal fun RecapPage.title(today: LocalDate): String = month?.let { Month.of(it).text(year.takeIf { year -> year != today.year }) } ?: "$year"

private fun Month.text(year: Int?) = listOfNotNull(YearMonth.of(2000, this).format(DateTimeFormatter.ofPattern("MMMM", Locale.US)), year).joinToString(" ")

/** What Today offers to look back on: the last year around New Year, and the last month on the first days of another. */
internal fun recapFor(today: LocalDate): RecapPage? = when {
    today.month == Month.DECEMBER && today.dayOfMonth >= 26 -> RecapPage(today.year)
    today.month == Month.JANUARY -> RecapPage(today.year - 1)
    today.dayOfMonth <= 7 -> today.minusMonths(1).let { RecapPage(it.year, it.monthValue) }
    else -> null
}

/** Only cards that have something to say. Empty when nothing was logged. */
internal fun Recap.cards(shown: Shown): List<RecapCard> {
    val first = firstDay ?: return emptyList()
    val cards = listOfNotNull(
        workoutsCard().takeIf { shown.workouts },
        movedCard().takeIf { shown.workouts },
        cardioCard().takeIf { shown.workouts },
        jumpCard().takeIf { shown.workouts && shown.estimatedMax },
        recordsCard(shown).takeIf { shown.workouts },
        foodCard().takeIf { shown.food },
        favoriteCard().takeIf { shown.food },
        weightCard().takeIf { shown.weight },
        habitsCard().takeIf { shown.habits },
        typeCard(shown).takeIf { shown.workouts },
    )
    return listOfNotNull(startCard(first).takeIf { cards.isNotEmpty() }) + cards
}

private const val ONLY_THE_START = "Only the start"

/** For a year or month that the app only knows the end of, so that nobody takes the rest for all of it. */
private fun Recap.startCard(first: LocalDate): RecapCard? {
    if (ChronoUnit.DAYS.between(from, first) <= if (isYear) 30 else 7) return null
    val days = ChronoUnit.DAYS.between(first, through) + 1
    return RecapCard(
        ONLY_THE_START, if (days == 1L) "1 day" else "%,d days".format(Locale.US, days), "to look back on",
        listOfNotNull(
            "What you logged in ${if (isYear) "${from.year}" else from.month.text(null)} starts on ${first.monthDay()}, so everything here is about the days since then.",
            "If you import your MacroFactor history, the time before counts too.".takeIf { isYear },
        ),
        LabIcons.calendar, LabHue.SKY, offersImport = isYear,
    )
}

private fun Recap.workoutsCard(): RecapCard? = lifting.takeIf { it.workouts > 0 }?.run {
    RecapCard(
        "Training", "%,d".format(Locale.US, workouts), if (workouts == 1) "workout done" else "workouts done",
        listOfNotNull(
            "You trained in ${weeks.trained} of ${weeks.of} weeks.".takeIf { weeks.of > 1 },
            "The longest run was ${weeks.longestRun} weeks in a row.".takeIf { weeks.longestRun in 2..<weeks.trained },
        ),
        WorkoutsFeature.icon, LabHue.ORANGE,
        bars = if (isYear) perMonth.map { (month, count) -> month.month.text(null).take(1) to count } else emptyList(),
    )
}

private fun Recap.movedCard(): RecapCard? = lifting.takeIf { it.movedG > 0 }?.run {
    val comparison = movedG.comparison()
    RecapCard(
        "You moved", movedG.moved(unit), if (unit == WeightUnit.LB) "pounds" else "kilograms",
        listOfNotNull(comparison, "Every set times its weight as you logged it, without warm-ups. A pair of dumbbells counts as one, and your own weight isn't in it."),
        LabIcons.plates, LabHue.ORANGE,
        forFriends = listOfNotNull(comparison),
        withoutWeights = RecapCard("Lifting", "%,d".format(Locale.US, sets), if (sets == 1) "set done" else "sets done", emptyList(), LabIcons.plates, LabHue.ORANGE),
    )
}

/** Such as "840", "12,400" or "1.2 million". */
internal fun Long.moved(unit: WeightUnit): String {
    val whole = unit.shown(this).setScale(0, RoundingMode.HALF_UP)
    val million = BigDecimal(1_000_000)
    return if (whole < million) "%,d".format(Locale.US, whole.toLong()) else "%,.1f million".format(Locale.US, whole.divide(million, 1, RoundingMode.HALF_UP))
}

/** Round weights of things everybody knows, in kilograms. */
private val THINGS = listOf(450 to "grand pianos", 1_900 to "cars", 6_000 to "elephants", 130_000 to "blue whales", 180_000 to "empty jumbo jets")

/** The heaviest thing that fits in it at least twice. */
internal fun Long.comparison(): String? = THINGS.lastOrNull { (kg, _) -> this >= kg * 2_000L }?.let { (kg, things) ->
    "About the weight of ${Math.round(this / 1000.0 / kg)} $things."
}

private fun Recap.cardioCard(): RecapCard? = lifting.cardio.takeIf { it.seconds >= 60 || it.distanceCm > 0 }?.run {
    val length = (seconds + 30) / 60
    val time = if (length < 60) "$length min" else "%,d h %d min".format(Locale.US, length / 60, length % 60)
    val far = distanceCm.takeIf { it > 0 }?.let {
        val each = if (unit == WeightUnit.KG) BigDecimal(100_000) else BigDecimal("160934.4")
        "%,.1f %s".format(Locale.US, BigDecimal(it).divide(each, 1, RoundingMode.HALF_UP), if (unit == WeightUnit.KG) "km" else "mi")
    }
    val timed = seconds >= 60
    RecapCard(
        "Cardio", if (timed) time else far!!, if (timed) "of cardio" else "covered",
        listOfNotNull("In ${times.of("workout")}.", far?.takeIf { timed }?.let { "You covered $it." }),
        LabIcons.cardio, LabHue.ORANGE,
    )
}

private fun Recap.jumpCard(): RecapCard? = lifting.jumps.firstOrNull { it.gain(unit).signum() > 0 }?.let { jump ->
    val next = lifting.jumps.drop(1).filter { it.gain(unit).signum() > 0 }.take(2)
    fun next(gain: (LiftJump) -> String) = next.joinToString(", ") { "${it.exercise.asName(60)} +${gain(it)}" }.takeIf { it.isNotEmpty() }?.let { "Next: $it." }
    val whenItCame = if (isYear) jump.whenItCame() else null
    val on = "on your ${jump.exercise.asName(60)} max"
    RecapCard(
        "Biggest jump", "+${jump.gain(unit).toPlainString()} ${unit.name.lowercase()}", on,
        listOfNotNull(
            "Estimated from your sets: from ${unit.text(jump.fromG)} in your first workouts with it to ${unit.text(jump.toG)}.",
            whenItCame,
            next { it.gain(unit).toPlainString() },
        ),
        LabIcons.trend, LabHue.ORANGE,
        forFriends = listOfNotNull("Estimated, from ${unit.text(jump.fromG)} to ${unit.text(jump.toG)}.", whenItCame, next { it.gain(unit).toPlainString() }),
        withoutWeights = RecapCard("Biggest jump", "+${jump.percent()}", on, listOfNotNull(whenItCame, next { it.percent() }), LabIcons.trend, LabHue.ORANGE),
    )
}

private fun LiftJump.percent() = percentUp(fromG, toG) ?: "0.1%"

/** The difference between the two numbers as they are shown, so that it always adds up. */
private fun LiftJump.gain(unit: WeightUnit): BigDecimal = unit.shown(toG) - unit.shown(fromG)

/** The shortest time in which more than half of it came. */
internal fun LiftJump.whenItCame(): String {
    val months = generateSequence(steps.keys.min()) { it.plusMonths(1) }.takeWhile { it <= steps.keys.max() }.toList()
    for (length in 1..MOST_MONTHS) {
        val best = months.windowed(length).maxByOrNull { window -> window.sumOf { steps[it] ?: 0 } } ?: break
        if (best.sumOf { steps[it] ?: 0 } * 2 <= gainG) continue
        val (first, last) = best.first().month.text(null) to best.last().month.text(null)
        return if (first == last) "Most of it came in $first." else "Most of it came from $first to $last."
    }
    return "It came bit by bit."
}

private const val MOST_MONTHS = 4

private fun Recap.recordsCard(shown: Shown): RecapCard? {
    val records = lifting.records.map { it.exercise to it.counts.filterKeys { best -> shown.estimatedMax || best != Best.ESTIMATED_MAX }.values.sum() }
        .filter { it.second > 0 }.sortedByDescending { it.second }
    val all = records.sumOf { it.second }
    if (all == 0) return null
    return RecapCard(
        "Records", "%,d".format(Locale.US, all), if (all == 1) "new record" else "new records",
        listOf("Most on ${records.take(3).joinToString(", ") { (name, count) -> "${name.asName(60)} ($count)" }}."),
        LabIcons.record, LabHue.ORANGE,
    )
}

private fun Recap.foodCard(): RecapCard? = food.takeIf { it.days > 0 }?.run {
    val average = listOfNotNull(
        average.perDay[Nutrient.ENERGY]?.let { "%,d kcal".format(Locale.US, it.toLong()) },
        average.perDay[Nutrient.PROTEIN]?.let { "%,d g of protein".format(Locale.US, it.setScale(0, RoundingMode.HALF_UP).toLong()) },
    ).joinToString(" and ")
    RecapCard(
        "You kept a food log", "%,d".format(Locale.US, days), if (days == 1) "day logged" else "days logged",
        listOfNotNull("On average, a day had $average.".takeIf { average.isNotEmpty() }),
        FoodFeature.icon, LabHue.GREEN,
        forFriends = emptyList(),
    )
}

private fun Recap.favoriteCard(): RecapCard? = food.favorites.takeIf { it.isNotEmpty() && it.first().days > 1 }?.let { all ->
    val runnersUp = all.drop(1).take(2).filter { it.days > 1 }
    RecapCard(
        "Most logged food", all.first().name.asName(60), "on ${all.first().days} days",
        listOfNotNull(
            runnersUp.joinToString(", ") { "${it.name.asName(60)} on ${it.days}" }.takeIf { it.isNotEmpty() }?.let { "Then: $it." },
            "You logged ${all.size.of("different food")} in all.",
        ),
        LabIcons.eaten, LabHue.GREEN,
    )
}

private fun Recap.weightCard(): RecapCard? = weight?.run {
    val change = unit.shown(last.weightG) - unit.shown(first.weightG)
    RecapCard(
        "Your weight trend", if (change.signum() == 0) "Steady" else "${if (change.signum() > 0) "+" else "−"}${change.abs().toPlainString()} ${unit.name.lowercase()}",
        null,
        listOf(
            "From ${unit.text(first.weightG)} on ${first.day.monthDay()} to ${unit.text(last.weightG)} on ${last.day.monthDay()}.",
            "You weighed in on ${weighInDays.of("day")}.",
        ),
        WeightFeature.icon, LabHue.VIOLET,
        withoutWeights = RecapCard("Weigh-ins", "%,d".format(Locale.US, weighInDays), if (weighInDays == 1) "day on the scale" else "days on the scale", emptyList(), WeightFeature.icon, LabHue.VIOLET),
    )
}

private fun Recap.habitsCard(): RecapCard? = habits.firstOrNull()?.let { top ->
    RecapCard(
        "Your steadiest habit", top.name.asName(60), "on ${top.days.of("day")}",
        listOfNotNull(habits.drop(1).take(3).joinToString(", ") { "${it.name.asName(60)} on ${it.days}" }.takeIf { it.isNotEmpty() }?.let { "Then: $it." }),
        HabitsFeature.icon, LabHue.TEAL,
    )
}

/** Only for a year, because a month says too little. */
private fun Recap.typeCard(shown: Shown): RecapCard? {
    if (!isYear) return null
    val styles = lifting.styles.filter { shown.estimatedMax || it.type != LifterType.RECORD_BREAKER }
    val style = styles.firstOrNull() ?: return null
    return RecapCard(
        "Your lifter type", style.type.label, null,
        listOfNotNull(
            style.reason(),
            styles.getOrNull(1)?.let { "With a bit of ${it.type.label.replaceFirst("The ", "the ")}: ${it.reason().replaceFirstChar(Char::lowercase)}" },
            lifting.idea()?.takeIf { shown.weeklySets }?.let { "An idea for ${from.year + 1}: $it" },
        ),
        LabIcons.strength, LabHue.ORANGE,
        forFriends = listOf(style.reason()),
    )
}

internal val LifterType.label: String
    get() = when (this) {
        LifterType.METRONOME -> "The Metronome"
        LifterType.EARLY_BIRD -> "The Early Bird"
        LifterType.NIGHT_OWL -> "The Night Owl"
        LifterType.WEEKENDER -> "The Weekend Warrior"
        LifterType.POWERHOUSE -> "The Powerhouse"
        LifterType.ENGINE -> "The Engine"
        LifterType.RECORD_BREAKER -> "The Record Breaker"
        LifterType.WORKHORSE -> "The Workhorse"
        LifterType.EXPLORER -> "The Explorer"
        LifterType.ALL_ROUNDER -> "The All-Rounder"
    }

internal fun LifterStyle.reason(): String = when (type) {
    LifterType.METRONOME -> if (count == of) "You trained in every one of $of weeks." else "You trained in $count of $of weeks."
    LifterType.EARLY_BIRD -> "$count of $of workouts started before 9 AM."
    LifterType.NIGHT_OWL -> "$count of $of workouts started at 8 PM or later."
    LifterType.WEEKENDER -> "$count of $of workouts were on a weekend."
    LifterType.POWERHOUSE -> "${percent()}% of your sets had 5 reps or fewer."
    LifterType.ENGINE -> "$count of $of workouts had cardio in them."
    LifterType.RECORD_BREAKER -> "You set $count records in $of workouts."
    LifterType.WORKHORSE -> "You did ${count / of} sets in a usual workout."
    LifterType.EXPLORER -> "You did $count different exercises."
    LifterType.ALL_ROUNDER -> "You did $count different exercises in $of workouts, and a bit of everything."
}

private fun LifterStyle.percent() = Math.round(100.0 * count / of)

/** What most people train on purpose. The rest gets its work from other lifts. */
private val MAIN_GROUPS = MuscleGroup.entries - listOf(MuscleGroup.FOREARMS_GROUP, MuscleGroup.HIPS_AND_NECK)

/** Fewer sets than this say little about how they are divided. */
private const val LEAST_SETS_FOR_AN_IDEA = 100

/** The muscle with the least work, where helping in another lift is worth half. */
private fun RecapLifting.idea(): String? {
    if (sets < LEAST_SETS_FOR_AN_IDEA) return null
    fun MuscleGroup.sum(of: (MuscleSets) -> Int) = this.muscles.sumOf { muscle -> this@idea.muscles[muscle]?.let(of) ?: 0 }
    val least = MAIN_GROUPS.minBy { group -> group.sum { it.main * 2 + it.helping } }
    val main = least.sum { it.main }
    val name = least.label.lowercase()
    return if (main == 0) "your $name had no sets of their own." else "your $name got ${"%,d".format(Locale.US, main)} of your ${"%,d".format(Locale.US, sets)} sets, the least of all."
}

/** Everything on the cards, or `null` when there are none. */
internal fun Recap.askAbout(shown: Shown): String? {
    val cards = cards(shown).ifEmpty { return null }
    val what = if (isYear) "year" else "month"
    return askClaudeText("My $what from ${from.inFull()} to ${through.inFull()}${if (isOver) "" else ", so far"}. The app wrote this, so \"you\" is me.", "", *cards.map { "- ${it.text}" }.toTypedArray())
}

private fun Int.of(thing: String) = if (this == 1) "1 $thing" else "%,d %ss".format(Locale.US, this, thing)

private fun LocalDate.monthDay() = format(DateTimeFormatter.ofPattern("MMM d", Locale.US))
