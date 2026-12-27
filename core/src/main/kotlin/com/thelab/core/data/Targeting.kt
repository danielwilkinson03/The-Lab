package com.thelab.core.data

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToLong

/*
 * Turning a phase and the calories burned into what to eat. A bulk eats more than it burns, a cut less. The sums
 * save nothing. The weekly update is applied in feature/food, by itself or after a yes, as the owner chose.
 */

/** The app never suggests eating less than this, however fast the cut. */
const val LEAST_CAL = 1_200_000L

/** A difference smaller than this is within the error of the estimate, so it is not worth a change. */
private const val WORTH_CHANGING_CAL = 50_000L

/**
 * A bigger change than this always waits for a yes. Real needs rarely move this much in a week, but days with half of the
 * food logged look exactly like it, and must not cut the owner's food by themselves.
 */
private const val MOST_BY_ITSELF_CAL = 500_000L

/** How far into the week an update waits to hear about [lowDays], so that one forgotten question can't stop the updates. */
private const val DAYS_TO_ANSWER = 3L

private const val PROTEIN_CAL_PER_G = 4_000L
private const val CARBS_CAL_PER_G = 4_000L
private const val FAT_CAL_PER_G = 9_000L

/** An update takes from carbs first, but not below these. */
private const val LEAST_CARBS_G = 50L
private const val LEAST_FAT_G = 40L

/** What to eat per day to change weight by [weeklyChangeG] a week, to the nearest 10 kcal. */
fun energyFor(burnedCal: Long, weeklyChangeG: Long): Long =
    ((burnedCal + weeklyChangeG * CAL_PER_GRAM / 7.0) / 10_000).roundToLong() * 10_000

/**
 * A pace to start from, in grams a week. Gaining 0.25% of body weight a week is the careful end of what studies of
 * lifters advise (0.25 to 0.5%), and losing 0.5% the careful end for a cut (0.5 to 1%). Faster gains add more fat,
 * and faster losses cost more muscle.
 */
fun usualPace(phase: Goal.Phase, weightG: Long?): Long = when (phase) {
    Goal.Phase.BULK -> (weightG ?: 80_000) * 25 / 10_000
    Goal.Phase.CUT -> -(weightG ?: 80_000) * 50 / 10_000
    Goal.Phase.MAINTAIN -> 0
}

/** Protein, fat and fiber as given, in grams, and carbs from whatever calories are left. */
fun nutrientsFor(energyCal: Long, proteinG: Long, fatG: Long, fiberMg: Long? = null) = Nutrients(
    energyCal = energyCal,
    proteinMg = proteinG * 1000,
    carbsMg = maxOf(0, ((energyCal - proteinG * PROTEIN_CAL_PER_G - fatG * FAT_CAL_PER_G) / CARBS_CAL_PER_G.toDouble()).roundToLong()) * 1000,
    fatMg = fatG * 1000,
    fiberMg = fiberMg,
)

/** Calories that protein and fat alone come to. Above the target, there is no room for them. */
fun proteinAndFatCal(proteinG: Long, fatG: Long) = proteinG * PROTEIN_CAL_PER_G + fatG * FAT_CAL_PER_G

/**
 * Protein and fat to start from when there are no targets yet: 2 g and 1 g per kg of body weight, inside the 1.6 to
 * 2.2 g and 0.5 to 1.5 g that a review for bodybuilders advises. Without a weight, a quarter of calories each.
 */
fun usualProteinAndFat(energyCal: Long, weightG: Long?): Pair<Long, Long> {
    val quarter = energyCal / 4
    if (weightG == null) return quarter / PROTEIN_CAL_PER_G to quarter / FAT_CAL_PER_G
    return minOf(weightG * 2 / 1000, energyCal * 2 / 5 / PROTEIN_CAL_PER_G) to minOf(weightG / 1000, energyCal * 3 / 10 / FAT_CAL_PER_G)
}

/**
 * These targets with [energyCal] every day, from [day] on. Protein stays if at all possible, and carbs take the
 * difference, then fat.
 * Separate targets for training and rest days move by the same amount.
 */
fun Targets.movedTo(energyCal: Long, day: LocalDate): Targets {
    val change = energyCal - (everyDay.energyCal ?: energyCal)
    return Targets(day, everyDay.copy(energyCal = energyCal).takingUp(change), trainingDay?.movedBy(change), restDay?.movedBy(change))
}

/** These targets with [everyDay] typed by hand. Training and rest days change by as many calories, protein and fat. */
fun Targets.changedTo(everyDay: Nutrients, day: LocalDate): Targets {
    val old = this.everyDay
    fun change(of: (Nutrients) -> Long?) = (of(everyDay) ?: 0) - (of(old) ?: of(everyDay) ?: 0)
    val moved = movedTo(everyDay.energyCal ?: old.energyCal ?: 0, day)
    val protein = change { it.proteinMg }
    val fat = change { it.fatMg }
    fun Nutrients.alongside(): Nutrients {
        if (protein == 0L && fat == 0L || energyCal == null || proteinMg == null || fatMg == null) return this
        val proteinG = maxOf(0, proteinMg + protein) / 1000
        val roomForFat = maxOf(0, energyCal - proteinG * PROTEIN_CAL_PER_G) / FAT_CAL_PER_G
        return nutrientsFor(energyCal, proteinG, minOf(maxOf(0, fatMg + fat) / 1000, roomForFat), fiberMg)
    }
    return moved.copy(everyDay = everyDay, trainingDay = moved.trainingDay?.alongside(), restDay = moved.restDay?.alongside())
}

/**
 * These targets with training and rest days typed by hand. The average day follows from how many of the seven days are
 * training days, because the weekly update compares it with the calories burned. Two that are alike need no separate days.
 */
fun Targets.withDays(trainingDay: Nutrients, restDay: Nutrients, trainingDaysAWeek: Int, day: LocalDate): Targets {
    require(trainingDaysAWeek in 1..7) { "a week has 1 to 7 training days" }
    if (trainingDay == restDay) return Targets(day, trainingDay, null, null)
    fun average(of: (Nutrients) -> Long?): Long {
        val week = (of(trainingDay) ?: 0) * trainingDaysAWeek + (of(restDay) ?: 0) * (7 - trainingDaysAWeek)
        return (week / 7_000.0).roundToLong()
    }
    val average = nutrientsFor(average { it.energyCal } * 1000, average { it.proteinMg }, average { it.fatMg }, everyDay.fiberMg)
    return Targets(day, average, trainingDay, restDay)
}

/** How many training days a week the average day stands for, or `null` when the numbers don't say. */
fun Targets.trainingDaysAWeek(): Int? {
    val training = trainingDay?.energyCal ?: return null
    val rest = restDay?.energyCal ?: return null
    val average = everyDay.energyCal ?: return null
    if (training == rest) return null
    return ((average - rest) * 7 / (training - rest).toDouble()).roundToLong().toInt().takeIf { it in 1..7 }
}

/** The same day with other calories. The macros move along, as they do for a weekly update. */
internal fun Nutrients.withEnergy(energyCal: Long): Nutrients = copy(energyCal = energyCal).takingUp(energyCal - (this.energyCal ?: energyCal))

private fun Nutrients.movedBy(change: Long): Nutrients {
    val energy = energyCal ?: return this
    return copy(energyCal = maxOf(LEAST_CAL, energy + change)).takingUp(maxOf(LEAST_CAL, energy + change) - energy)
}

/**
 * Moves the macros by [change] calories, so that they still add up to the target. Less food comes off carbs, then
 * fat, down to their least. Only a target too low for that takes the last carbs, and protein at the very end.
 * A macro without a target stays without one.
 */
private fun Nutrients.takingUp(change: Long): Nutrients {
    if (carbsMg == null) return this
    if (change >= 0) return copy(carbsMg = (carbsMg + change * 1000 / CARBS_CAL_PER_G).toWholeGrams())
    var left = -change
    fun take(fromMg: Long?, leastG: Long, calPerG: Long): Long? {
        if (fromMg == null) return null
        val taken = minOf(left * 1000 / calPerG, maxOf(0, fromMg - leastG * 1000))
        left -= taken * calPerG / 1000
        return fromMg - taken
    }
    val someCarbs = take(carbsMg, LEAST_CARBS_G, CARBS_CAL_PER_G)
    val fat = take(fatMg, LEAST_FAT_G, FAT_CAL_PER_G)
    val carbs = take(someCarbs, 0, CARBS_CAL_PER_G)
    val protein = take(proteinMg, 0, PROTEIN_CAL_PER_G)
    return copy(proteinMg = protein?.toWholeGrams(), carbsMg = carbs?.toWholeGrams(), fatMg = fat?.toWholeGrams())
}

private fun Long.toWholeGrams() = (this / 1000.0).roundToLong() * 1000

val WEEKLY_TARGETS = Automation(
    id = "weekly-targets",
    label = "Weekly calorie update",
    description = "Once a week, moves your daily calories to fit what you really burn.",
    usual = AutoMode.DO_IT,
)

/** Whether the targets need changing this week. */
sealed interface TargetCheck {
    /** No phase or no targets yet. */
    data object NotSetUp : TargetCheck

    /** The owner turned [WEEKLY_TARGETS] off. */
    data object Off : TargetCheck

    /** In a [LifePause] what the owner eats and weighs says little, so the targets wait until it is over. */
    data object OnHold : TargetCheck

    /** Already set or updated this week. The next look is on [next]. */
    data class Later(val next: LocalDate) : TargetCheck

    /** Too little logged. The targets stay as they are. */
    data class TooLittleData(val weeks: List<LoggedWeek>) : TargetCheck

    data class OnTrack(val burned: Burned) : TargetCheck

    /**
     * @property atLeast true when the pace would need less food than [LEAST_CAL].
     * @property waits why it needs a yes, or `null` when the app may apply it by itself.
     */
    data class Update(
        val old: Targets,
        val new: Targets,
        val burned: Burned,
        val weeklyChangeG: Long,
        val atLeast: Boolean,
        val waits: Waits?,
    ) : TargetCheck

    enum class Waits {
        /** The owner wants to be asked. */
        CHOSEN,

        /** Large enough to be a gap in the food log. */
        BIG,

        /** Last week has days that look low, and the owner hasn't said yet whether everything was logged. */
        LOW_DAYS,

        /** The owner undid the last update, and still has the targets from before it. */
        UNDONE,
    }
}

/**
 * Looks once a week, from the owner's first day of the week, at whether the targets still fit. Changes nothing.
 *
 * On [AutoMode.DO_IT] it goes by what was known on that first day, so targets that fit on Monday don't move by themselves
 * on Thursday. Only when that was too little does it look again each day.
 */
fun Reader.checkTargets(today: LocalDate, weekStartsOn: WeekStart): TargetCheck {
    val mode = modeOf(WEEKLY_TARGETS)
    if (mode == AutoMode.OFF) return TargetCheck.Off
    val goal = inForce(GOAL, today)?.data ?: return TargetCheck.NotSetUp
    val old = inForce(TARGETS, today)?.data ?: return TargetCheck.NotSetUp
    val oldEnergy = old.everyDay.energyCal ?: return TargetCheck.NotSetUp
    if (lifePause() != null) return TargetCheck.OnHold
    val week = today.weekStart(weekStartsOn)
    if (old.effectiveFrom >= week) return TargetCheck.Later(week.plusWeeks(1))

    val check = (if (mode == AutoMode.DO_IT) burned(week).takeIf { it.estimate != null } else null) ?: burned(today)
    val burned = check.estimate ?: return TargetCheck.TooLittleData(check.weeks)
    val pace = goal.weeklyChangeG ?: usualPace(goal.phase, trendWeight(today))
    val wanted = energyFor(burned.perDayCal, pace)
    val energy = maxOf(LEAST_CAL, wanted)
    if (abs(energy - oldEnergy) < WORTH_CHANGING_CAL) return TargetCheck.OnTrack(burned)
    val waits = when {
        mode != AutoMode.DO_IT -> TargetCheck.Waits.CHOSEN
        wentBackTo(old, today) -> TargetCheck.Waits.UNDONE
        today < week.plusDays(DAYS_TO_ANSWER) && lowDays(week.minusDays(7), week.minusDays(1), today).isNotEmpty() -> TargetCheck.Waits.LOW_DAYS
        abs(energy - oldEnergy) > MOST_BY_ITSELF_CAL -> TargetCheck.Waits.BIG
        else -> null
    }
    return TargetCheck.Update(old, old.movedTo(energy, today), burned, pace, atLeast = wanted < LEAST_CAL, waits)
}

/** True while [targets] are what the owner got back by undoing the last weekly update. */
private fun Reader.wentBackTo(targets: Targets, today: LocalDate): Boolean {
    val last = automaticChanges(today, 1, WEEKLY_TARGETS).firstOrNull()?.data ?: return false
    return last.undoneAt != null && last.touched.any { change ->
        change.kind == TARGETS.name && change.before != null &&
            LabJson.decodeFromJsonElement(Targets.serializer(), change.before).copy(effectiveFrom = targets.effectiveFrom) == targets
    }
}

/** This week's update that the app applied by itself, as long as it can be undone. */
fun Reader.updatedByItself(today: LocalDate, weekStartsOn: WeekStart): PastChange? =
    automaticChanges(today, 1, WEEKLY_TARGETS).firstOrNull { it.canUndo && it.data.byItself && it.data.day >= today.weekStart(weekStartsOn) }

/** The latest trend weight, or the latest weigh-in when there is no trend yet. */
fun Reader.trendWeight(today: LocalDate): Long? =
    latest(WEIGHT_TREND_DAY, today)?.data?.weightG ?: latest(WEIGH_IN, today)?.data?.weightG

/** True once [weightG] has got to where a bulk or cut was heading. */
fun Goal.isReached(weightG: Long): Boolean = when (phase) {
    Goal.Phase.BULK -> goalWeightG != null && weightG >= goalWeightG
    Goal.Phase.CUT -> goalWeightG != null && weightG <= goalWeightG
    Goal.Phase.MAINTAIN -> false
}

/** Whole weeks until the goal weight at the planned pace, or `null` when it never gets there. */
fun Goal.weeksLeft(weightG: Long): Long? {
    val pace = weeklyChangeG?.takeIf { it != 0L } ?: return null
    val left = (goalWeightG ?: return null) - weightG
    return if (left == 0L || (left > 0) != (pace > 0)) null else (left + pace - (if (pace > 0) 1 else -1)) / pace
}

/**
 * Starts a phase and its targets together, on the same day. One planned for that day before is replaced.
 *
 * @param programId the lifting program to follow from then on, or `null` to leave that alone.
 * @param replaces the day of a planned phase that this one is a change of. It goes, even when the new one starts on another day.
 */
fun Editor.startPhase(goal: Goal, targets: Targets, today: LocalDate, programId: String? = null, replaces: LocalDate? = null) {
    val day = goal.effectiveFrom
    require(day == targets.effectiveFrom) { "a phase and its targets start on the same day" }
    if (replaces != null && replaces > today) cancelPhase(replaces, today)
    if (day > today) cancelPhase(day, today)
    addVersion(GOAL, goal)
    addVersion(TARGETS, targets)
    if (programId != null) if (day > today) addVersion(ACTIVE_PROGRAM, ActiveProgram(day, programId)) else follow(programId, today)
}

/** Drops a phase that hasn't started, with the targets and the program planned for the same day. */
fun Editor.cancelPhase(day: LocalDate, today: LocalDate) {
    for (kind in listOf(GOAL, TARGETS, ACTIVE_PROGRAM)) between(kind, day, day).forEach { cancelPlanned(kind, it.id, today) }
}
