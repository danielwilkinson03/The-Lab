package com.thelab.workouts.adjust

import com.thelab.core.data.AutoMode
import com.thelab.core.data.Automation
import com.thelab.core.data.Editor
import com.thelab.core.data.ExtraSets
import com.thelab.core.data.LIGHTER_WEEKS
import com.thelab.core.data.LiftTrend
import com.thelab.core.data.Muscle
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.SET_GOALS
import com.thelab.core.data.SetGoal
import com.thelab.core.data.SetGoals
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.activeProgram
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.checkLifts
import com.thelab.core.data.countsForMuscles
import com.thelab.core.data.doItself
import com.thelab.core.data.doWhenAsked
import com.thelab.core.data.doneSets
import com.thelab.core.data.easeBacks
import com.thelab.core.data.isCardio
import com.thelab.core.data.liftTrends
import com.thelab.core.data.lifePauses
import com.thelab.core.data.lighterWeeks
import com.thelab.core.data.modeOf
import com.thelab.core.data.preferences
import com.thelab.core.data.saveSetGoals
import com.thelab.core.data.setGoals
import com.thelab.core.data.weekStart
import com.thelab.core.data.workoutInProgress
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.lighter.inWords
import com.thelab.workouts.lighter.names
import com.thelab.workouts.lighter.trendText
import com.thelab.workouts.program.weeks
import com.thelab.workouts.program.withLibrary
import com.thelab.workouts.setgoals.canChangeSets
import com.thelab.workouts.setgoals.label
import com.thelab.workouts.setgoals.of
import com.thelab.workouts.setgoals.plannedWeek
import com.thelab.workouts.setgoals.timesAWeek
import com.thelab.workouts.setgoals.workingSets
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/*
 * Weekly sets that adjust themselves: once a week, one set more or fewer for a muscle that has a goal. The program
 * stays as it was written. docs/WORKOUTS.md has the rules in words.
 */

val ADJUST_SETS = Automation(
    id = "weekly-sets",
    label = "Weekly sets",
    description = "Once a week, adds or takes away a set for a muscle with a weekly set goal. It goes by your progress and how hard the sets were.",
)

/** Above this, more sets do little. An owner who wants more sets a higher goal. */
private const val MOST_SETS_A_WEEK = 20

/** The app never goes below this by itself. */
private const val LEAST_SETS_A_WEEK = 4

/** For one exercise in one workout. */
private const val MOST_IN_A_WORKOUT = 6
private const val LEAST_IN_A_WORKOUT = 2

/** So many muscles can get a set more in one week, or every workout would grow at once. */
private const val MOST_MUSCLES_UP = 3

/** A change needs this long before its effect shows. */
private const val WEEKS_BETWEEN = 2L

/**
 * What happens to the sets of one goal.
 *
 * @property before the sets a week the owner does now. @property after the sets from this week on.
 * @property goalAfter the goal goes along when it was just reached. Otherwise it is still the same one.
 * @property why one or two short sentences.
 * @property where the exercise that gets or loses the set, such as "Cable row in Upper A".
 */
internal data class GoalCheck(val goal: SetGoal, val before: Int, val after: Int, val goalAfter: Int, val why: String, val where: String?) {
    val change get() = after - before
}

/** @property blocked why nothing can be said about any muscle this week, instead of [goals]. */
internal data class SetCheck(val goals: List<GoalCheck>, val blocked: String?, val extraSets: List<ExtraSets> = emptyList()) {
    /** Only what the app decided to change itself, not a goal that includes it. */
    val changes get() = goals.filter { it.where != null }
}

/** What to change this week, or `null` when the owner has no goals. It looks at the weeks before this one, so it says the same all week. */
internal fun Reader.checkSets(today: LocalDate, library: ExerciseLibrary): SetCheck? {
    val goals = setGoals(today)?.takeIf { it.goals.isNotEmpty() } ?: return null
    fun blocked(why: String) = SetCheck(emptyList(), why)
    val thisWeek = today.weekStart(preferences().weekStartsOn)
    val lastWeek = thisWeek.minusWeeks(1)
    val program = activeProgram(today)?.data?.let { withLibrary(library, it) } ?: return blocked("You don't follow a program now, so there are no planned sets to change.")
    if (program.weeks > 1) return blocked("Your program has several weeks that differ. It already says when there are more or fewer sets, so the app leaves them alone.")
    if (activeProgram(lastWeek)?.data?.programId != program.programId) return blocked("You started this program less than a full week ago. The first check comes after a whole week with it.")
    if (lighterWeeks().any { it.day <= thisWeek.plusDays(6) && it.lastDay >= lastWeek }) return blocked("Nothing changes around a lighter week.")
    if (lifePauses().any { it.day <= today && (it.lastDay ?: today) >= lastWeek }) return blocked("Nothing changes around days on hold.")
    if (easeBacks().any { it.steps > 0 && it.day <= thisWeek.plusDays(6) && it.lastDay >= lastWeek }) return blocked("Nothing changes while you ease back in after time off.")
    if (checkLifts(today).suggestsLighterWeek && modeOf(LIGHTER_WEEKS) != AutoMode.OFF) return blocked("Several lifts are stuck at the same time. A lighter week comes first.")
    if (workoutInProgress() != null) return blocked("A workout is still going on. The check comes after it.")
    return Checker(this, goals, program, thisWeek).check()
}

/**
 * Makes this week's changes, after a yes or by itself. Once a week at most, also when the owner undid them. Returns
 * whether anything changed.
 */
internal fun Editor.adjustSets(library: ExerciseLibrary, now: OffsetDateTime, byItself: Boolean): Boolean {
    val today = now.toLocalDate()
    if (changedThisWeek(today)) return false
    val check = checkSets(today, library)?.takeIf { it.changes.isNotEmpty() } ?: return false
    val goals = setGoals(today)!!
    val new = goals.goals.map { goal -> goal.copy(sets = check.goals.first { it.goal == goal }.goalAfter) }
    val title = check.changes.joinToString { "${it.goal.label} from ${it.before} to ${it.after} sets a week" }
    val why = check.changes.joinToString(" ") { "${it.goal.label}: ${it.why}" }
    val save: Editor.() -> Unit = { saveSetGoals(new, goals.workoutsAWeek, today, check.extraSets) }
    return if (byItself) doItself(ADJUST_SETS, title, why, now, save) else doWhenAsked(ADJUST_SETS, title, why, now, save)
}

/** Also true when it was undone, because the owner answered then. */
internal fun Reader.changedThisWeek(today: LocalDate): Boolean =
    automaticChanges(today, 1, ADJUST_SETS).any { it.data.day >= today.weekStart(preferences().weekStartsOn) }

/** Goes back to the sets in the program. The goals stay as they are. */
internal fun Editor.removeExtraSets(today: LocalDate) {
    val goals = setGoals(today) ?: return
    saveSetGoals(goals.goals, goals.workoutsAWeek, today, emptyList())
}

/** A planned exercise with its place in the program. */
private class Spot(val planned: PlannedExercise, val routine: Routine, val times: Int, val extra: Int) {
    val name get() = "${planned.exercise.name} in ${routine.name}"
    val inSuperset get() = planned.superset != null

    /** The sets in its longest workout of the week, with [extra] sets a week beside the program. */
    private fun most(extra: Int) = planned.workingSets + if (extra > 0) (extra + times - 1) / times else 0

    /** The sets in its shortest workout of the week. */
    private fun least(extra: Int) = planned.workingSets - if (extra < 0) (abs(extra) + times - 1) / times else 0

    val canGrow get() = planned.canChangeSets && (extra < 0 || most(extra + 1) <= MOST_IN_A_WORKOUT)
    val canShrink get() = planned.canChangeSets && (extra > 0 || least(extra - 1) >= LEAST_IN_A_WORKOUT)

    fun with(change: Int) = (extra + change).takeIf { it != 0 }?.let { ExtraSets(planned.id, planned.exerciseId, it, planned.workingSets) }
}

/** What to do for one goal, before looking at where. */
private class Verdict(val change: Int, val why: String)

private class Checker(private val reader: Reader, private val saved: SetGoals, private val program: Program, private val thisWeek: LocalDate) {
    private val lastDay = thisWeek.minusDays(1)
    private val lifts = reader.liftTrends(lastDay)
    private val lastWeek = reader.between(WORKOUT, thisWeek.minusWeeks(1), lastDay).map { it.data }.filter { it.endedAt != null && it.doneSets.isNotEmpty() }
    private val now = program.plannedWeek(1, saved.workoutsAWeek, saved.extraSets)
    private val spots = program.routines.flatMap { routine ->
        val times = program.timesAWeek(routine, saved.workoutsAWeek)
        routine.exercises.filter { times > 0 && it.countsForMuscles }.map { Spot(it, routine, times, saved.extraSets.of(it)) }
    }

    fun check(): SetCheck {
        val verdicts = saved.goals.associateWith(::verdict).toMutableMap()
        // Those furthest from their goal go first. The others wait a week.
        val up = verdicts.filterValues { it.change > 0 }.keys.sortedByDescending { it.sets - now.of(it.muscles) }
        for (goal in up.drop(MOST_MUSCLES_UP)) verdicts[goal] = Verdict(0, "${verdicts.getValue(goal).why} It waits a week, because $MOST_MUSCLES_UP other muscles go up first.")

        var extraSets = saved.extraSets
        val places = mutableMapOf<SetGoal, String>()
        for ((goal, verdict) in verdicts.toMap()) {
            if (verdict.change == 0) continue
            val spot = spotFor(goal, verdict.change)
            if (spot == null) {
                verdicts[goal] = Verdict(0, verdict.why + if (verdict.change > 0) " No exercise in your program has room for another set." else " No exercise in your program can lose a set.")
                continue
            }
            extraSets = extraSets.filter { it.planId != spot.planned.id } + listOfNotNull(spot.with(verdict.change))
            places[goal] = spot.name
        }
        val after = program.plannedWeek(1, saved.workoutsAWeek, extraSets)
        val goals = saved.goals.map { goal ->
            val (old, new) = now.of(goal.muscles) to after.of(goal.muscles)
            // Below its goal a muscle still has a way to go, and above it the goal says nothing about these sets.
            GoalCheck(goal, old, new, if (goal.sets == old && new > 0) new else goal.sets, verdicts.getValue(goal).why, places[goal])
        }
        return SetCheck(goals, null, extraSets)
    }

    private fun verdict(goal: SetGoal): Verdict {
        fun stay(why: String) = Verdict(0, why)
        val sets = now.of(goal.muscles)
        if (saved.goals.any { it != goal && goal.muscles.containsAll(it.muscles) }) return stay("Goes along with the goals for its parts.")
        if (sets == 0) return stay("Your program has no sets for it.")
        lastChange(goal)?.let { return stay("It changed less than $WEEKS_BETWEEN weeks ago. The effect needs longer to show.") }
        val done = lastWeek.flatMap { it.doneSets }.filter { (exercise, set) -> set.type == SetType.WORKING && !exercise.isCardio && exercise.exercise.mainMuscle in goal.muscles }.map { it.second }
        missedLastWeek(goal, sets, done.size)?.let { return stay(it) }

        val here = lifts.filter { it.exercise.mainMuscle in goal.muscles }
        val (rising, stuck) = here.filter { it.goesUp } to here.mapNotNull { it.stuck }
        val effort = Effort(done)
        return when {
            here.isEmpty() -> stay("Too early to tell. It takes at least 3 workouts with the same exercise.")
            rising.isNotEmpty() && stuck.isNotEmpty() -> stay("Mixed: ${rising.names()}, but ${stuck.names()} ${isOrAre(stuck.size)} stuck.")
            stuck.isNotEmpty() -> {
                val trend = "${stuck.names()} ${isOrAre(stuck.size)} stuck: ${stuck.first().trendText().replaceFirstChar(Char::lowercase)}."
                when {
                    effort.isEasy -> stay("$trend The sets were easy${effort.text}, so try harder sets before changing how many.")
                    sets <= LEAST_SETS_A_WEEK -> stay("$trend It has few sets already.")
                    else -> Verdict(-1, "$trend One set fewer helps you recover.")
                }
            }
            rising.isEmpty() -> stay("About the same as before, so nothing points to a change.")
            effort.isTooHard -> stay("${rising.names()}, but the sets were very hard${effort.text}. That is enough for now.")
            sets > goal.sets -> stay("${rising.names()}, and it has more sets than your goal.")
            sets == goal.sets && sets >= MOST_SETS_A_WEEK -> stay("${rising.names()}. The app stops at $MOST_SETS_A_WEEK sets a week by itself.")
            else -> Verdict(1, "${rising.names()}${effort.text}.")
        }
    }

    /** Why last week says too little, or `null` when it was done as planned. */
    private fun missedLastWeek(goal: SetGoal, sets: Int, done: Int): String? {
        // One that is next in line has no fixed week, so its workouts are counted instead, and the sets in those.
        val planned = if (program.order == Program.Order.WEEKDAYS) sets else {
            val expected = saved.workoutsAWeek ?: program.routines.size
            val workouts = lastWeek.count { it.programId == program.programId }
            if (workouts < expected) return "You did $workouts of $expected workouts last week, so it says too little."
            lastWeek.sumOf { workout -> program.setsIn(workout, goal.muscles) }
        }
        return when {
            done == 0 -> "It wasn't trained last week."
            done * 10 < planned * 9 -> "You did $done of $planned sets last week, so it says too little."
            else -> null
        }
    }

    private fun Program.setsIn(workout: Workout, muscles: List<Muscle>): Int =
        routines.firstOrNull { it.id == workout.routineId }?.exercises.orEmpty().filter { it.exercise.mainMuscle in muscles && it.countsForMuscles }.sumOf { it.workingSets }

    /** The last week in which the app's sets for this goal changed, if that is too short ago. An undo is a change too. */
    private fun lastChange(goal: SetGoal): LocalDate? {
        val ids = spots.filter { it.planned.exercise.mainMuscle in goal.muscles }.map { it.planned.id }.toSet()
        var before = 0
        var changed: LocalDate? = null
        for ((_, _, version) in reader.all(SET_GOALS)) {
            val extra = version.extraSets.filter { it.planId in ids }.sumOf { it.sets }
            if (extra != before) changed = version.effectiveFrom
            before = extra
        }
        return changed?.takeIf { ChronoUnit.DAYS.between(it.weekStart(reader.preferences().weekStartsOn), thisWeek) < 7 * WEEKS_BETWEEN }
    }

    private fun spotFor(goal: SetGoal, change: Int): Spot? {
        val here = spots.filter { it.planned.exercise.mainMuscle in goal.muscles }
        val stuck = lifts.filter { it.stuck != null }.map { it.exerciseId }
        // First take back what the app did before, so that it stays close to the program.
        return if (change > 0) here.filter { it.canGrow }.minWithOrNull(compareBy({ it.extra >= 0 }, { it.inSuperset }, { it.planned.workingSets + it.extra }))
        else here.filter { it.canShrink }.minWithOrNull(compareBy({ it.extra <= 0 }, { it.planned.exerciseId !in stuck }, { -it.planned.workingSets - it.extra }))
    }
}

/** How hard the sets were, from the reps in reserve and the reps that were missed. */
private class Effort(sets: List<WorkoutSet>) {
    private val withReserve = sets.filter { it.rirTenths != null }

    /** Reps left on average, in tenths. `null` when fewer than half of the sets say. */
    private val left = if (withReserve.isEmpty() || withReserve.size * 2 < sets.size) null else withReserve.map { it.rirTenths!! }.average()
    private val wanted = withReserve.mapNotNull { it.plan?.rirTenths }.let { if (it.isEmpty()) null else it.average() }
    private val missed = sets.count { set -> set.plan?.repsMin?.let { (set.reps ?: return@let false) < it } == true }

    /** A third of the sets fell short, or there was at least one rep less left than planned. */
    val isTooHard = missed > 0 && missed * 3 >= sets.size || left != null && (if (wanted == null) left < 5 else left <= wanted - 10)

    val isEasy = left != null && missed == 0 && left >= (if (wanted == null) 40.0 else wanted + 15)

    /** ", with about 2 reps left", or nothing when it isn't known. */
    val text = left?.let { Math.round(it / 10) }?.let { ", with about ${if (it == 1L) "1 rep" else "$it reps"} left" }.orEmpty()
}

private fun isOrAre(count: Int) = if (count == 1) "is" else "are"

/** Such as "Bench press and Cable fly are going up". */
private fun List<LiftTrend>.names(): String = map { it.exercise.name }.inWords() + " ${isOrAre(size)} going up"
