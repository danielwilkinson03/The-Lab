package com.thelab.workouts.timer

import android.content.Context
import com.thelab.core.OnePerApp
import com.thelab.core.data.Automation
import com.thelab.core.data.AutoMode
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Editor
import com.thelab.core.data.PastChange
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Reader
import com.thelab.core.data.SetType
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.doItself
import com.thelab.core.data.doWhenAsked
import com.thelab.core.data.goesOn
import com.thelab.core.data.isLighter
import com.thelab.core.data.modeOf
import com.thelab.core.data.programs
import com.thelab.core.data.workoutsWith
import com.thelab.workouts.library.changeSettings
import com.thelab.workouts.program.changePlanned
import com.thelab.workouts.session.timeText
import com.thelab.workouts.timebox.secondsToDo
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime

/*
 * Rest times that learn from how the sets went. Only from what was logged: the reps, and the time that really passed
 * between two sets, which can be very different from what the timer said.
 */

val REST_TIMES = Automation(
    "rest-times", "Rest times",
    "Makes rest longer when your reps drop off between sets, and shorter when you're clearly ready. Checks this after every workout. A rest your program sets only changes if you say so.",
)

/** Workouts in a row that have to say the same, so that one odd day changes nothing. */
private const val TO_GO_UP = 2
private const val TO_GO_DOWN = 3

/** How far back to look, in workouts with the exercise and in days. */
private const val LOOK_AT = 8
private const val DAYS_BACK = 60L

/** Never made shorter than this. Sets of few reps are heavy, and need longer. */
private const val SHORTEST_S = 60L
private const val SHORTEST_HEAVY_S = 120L
private const val HEAVY_REPS = 5L

/** Losing this part of the first set's reps with every rest is a drop. From 10 reps, 9 and 8 are normal, and 8 and 7 aren't. */
private const val DROP = 0.15
private const val DROP_REPS = 2L

/** Less than this between two sets means that they were written down afterwards. */
private const val REAL_REST_S = 20L

/** Reps in reserve, in tenths, that show there was plenty left. */
private const val PLENTY_LEFT = 20L

/**
 * A better length for the rest after one exercise.
 *
 * @property title for the list of changes. It also tells one suggestion from another.
 * @property planId the exercise in the program when that sets the rest, or `null` for the exercise's own rest.
 */
internal data class RestSuggestion(
    val exerciseId: String, val name: String, val from: Long, val to: Long, val why: String, val planId: String?,
) {
    val title get() = "$name rest from ${timeText(from)} to ${timeText(to)}" + if (planId != null) " in your program" else ""
}

/** Equal sets of one exercise in one workout. [shortest] and [longest] are the rests between them, in seconds. */
internal class RestedSets(val sets: List<WorkoutSet>, val shortest: Long, val longest: Long) {
    val reps = sets.map { it.reps!! }
    private val rir = sets.mapNotNull { it.rirTenths }.takeIf { it.size == sets.size }

    /** Whether the reps fell off even though the rest was at least about [restS]. */
    fun fellOff(restS: Long): Boolean {
        val lost = reps.first() - reps.last()
        // Stopping earlier on purpose is no drop, and neither is a set that still got all its reps.
        val lostStrength = rir == null || lost * 10 + rir.first() - rir.last() >= DROP_REPS * 10
        val gotThemAll = sets.last().plan?.repsMax?.let { reps.last() >= it } ?: false
        return lost >= DROP_REPS && lost >= DROP * reps.first() * (sets.size - 1) && lostStrength && !gotThemAll &&
            shortest >= restS * 0.9 && longest <= restS * 2 + 60
    }

    /** Whether no rep was lost, with plenty left after [restS] or by starting well before it was over. */
    fun wasReady(restS: Long): Boolean {
        if (reps.any { it < reps.first() } || shortest < REAL_REST_S) return false
        val plentyLeft = rir != null && rir.last() >= PLENTY_LEFT && rir.first() - rir.last() <= 10
        return startedEarly(restS) || (plentyLeft && longest <= restS * 1.1 + 10)
    }

    fun startedEarly(restS: Long) = longest <= restS * 0.75
}

/** The most sets in a row with the same weight and plan. `null` when that is one set, or when others were done in between. */
internal fun WorkoutExercise.restedSets(): RestedSets? {
    if (superset != null) return null
    val runs = mutableListOf(mutableListOf<WorkoutSet>())
    for (set in sets) {
        val last = runs.last().lastOrNull()
        when {
            set.type == SetType.WARM_UP || set.doneAt == null -> continue
            // What follows a drop set is tired from that, not from too little rest.
            set.type.goesOn || set.reps == null -> runs += mutableListOf<WorkoutSet>()
            last == null || (last.weightG == set.weightG && last.plan.asks() == set.plan.asks()) -> runs.last() += set
            else -> runs += mutableListOf(set)
        }
    }
    val same = runs.maxBy { it.size }.takeIf { it.size > 1 } ?: return null
    // Sets that came out of an import were spread evenly over the workout, because their times aren't known.
    if (same.any { it.id.startsWith(IMPORTED) }) return null
    val rests = same.zipWithNext { a, b -> Duration.between(a.doneAt, b.doneAt).seconds - b.secondsToDo() }
    return RestedSets(same, rests.min(), rests.max())
}

/** How the ids of everything brought over from MacroFactor start. */
private const val IMPORTED = "mf-"

private fun PlannedSet?.asks() = this?.let { it.repsMin to it.repsMax }

/**
 * What to change after [workout], which may still be going on. Empty when the owner switched this off.
 *
 * @param refused whether the owner said no to a suggestion with this title not long ago.
 */
internal fun Reader.restSuggestions(workoutId: String, workout: Workout, today: LocalDate, refused: (String) -> Boolean): List<RestSuggestion> {
    if (modeOf(REST_TIMES) == AutoMode.OFF || wasLighter(workout)) return emptyList()
    val undone = automaticChanges(today, 100, REST_TIMES).filter { it.data.undoneAt != null }.map { it.data.title }
    return workout.exercises.mapNotNull { suggestion(workoutId, workout, it, today) }.distinctBy { it.exerciseId to it.planId }
        .filter { it.title !in undone && !refused(it.title) }
}

/** With less to do than usual, keeping all the reps says nothing about the rest. */
private fun Reader.wasLighter(workout: Workout) = workout.easier || isLighter(workout.day)

private fun Reader.suggestion(workoutId: String, workout: Workout, exercise: WorkoutExercise, today: LocalDate): RestSuggestion? {
    val now = exercise.restedSets() ?: return null
    val rest = restLength(exercise)
    if (rest == 0L) return null
    // A rest that was changed for one day, or that belongs to another exercise since, is not the program's.
    val planned = if (exercise.restS == null) null else {
        programs(today).firstOrNull { it.data.programId == workout.programId }?.data?.routines.orEmpty().flatMap { it.exercises }
            .firstOrNull { it.id == exercise.planId && it.exerciseId == exercise.exerciseId && it.restS == rest } ?: return null
    }
    // Workouts from before the owner last changed this exercise's settings say nothing about the rest it has now.
    val changed = if (planned == null) get(EXERCISE_SETTINGS, exercise.exerciseId)?.rev ?: 0 else 0
    val before = workoutsWith(exercise.exerciseId, 2 * LOOK_AT)
        .filter { (id, rev, past) -> id != workoutId && rev > changed && past.at.toInstant() < workout.at.toInstant() && past.at.isAfter(workout.at.minusDays(DAYS_BACK)) && !wasLighter(past) }
        .mapNotNull { (_, _, past) ->
            past.exercises.filter { it.exerciseId == exercise.exerciseId && it.restS == exercise.restS && (planned == null || it.planId == planned.id) }.firstNotNullOfOrNull { it.restedSets() }
        }
    val looks = (listOf(now) + before).take(LOOK_AT)
    fun suggest(to: Long, why: String) = RestSuggestion(exercise.exerciseId, exercise.exercise.name, rest, to, why, planned?.id)

    val fell = looks.take(TO_GO_UP)
    if (fell.size == TO_GO_UP && fell.all { it.fellOff(rest) }) {
        val longer = LENGTHS.firstOrNull { it > rest } ?: return null
        val rested = timeText(fell.minOf { it.shortest } / 5 * 5)
        return suggest(longer, "Your reps went ${fell.reversed().joinToString(", then ") { it.reps.joinToString("-") }} with at least $rested of rest.")
    }
    val ready = looks.take(TO_GO_DOWN)
    if (ready.size == TO_GO_DOWN && ready.all { it.wasReady(rest) }) {
        val shorter = LENGTHS.lastOrNull { it < rest } ?: return null
        val least = if (ready.any { look -> look.reps.any { it <= HEAVY_REPS } }) SHORTEST_HEAVY_S else SHORTEST_S
        // Going back to a length that was too short before would only go up and down.
        if (shorter < least || looks.any { it.fellOff(shorter) && it.longest <= rest }) return null
        val why = if (ready.all { it.startedEarly(rest) }) "with ${timeText(ready.maxOf { it.longest } / 5 * 5)} of rest or less" else "with reps to spare"
        return suggest(shorter, "You kept all your reps $TO_GO_DOWN workouts in a row, $why.")
    }
    return null
}

/**
 * Makes the changes in [wanted] that [workout] still calls for. The program's own rest only changes after a yes, also
 * when the owner lets the app change the others by itself.
 */
internal fun Editor.changeRests(workoutId: String, workout: Workout, wanted: Set<String>, now: OffsetDateTime) {
    if (wanted.isEmpty()) return
    val byItself = modeOf(REST_TIMES) == AutoMode.DO_IT
    for (suggestion in restSuggestions(workoutId, workout, now.toLocalDate()) { it !in wanted }) with(suggestion) {
        when {
            planId != null -> doWhenAsked(REST_TIMES, title, why, now) {
                changePlanned(workout.programId!!, planId, now.toLocalDate()) { it.copy(restS = to) }
            }
            byItself -> doItself(REST_TIMES, title, why, now) { changeSettings(exerciseId) { copy(restS = to) } }
            else -> doWhenAsked(REST_TIMES, title, why, now) { changeSettings(exerciseId) { copy(restS = to) } }
        }
    }
}

/** A change of the rest that still holds. */
internal class LearnedRest(val change: PastChange, val from: Long, val to: Long)

/** Why an exercise's own rest is [restS], when the app changed it last. */
internal fun Reader.learnedRest(exerciseId: String, restS: Long?, today: LocalDate): LearnedRest? {
    if (restS == null) return null
    for (change in automaticChanges(today, 100, REST_TIMES)) {
        val touched = change.data.touched.firstOrNull { it.kind == EXERCISE_SETTINGS.name && it.id == exerciseId } ?: continue
        val (from, to) = listOf(touched.before, touched.after).map { (it?.get("rest_s") as? JsonPrimitive)?.longOrNull }
        return if (change.data.undoneAt == null && to == restS) LearnedRest(change, from ?: USUAL_REST_S, to) else null
    }
    return null
}

/** The suggestions the owner left off, by title, so that the same one doesn't come back after every workout. Kept in the app's settings. */
internal class RefusedRests private constructor(app: Context) {
    private val saved = app.getSharedPreferences("rest_times", Context.MODE_PRIVATE)

    fun add(titles: Collection<String>, today: LocalDate) {
        saved.edit().apply { titles.forEach { putLong(it, today.toEpochDay()) } }.apply()
    }

    fun has(title: String, today: LocalDate) = today.toEpochDay() - saved.getLong(title, Long.MIN_VALUE / 2) < REFUSED_DAYS

    companion object {
        private const val REFUSED_DAYS = 28

        private val one = OnePerApp { RefusedRests(it) }

        fun of(context: Context): RefusedRests = one.of(context)
    }
}
