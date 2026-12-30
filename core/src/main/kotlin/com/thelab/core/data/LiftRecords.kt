package com.thelab.core.data

import java.time.LocalDate

/*
 * Records, estimated maxes and weekly sets, all worked out from finished workouts each time they are shown. Nothing
 * here is saved, so correcting an old set also corrects every record. docs/WORKOUTS.md has the rules in words.
 */

/** Above this many reps, an estimated max says more about endurance than about strength. */
private const val MOST_REPS_TENTHS = 120L

/**
 * The most that could probably be lifted once, by Brzycki's formula: weight × 36 / (37 − reps). Reps in reserve count
 * as reps, because they could have been done. `null` after more than 12 reps, where an estimate would be a guess.
 */
fun estimatedMaxG(weightG: Long, reps: Long, rirTenths: Long? = null): Long? {
    val tenths = reps * 10 + (rirTenths ?: 0)
    if (weightG <= 0 || reps <= 0 || tenths > MOST_REPS_TENTHS) return null
    val divisor = 370 - tenths
    return (weightG * 360 + divisor / 2) / divisor
}

/** Also `null` for a set that isn't a working set of its own, and where the body is part of the weight. */
fun WorkoutSet.estimatedMaxG(tracking: Tracking): Long? {
    if (!counts || tracking != Tracking.WEIGHT_REPS) return null
    return estimatedMaxG(weightG ?: return null, reps ?: return null, rirTenths)
}

/** Done, and a set of its own: not a warm-up, and not the rest of the set before it. */
private val WorkoutSet.counts get() = doneAt != null && type == SetType.WORKING

/** What there can be a record in. A higher number is always better. */
enum class Best {
    ESTIMATED_MAX,
    /** On a bodyweight exercise this is what was added, 0 for nothing, or negative for help. */
    WEIGHT,
    /** Only where there is no weight to compare: bodyweight without help, or a band. */
    REPS,
    TIME,
    DISTANCE;

    /** Grams, reps, seconds or centimeters. `null` when the set has none, or doesn't count. */
    fun of(set: WorkoutSet, tracking: Tracking): Long? {
        if (!set.counts) return null
        val repsDone = set.reps?.takeIf { it > 0 }
        val byReps = tracking == Tracking.WEIGHT_REPS || tracking == Tracking.BODYWEIGHT_REPS
        if (byReps && repsDone == null) return null // A lift that failed.
        return when (this) {
            ESTIMATED_MAX -> set.estimatedMaxG(tracking)
            WEIGHT -> if (tracking == Tracking.BODYWEIGHT_REPS) set.weightG ?: 0 else set.weightG?.takeIf { it > 0 }
            REPS -> repsDone.takeIf { tracking == Tracking.BODYWEIGHT_REPS && (set.weightG ?: 0) >= 0 || tracking == Tracking.WEIGHT_REPS && (set.weightG ?: 0) == 0L }
            TIME -> set.seconds?.takeIf { it > 0 && (tracking == Tracking.TIME || tracking == Tracking.DISTANCE_TIME && set.distanceCm == null) }
            DISTANCE -> set.distanceCm?.takeIf { it > 0 && tracking == Tracking.DISTANCE_TIME }
        }
    }
}

/** One exercise in one finished workout, with only the sets that were done. */
data class LiftSession(val workoutId: String, val workout: Workout, val sets: List<Pair<WorkoutExercise, WorkoutSet>>) {
    /** The best set for [best]: the first one, if several are equal. */
    fun top(best: Best): BestSet? = sets
        .mapNotNull { (exercise, set) -> best.of(set, exercise.exercise.tracking)?.let { BestSet(best, it, set, exercise.exercise.tracking, workoutId, workout.day) } }
        .maxByOrNull { it.value }
}

/** @property value in the unit of [best]. */
data class BestSet(val best: Best, val value: Long, val set: WorkoutSet, val tracking: Tracking, val workoutId: String, val day: LocalDate)

/** Every time this exercise was done in a finished workout, newest first. */
fun Reader.liftSessions(exerciseId: String): List<LiftSession> =
    workoutsWith(exerciseId, Int.MAX_VALUE).sessions()[exerciseId].orEmpty()

/** Finished workouts, newest first. */
fun Reader.finishedWorkouts(limit: Int): List<Record<Workout>> = newestWith(WORKOUT, "", limit, without = "\"ended_at\":null")

/** Sorts workouts by exercise, keeping their order. An exercise that has no done sets isn't there. */
fun List<Record<Workout>>.sessions(): Map<String, List<LiftSession>> =
    flatMap { (id, _, workout) ->
        workout.doneSets.groupBy { (exercise, _) -> exercise.exerciseId }.map { (exerciseId, sets) -> exerciseId to LiftSession(id, workout, sets) }
    }.groupBy({ it.first }, { it.second })

/** The record for everything there is one for. The first time counts when it was reached again later. */
fun List<LiftSession>.records(): List<BestSet> = tops().filterNot { it.best == Best.WEIGHT && it.value == 0L } // Only ever done with nothing added.

private fun List<LiftSession>.tops(): List<BestSet> = Best.entries.mapNotNull { best ->
    // Newest first, so the first time is the last of the equals.
    mapNotNull { it.top(best) }.asReversed().maxByOrNull { it.value }
}

/**
 * The sets that no other set beats in both weight and reps, heaviest first: the most reps done at each weight or
 * more. Reps in reserve don't count here, because these were really done.
 */
fun List<LiftSession>.bestAtEachWeight(): List<BestSet> {
    val oldestFirst = asReversed().flatMap { session ->
        session.sets.mapNotNull { (exercise, set) ->
            val tracking = exercise.exercise.tracking
            Best.WEIGHT.of(set, tracking)?.takeIf { set.reps != null }?.let { BestSet(Best.WEIGHT, it, set, tracking, session.workoutId, session.workout.day) }
        }
    }
    var most = 0L
    return oldestFirst.sortedWith(compareByDescending<BestSet> { it.value }.thenByDescending { it.set.reps }).filter { best ->
        (best.set.reps!! > most).also { if (it) most = best.set.reps }
    }
}

/**
 * Which sets of a workout beat every earlier workout, by the id of the set. Within the workout only its best set
 * is one. The first time an exercise is done sets no record, because there is nothing to beat. It works for a workout
 * that is still going on too.
 */
fun Reader.newRecords(workoutId: String, workout: Workout): Map<String, List<Best>> =
    workout.doneSets.map { (exercise, _) -> exercise.exerciseId }.distinct()
        .flatMap { workout.recordsIn(it, toBeat(workoutId, workout, it)) }
        .groupBy({ it.now.set.id }, { it.now.best })

/** A set that beat everything [before] its workout. */
data class NewRecord(val now: BestSet, val before: BestSet)

/** The best of all workouts before this one, for each thing there can be a record in. Reads the whole past of an exercise, so keep it while a workout goes on. */
fun Reader.toBeat(workoutId: String, workout: Workout, exerciseId: String): List<BestSet> =
    liftSessions(exerciseId).filter { it.workoutId != workoutId && it.workout.isBefore(workout) }.tops()

/** The records this workout has set in one exercise, given what there was [toBeat]. */
fun Workout.recordsIn(exerciseId: String, toBeat: List<BestSet>): List<NewRecord> =
    bestsIn(exerciseId).mapNotNull { now -> toBeat.firstOrNull { it.best == now.best && now.value > it.value }?.let { NewRecord(now, it) } }

/** This workout's own best sets of one exercise. */
fun Workout.bestsIn(exerciseId: String): List<BestSet> =
    LiftSession("", this, doneSets.filter { (exercise, _) -> exercise.exerciseId == exerciseId }).let { session -> Best.entries.mapNotNull(session::top) }

private fun Workout.isBefore(other: Workout) = compareValuesBy(this, other, { it.day }, { it.at.toInstant() }) < 0

/** @property main sets where it was the main muscle. @property helping sets of other exercises that also work it. */
data class MuscleSets(val main: Int, val helping: Int)

/**
 * Working sets for each muscle in finished workouts, both days included. Every set counts once as [MuscleSets.main],
 * so those add up to the number of sets that were logged. Cardio and carries aren't lifting sets, and don't count.
 */
fun Reader.muscleSets(from: LocalDate, to: LocalDate): Map<Muscle, MuscleSets> =
    between(WORKOUT, from, to).map { it.data }.filter { it.endedAt != null }.muscleSets()

/** The same for these workouts, whether they are finished or not. */
internal fun List<Workout>.muscleSets(): Map<Muscle, MuscleSets> {
    val exercises = flatMap { it.doneSets }
        .filter { (exercise, set) -> set.type == SetType.WORKING && exercise.countsForMuscles }
        .map { (exercise, _) -> exercise.exercise }
    val main = exercises.groupingBy { it.mainMuscle }.eachCount()
    val helping = exercises.flatMap { it.otherMuscles }.groupingBy { it }.eachCount()
    return (main.keys + helping.keys).associateWith { MuscleSets(main[it] ?: 0, helping[it] ?: 0) }
}
