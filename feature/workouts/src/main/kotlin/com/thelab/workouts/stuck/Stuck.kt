package com.thelab.workouts.stuck

import com.thelab.core.data.AutoMode
import com.thelab.core.data.Automation
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Editor
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.PastChange
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.StuckLift
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.activeProgram
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.doWhenAsked
import com.thelab.core.data.easeBack
import com.thelab.core.data.lifePause
import com.thelab.core.data.lighterWeek
import com.thelab.core.data.modeOf
import com.thelab.core.data.preferences
import com.thelab.core.data.programs
import com.thelab.core.data.saveProgram
import com.thelab.core.data.stalledLifts
import com.thelab.core.data.workoutsWith
import com.thelab.core.ui.asName
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.core.ui.textWithin
import com.thelab.workouts.gym.text
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.library.LibraryExercise
import com.thelab.workouts.lighter.QUIET_DAYS
import com.thelab.workouts.lighter.text
import com.thelab.workouts.program.swapped
import com.thelab.workouts.session.HELPERS
import com.thelab.workouts.session.newWorkout
import com.thelab.workouts.session.swapsFor
import java.time.LocalDate
import java.time.OffsetDateTime

/*
 * What to change when one lift hasn't moved for weeks: other reps, or a close variation. Plain functions of saved data.
 * Only a yes from the owner changes the program. docs/WORKOUTS.md has the rules in words.
 */

/** It changes the program, so there is no "Do it". */
val STUCK_LIFTS = Automation(
    id = "stuck-lifts",
    label = "Stuck lifts",
    description = "Suggests other reps or a close variation when a lift hasn't moved for weeks.",
    modes = listOf(AutoMode.ASK, AutoMode.OFF),
)

/** Reps that were different this long ago at most were tried lately, so another exercise comes first. */
private const val TRIED_DAYS = 84L

/**
 * One change to a program.
 *
 * @property button what it does, such as "Change to 5–8 reps".
 * @property title the same for the list of automatic changes, with the old and the new.
 * @property why what it is good for, and what to start with.
 * @property planned each exercise of the program that changes, before and after.
 */
internal data class Fix(val button: String, val title: String, val why: String, val planned: Map<PlannedExercise, PlannedExercise>)

/**
 * @property name with the workout it is in, when the program has the exercise in other places too.
 * @property fixes one or two, best first.
 */
internal data class StuckNews(val lift: StuckLift, val name: String, val programId: String, val fixes: List<Fix>)

/** @property justChanged what the owner said yes to today, which can still be undone. */
internal data class AllStuck(val lifts: List<StuckNews>, val justChanged: PastChange?, val unit: WeightUnit)

/**
 * Every lift to bring up, with what to do about it. None when the owner turned it off, or while a lighter week is going on
 * or planned: that comes first. It also waits while everything is on hold, and on the way back after time off.
 */
internal fun Reader.stuckNews(today: LocalDate, now: OffsetDateTime, library: ExerciseLibrary): AllStuck {
    val changes = automaticChanges(today, 20, STUCK_LIFTS)
    val justChanged = changes.firstOrNull { it.data.day == today && it.canUndo }
    val unit = preferences().weightUnit
    val program = activeProgram(today)?.data
    val waits = lighterWeek(today) != null || easeBack(today) != null || lifePause() != null
    if (program == null || modeOf(STUCK_LIFTS) == AutoMode.OFF || waits) return AllStuck(emptyList(), justChanged, unit)
    val undone = changes.filter { change -> change.data.undoneAt?.let { it.toLocalDate() > today.minusDays(QUIET_DAYS) } == true }.map { it.data.title }
    val cutting = inForce(GOAL, today)?.data?.phase == Goal.Phase.CUT
    val lifts = stalledLifts(today)
        // Holding on to a weight while eating less is going well.
        .filter { it.dropped || !cutting }
        .mapNotNull { lift -> program.places.firstOrNull { (_, planned) -> planned.id == lift.planId && planned.isLike(lift) }?.let { lift to it } }
        // Two places with the same goal go up together, so they change together.
        .groupBy { (lift, place) -> lift.exerciseId to place.second.goals }.values
        .map { same -> news(program, same.map { it.first }, program.places.filter { place -> same.any { it.second == place } }, today, now, library) }
    return AllStuck(lifts.filter { news -> news.fixes.isNotEmpty() && undone.none { it.startsWith("${news.name}: ") } }, justChanged, unit)
}

private val Program.places: List<Pair<Routine, PlannedExercise>> get() = routines.flatMap { routine -> routine.exercises.map { routine to it } }

private val PlannedExercise.goals: List<Pair<Long?, Long?>> get() = sets.filter { it.type == SetType.WORKING }.map { it.repsMin to it.repsMax }.distinct()

/**
 * Whether the program still says what [lift] was done with. If not, it was changed since. Where the program names the
 * weight, that decides whether the lift moves.
 */
private fun PlannedExercise.isLike(lift: StuckLift): Boolean =
    exerciseId == lift.exerciseId && sets.none { it.weightG != null || it.percentTenths != null } &&
        lift.now.all { set -> set.plan?.let { it.repsMin to it.repsMax } in goals }

private fun Reader.news(
    program: Program, lifts: List<StuckLift>, places: List<Pair<Routine, PlannedExercise>>, today: LocalDate, now: OffsetDateTime, library: ExerciseLibrary,
): StuckNews {
    val lift = lifts.first()
    val planned = places.map { it.second }
    val elsewhere = program.places.any { (_, other) -> other.exerciseId == lift.exerciseId && other !in planned }
    val name = lift.name + if (elsewhere) " in ${places.map { it.first.name }.distinct().joinToString(" and ")}" else ""
    val reps = otherReps(program, name, lift, planned, now, library)
    val swap = variation(program, name, lift, planned, today, now, library)
    val hasGoal = get(EXERCISE_SETTINGS, lift.exerciseId)?.data?.goal != null
    // The owner wants to get better at exactly this lift.
    val swapFirst = !hasGoal && triedOtherReps(lift, planned.first(), today)
    return StuckNews(lift, name, program.programId, if (swapFirst) listOfNotNull(swap, reps) else listOfNotNull(reps, swap))
}

private fun Reader.triedOtherReps(lift: StuckLift, planned: PlannedExercise, today: LocalDate): Boolean =
    workoutsWith(lift.exerciseId, limit = 50).map { it.data }.filter { it.day >= today.minusDays(TRIED_DAYS) }.any { workout ->
        workout.exercises.filter { it.planId == planned.id && it.exerciseId == lift.exerciseId }
            .any { done -> done.sets.any { set -> set.type == SetType.WORKING && set.doneAt != null && set.plan?.let { it.repsMin to it.repsMax !in planned.goals } == true } }
    }

/**
 * Fewer reps with more weight, or the other way around. Small exercises get more reps instead of a heavy weight. `null`
 * without one range for every set, because another scheme is there for a reason, and without a weight to change with it.
 */
internal fun newRange(exercise: Exercise, least: Long, most: Long): LongRange {
    val sum = least + most
    if (exercise.otherMuscles.none { it in HELPERS }) return if (sum <= 22) 12L..15L else 8L..12L
    return if (sum >= 17) 5L..8L else if (sum > 14) 4L..6L else 8L..12L
}

private fun Reader.otherReps(program: Program, name: String, lift: StuckLift, planned: List<PlannedExercise>, now: OffsetDateTime, library: ExerciseLibrary): Fix? {
    val (least, most) = planned.first().goals.singleOrNull() ?: return null
    if (least == null || most == null || lift.tracking != Tracking.WEIGHT_REPS || lift.now.any { (it.weightG ?: 0) <= 0 }) return null
    val new = newRange(planned.first().exercise, least, most)
    val changed = planned.associateWith { old ->
        old.copy(sets = old.sets.map { if (it.type == SetType.WORKING) it.copy(repsMin = new.first, repsMax = new.last) else it })
    }
    val (weight, reps) = start(program, changed.values.first(), now, library)
    val fewer = new.last < most
    val before = lift.now.maxOf { it.weightG!! }
    // The gym may not have a weight in between.
    val fits = weight != null && if (fewer) weight > before else weight < before
    val start = if (!fits || reps == null) "" else " Start with about ${preferences().weightUnit.text(weight)} for $reps reps."
    val how = if (fewer) "Fewer reps with more weight" else "More reps with less weight"
    return Fix("Change to ${text(new.first, new.last)} reps", "$name: ${text(new.first, new.last)} reps instead of ${text(least, most)}", "$how is a new challenge for the same lift.$start", changed)
}

private fun Reader.variation(
    program: Program, name: String, lift: StuckLift, planned: List<PlannedExercise>, today: LocalDate, now: OffsetDateTime, library: ExerciseLibrary,
): Fix? {
    val last = workoutsWith(lift.exerciseId, limit = 1).firstOrNull()?.data ?: return null
    val inProgram = program.places.map { it.second.exerciseId }.toSet()
    val old = planned.first()
    val alone = WorkoutExercise("stuck-lift", old.id, old.exerciseId, library.find(this, old.exerciseId)?.exercise ?: old.exercise, null, null, null, emptyList())
    val new = swapsFor(alone, last.copy(exercises = listOf(alone)), library.all(this, today), today).firstOrNull { it.id !in inProgram && it.exercise.isAsGoodAs(alone.exercise) } ?: return null
    val changed = planned.associateWith { it.swapped(new) }
    val (weight, reps) = start(program, changed.values.first(), now, library)
    val start = if (weight == null || reps == null) " Pick the weight the first time you do it." else " Start with about ${preferences().weightUnit.text(weight)} for $reps reps."
    return Fix("Swap for ${new.exercise.name}", "$name: ${new.exercise.name} instead", "${new.exercise.name} trains the same muscles in a slightly different way.$start", changed)
}

/** The same way to count, and with a weight that can go up in steps. */
private fun Exercise.isAsGoodAs(old: Exercise) = tracking == old.tracking && (equipment !in setOf(Equipment.BAND, Equipment.OTHER) || equipment == old.equipment)

/** The first weight and reps that the next workout would fill in for [planned]. */
private fun Reader.start(program: Program, planned: PlannedExercise, now: OffsetDateTime, library: ExerciseLibrary): Pair<Long?, Long?> {
    val workout = newWorkout(program.programId, Routine("stuck-lift", "Example", listOf(planned.copy(superset = null))), now, library)
    val set = workout.exercises.single().sets.firstOrNull { it.type == SetType.WORKING }
    return set?.weightG to set?.reps
}

private fun text(least: Long, most: Long) = if (least == most) "$least" else "$least–$most"

/**
 * Makes the change from [today] on, and lists it with the automatic changes. Returns false when the program was changed
 * in the meantime, and then changes nothing.
 */
internal fun Editor.take(news: StuckNews, fix: Fix, today: LocalDate, now: OffsetDateTime): Boolean {
    val program = programs(today).firstOrNull { it.data.programId == news.programId }?.data ?: return false
    if (!program.places.map { it.second }.containsAll(fix.planned.keys)) return false
    val changed = program.copy(routines = program.routines.map { routine -> routine.copy(exercises = routine.exercises.map { fix.planned[it] ?: it }) })
    return doWhenAsked(STUCK_LIFTS, fix.title, "It was ${news.lift.sinceText(today).replaceFirstChar(Char::lowercase)}.", now) { saveProgram(changed, today) }
}

/** Such as "No better in the 4 workouts since Tue, Mar 4". */
internal fun StuckLift.sinceText(today: LocalDate) = "No better in the ${workouts - 1} workouts since ${beforeOn.textWithin(today)}"

internal const val WHAT_STAYS =
    "Your history stays, and so does the rest of your program. The change counts from your next workout, and you can undo it here today or later in Settings, under Automatic changes."

/** The page for Claude, or `null` when there is nothing on it. */
internal fun AllStuck.forClaude(today: LocalDate): String? {
    if (lifts.isEmpty()) return null
    return askClaudeText(
        "How do I get ${if (lifts.size == 1) "this lift" else "these lifts"} moving again? As of ${today.inFull()}:",
        *lifts.flatMap { (lift, name, _, fixes) ->
            listOf(
                "- ${name.asName(200)}: no better in ${lift.workouts - 1} workouts, from ${lift.before.text(lift.tracking, unit)} on ${lift.beforeOn.inFull()} " +
                    "to ${lift.now.text(lift.tracking, unit)} on ${lift.nowOn.inFull()}",
                "  The app suggests: ${fixes.joinToString(", or ") { it.button.replaceFirstChar(Char::lowercase).asName(200) }}",
            )
        }.toTypedArray(),
    )
}
