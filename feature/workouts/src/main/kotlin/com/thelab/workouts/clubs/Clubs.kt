package com.thelab.workouts.clubs

import com.thelab.core.data.Best
import com.thelab.core.data.BestSet
import com.thelab.core.data.LiftSession
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.finishedWorkouts
import com.thelab.core.data.liftSessions
import com.thelab.core.data.preferences
import com.thelab.core.data.sessions
import com.thelab.core.data.shown
import com.thelab.core.data.toGrams
import com.thelab.workouts.gym.PlateCount
import com.thelab.workouts.gym.PlateSetup
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/*
 * Plate clubs: how many of the largest plates a lift has on each side of the bar. Worked out from finished workouts each
 * time, and never saved. docs/WORKOUTS.md has the rules in words.
 */

/**
 * A lift that has clubs.
 *
 * @property ids the exercises that count for it: the lift itself, and versions of it that aren't easier.
 * @property big whether it is named before it was ever done.
 */
internal enum class ClubLift(val label: String, val big: Boolean, val ids: List<String>) {
    BENCH("Bench press", true, listOf("std-barbell-bench-press", "std-paused-bench-press")),
    SQUAT("Squat", true, listOf("std-barbell-squat", "std-low-bar-squat", "std-paused-squat")),
    DEADLIFT("Deadlift", true, listOf("std-deadlift", "std-sumo-deadlift", "std-paused-deadlift")),
    PRESS("Overhead press", true, listOf("std-barbell-overhead-press")),
    INCLINE("Incline bench press", false, listOf("std-incline-barbell-bench-press")),
    CLOSE_GRIP("Close-grip bench press", false, listOf("std-close-grip-bench-press")),
    FRONT_SQUAT("Front squat", false, listOf("std-front-squat")),
    TRAP_BAR("Trap bar deadlift", false, listOf("std-trap-bar-deadlift")),
    ROMANIAN("Romanian deadlift", false, listOf("std-romanian-deadlift")),
    ROW("Barbell row", false, listOf("std-barbell-row", "std-pendlay-row")),
    HIP_THRUST("Hip thrust", false, listOf("std-barbell-hip-thrust")),
}

private val WeightUnit.bar get() = if (this == WeightUnit.LB) 45 else 20
internal val WeightUnit.plate get() = if (this == WeightUnit.LB) 45 else 20

/** The bar with [plates] on each side: 135, 225, 315 lb, or 60, 100, 140 kg. */
internal fun WeightUnit.clubWeight(plates: Int): Int = bar + 2 * plate * plates

/** Goes by the number as it is shown, so that "225 lb" is never just short of 225 lb. */
private fun WeightUnit.clubOf(grams: Long): Int =
    (shown(grams) - BigDecimal(bar)).divideToIntegralValue(BigDecimal(2 * plate)).toInt().coerceAtLeast(0)

/**
 * Where a lift is.
 *
 * @property best the highest there is: the estimated max, or the heaviest set where that is higher or no estimate.
 * @property plates how many on each side, 0 before the first.
 * @property since when it first got there. `null` before the first plate.
 * @property lifted whether that weight itself was lifted, and isn't only an estimate.
 * @property exerciseId the one that [best] was done with.
 */
internal data class Standing(val lift: ClubLift, val best: BestSet, val plates: Int, val since: LocalDate?, val lifted: Boolean, val unit: WeightUnit, val exerciseId: String) {
    val nextWeight = unit.clubWeight(plates + 1)

    /** In whole pounds or kilograms, rounded up, so never 0. */
    val toGo: Int = (BigDecimal(nextWeight) - unit.shown(best.value)).setScale(0, RoundingMode.CEILING).toInt()

    /** From the last plate to the next one, and to the first one from the empty bar. */
    val share: Float = ((unit.shown(best.value).toFloat() - unit.clubWeight(plates)) / (2 * unit.plate)).coerceIn(0f, 1f)

    /** The bar as it is loaded for this club. */
    val setup: PlateSetup
        get() {
            fun grams(weight: Int) = unit.toGrams(BigDecimal(weight))
            val each = if (plates == 0) emptyList() else listOf(PlateCount(grams(unit.plate), plates))
            return PlateSetup(grams(unit.clubWeight(plates)), grams(unit.bar), each, oneEnd = false, hasBar = true, unit)
        }
}

/** `null` when there is no set with a weight. Without [withMax] only the weights that were really lifted count. */
internal fun ClubLift.standing(sessions: List<LiftSession>, unit: WeightUnit, withMax: Boolean): Standing? {
    // Oldest first, and the real weight first, so that these win when an estimate only says the same.
    val tops = sessions.sortedBy { it.workout.at.toInstant() }
        .flatMap { listOfNotNull(it.top(Best.WEIGHT), if (withMax) it.top(Best.ESTIMATED_MAX) else null) }
        // Someone can change how an exercise is tracked. Added weight on a bodyweight one is no weight on a bar.
        .filter { it.tracking == Tracking.WEIGHT_REPS }
    val best = tops.maxByOrNull { it.value } ?: return null
    val plates = unit.clubOf(best.value)
    val there = tops.filter { unit.clubOf(it.value) >= plates }
    val exercise = sessions.first { it.workoutId == best.workoutId && it.sets.any { (_, set) -> set.id == best.set.id } }.sets.first().first
    return Standing(this, best, plates, there.first().day.takeIf { plates > 0 }, there.any { it.best == Best.WEIGHT }, unit, exercise.exerciseId)
}

/** Every lift that was done, in the order of [ClubLift]. */
internal fun Reader.standings(withMax: Boolean): List<Standing> {
    val byExercise = finishedWorkouts(Int.MAX_VALUE).sessions()
    val unit = preferences().weightUnit
    return ClubLift.entries.mapNotNull { lift -> lift.standing(lift.ids.flatMap { byExercise[it].orEmpty() }, unit, withMax) }
}

/** The lift that this exercise counts for. */
internal fun Reader.standingWith(exerciseId: String, withMax: Boolean): Standing? =
    ClubLift.entries.find { exerciseId in it.ids }?.let { lift -> lift.standing(lift.ids.flatMap(::liftSessions), preferences().weightUnit, withMax) }

/** The clubs that [workout] reached and no earlier workout did. It works for one that is still going on. */
internal fun Reader.newClubs(workout: Record<Workout>, withMax: Boolean): List<Standing> {
    val now = listOf(workout).sessions()
    val unit = preferences().weightUnit
    return ClubLift.entries.mapNotNull { lift ->
        val standing = lift.standing(lift.ids.flatMap { now[it].orEmpty() }, unit, withMax)?.takeIf { it.plates > 0 } ?: return@mapNotNull null
        val before = lift.ids.flatMap(::liftSessions).filter { it.workoutId != workout.id && it.workout.at.toInstant() < workout.data.at.toInstant() }
        standing.takeIf { it.plates > (lift.standing(before, unit, withMax)?.plates ?: 0) }
    }
}
