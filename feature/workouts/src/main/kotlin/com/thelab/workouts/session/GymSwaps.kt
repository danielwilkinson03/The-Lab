package com.thelab.workouts.session

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thelab.core.data.AutoMode
import com.thelab.core.data.Automation
import com.thelab.core.data.GYM
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.SetType
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.modeOf
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.gym.equipmentAt
import com.thelab.workouts.gym.withWarmUps
import com.thelab.workouts.library.ExerciseLibrary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.time.LocalDate

/*
 * Makes a workout fit the gym it is in: what can't be done there is swapped, and comes back at a gym that has it.
 * Plain functions of saved data. They only change the sets still to do in this workout, never the program.
 */

/** The owner agreed that picking a gym swaps everything at once, so that is the usual choice. */
val GYM_SWAPS = Automation(
    "gym-swaps", "Swaps at another gym",
    "When you pick a gym, or start a workout there, swaps every exercise it can't do. Your program stays the same.",
    usual = AutoMode.DO_IT,
)

/**
 * One exercise of a workout that was swapped because of the gym.
 *
 * @property original as it was before, with its sets.
 * @property now the exercise that took its place, by its id in the library.
 * @property from the exercise of the workout that the sets came from, when some of them were done already.
 */
@Serializable
internal data class GymSwap(val original: WorkoutExercise, val now: String, val from: String? = null)

/**
 * A workout made to fit its gym.
 *
 * @property swaps those of [workout] by the id of the exercise in it, earlier ones included. One only holds while its
 * exercise is still the one that took over, so that Undo needs no other steps.
 * @property texts what changed, one line for each exercise.
 * @property stuck names of exercises that the gym can't do and has nothing for.
 */
internal class GymFit(val gym: String, val workout: Workout, val swaps: Map<String, GymSwap>, val texts: List<String>, val stuck: List<String>) {
    val title get() = "${if (texts.size == 1) "1 exercise" else "${texts.size} exercises"} swapped for $gym"
    val why get() = texts.joinToString(". ") + "."
}

/**
 * Makes [workout] fit its gym. First everything that was swapped for another gym comes back if it can be done here.
 * Then the best swap takes the place of each exercise that can't. Without an answer from the gym, an exercise stays.
 *
 * @param before the swaps made for a gym until now.
 * @param leave exercises of the workout that the owner wants to keep, by their id in it.
 * @return `null` without a gym, and for a finished workout.
 */
internal fun Reader.fitToGym(workout: Workout, before: Map<String, GymSwap>, library: ExerciseLibrary, today: LocalDate, leave: Set<String> = emptySet()): GymFit? {
    val gym = workout.gymId?.let { get(GYM, it) }?.data ?: return null
    if (workout.endedAt != null) return null
    val here = equipmentAt(workout.gymId, today)
    val swaps = before.filterKeys { id -> workout.exercises.any { it.id == id } }.toMutableMap()
    val texts = mutableListOf<String>()
    val stuck = mutableListOf<String>()
    var fitted = workout

    for (exercise in workout.exercises) {
        val swap = swaps[exercise.id]?.takeIf { it.now == exercise.exerciseId } ?: continue
        val original = swap.original
        if (exercise.id in leave || exercise.exerciseId == original.exerciseId || exercise.sets.any { it.doneAt != null } || here.has(original.exerciseId, original.exercise) == false) continue
        fitted = broughtBack(fitted, exercise.id, original)
        // The sets of one that was split up still belong together.
        if (swap.from != null) swaps[exercise.id] = swap.copy(now = original.exerciseId)
        texts += "${original.exercise.name} is back, instead of ${exercise.exercise.name}"
    }

    val missing = fitted.exercises.filter { exercise -> exercise.id !in leave && exercise.sets.any { it.doneAt == null } && here.has(exercise.exerciseId, exercise.exercise) == false }
    if (missing.isNotEmpty()) {
        val all = library.all(this, today)
        for (exercise in missing) {
            val best = swapsFor(exercise, fitted, all, today, certain = true).firstOrNull()
            if (best == null) {
                stuck += exercise.exercise.name
                continue
            }
            val swapped = swappedFor(fitted, exercise.id, best.id, best.exercise)
            swaps += swapOf(fitted, swapped, exercise.id, swaps)
            fitted = swapped
            texts += "${best.exercise.name} instead of ${exercise.exercise.name}"
        }
    }
    return GymFit(gym.name, fitted, swaps, texts, stuck)
}

/** What to remember after the exercise with [id] was swapped in [after]: where the new one is, and what was there first. */
internal fun swapOf(before: Workout, after: Workout, id: String, swaps: Map<String, GymSwap>): Pair<String, GymSwap> {
    val old = before.exercises.first { it.id == id }
    // Sets that were done stay with the old exercise. The new one then comes right after it.
    val known = before.exercises.map { it.id }.toSet()
    val new = after.exercises.firstOrNull { it.id !in known } ?: after.exercises.first { it.id == id }
    val first = swaps[id]?.takeIf { it.now == old.exerciseId }
    return new.id to if (new.id == id) GymSwap(first?.original ?: old, new.exerciseId, first?.from) else GymSwap(first?.original ?: old, new.exerciseId, from = id)
}

/** With the plans that the sets had for the [original] exercise. A swap took out what only fits that one, such as a weight. */
private fun WorkoutExercise.asPlannedFor(original: WorkoutExercise): WorkoutExercise {
    // A swap gave the sets that were left new ids, but kept their order.
    val plans = original.sets.filter { it.doneAt == null && it.plan != null }.groupBy { it.type }.mapValues { (_, sets) -> sets.iterator() }
    return copy(
        exerciseId = original.exerciseId, exercise = original.exercise,
        sets = sets.map { set -> if (set.plan == null) set else set.copy(plan = plans[set.type]?.takeIf { it.hasNext() }?.next()?.plan ?: set.plan) },
    )
}

/** Puts the [original] in the place of the exercise with [id], with its numbers worked out for this gym. */
private fun Reader.broughtBack(workout: Workout, id: String, original: WorkoutExercise): Workout {
    val now = workout.exercises.first { it.id == id }
    val hadWarmUps = now.sets.any { it.isWorkedOut }
    val back = now.copy(sets = now.sets.filterNot { it.isWorkedOut }.map { it.with(SetNumbers()) }).asPlannedFor(original)
    val changed = workout.changeExercise(id) { filled(back, workout) }
    return if (hadWarmUps) withWarmUps(changed, id) else changed
}

private val WorkoutSet.isWorkedOut get() = type == SetType.WARM_UP && plan == null && doneAt == null

/** The workout as if its gym had everything, to compare it with the program: what only the gym changed is no reason to. */
internal fun Workout.withoutGymSwaps(swaps: Map<String, GymSwap>): Workout {
    var plain = this
    for (exercise in exercises) {
        val swap = swaps[exercise.id]?.takeIf { it.now == exercise.exerciseId } ?: continue
        val back = exercise.asPlannedFor(swap.original)
        val from = swap.from?.takeIf { id -> plain.exercises.any { it.id == id } }
        plain = if (from == null) plain.changeExercise(exercise.id) { back } else {
            plain.changeExercise(from) { it.copy(sets = it.sets + back.sets) }.let { merged -> merged.copy(exercises = merged.exercises.filter { it.id != exercise.id }) }
        }
    }
    return plain
}

/** The workout as it starts at its gym, with the swaps made if they happen by themselves. */
internal fun Reader.fittedAtStart(workout: Workout, library: ExerciseLibrary, today: LocalDate): GymFit? =
    if (modeOf(GYM_SWAPS) == AutoMode.DO_IT) fitToGym(workout, emptyMap(), library, today)?.takeIf { it.texts.isNotEmpty() } else null

/**
 * Remembers which exercises of the latest workout were swapped because of the gym, also after the app was closed. It
 * only matters until the workout is finished, so it is kept in the app's settings, and not in the history.
 */
internal class GymSwapMemory private constructor(app: Context) {
    private val saved = app.getSharedPreferences("gym_swaps", Context.MODE_PRIVATE)

    /** @property leave exercises that stay although the gym says that it can't do them. */
    data class State(val swaps: Map<String, GymSwap> = emptyMap(), val leave: Set<String> = emptySet())

    private val state = MutableStateFlow(
        State(
            // Without it, the finish page only asks a question too many.
            saved.getString("swaps", null)?.let { runCatching { FORMAT.decodeFromString(SWAPS, it) }.getOrNull() }.orEmpty(),
            saved.getStringSet("leave", null).orEmpty().toSet(),
        ),
    )

    val now: StateFlow<State> get() = state

    fun set(new: State) {
        saved.edit().putString("swaps", FORMAT.encodeToString(SWAPS, new.swaps)).putStringSet("leave", new.leave).apply()
        state.value = new
    }

    companion object {
        private val FORMAT = Json { ignoreUnknownKeys = true }
        private val SWAPS = MapSerializer(String.serializer(), GymSwap.serializer())

        @SuppressLint("StaticFieldLeak") // Only ever holds the app itself.
        private var current: Pair<Context, GymSwapMemory>? = null

        @Synchronized
        fun of(context: Context): GymSwapMemory {
            val app = context.applicationContext
            current?.let { (owner, memory) -> if (owner === app) return memory }
            return GymSwapMemory(app).also { current = app to it }
        }
    }
}

/** What the gym can't do, with one tap to swap it. Shows nothing once everything fits, or when the owner turned it off. */
@Composable
internal fun GymSwapLine(record: Record<Workout>) {
    val context = LocalContext.current
    val library = ExerciseLibrary.of(context)
    val memory = GymSwapMemory.of(context)
    val log = rememberWorkoutLog()
    val today = rememberToday()
    val known by memory.now.collectAsStateWithLifecycle()
    val fit = rememberSaved(record, known, today) {
        listOfNotNull(if (modeOf(GYM_SWAPS) == AutoMode.OFF) null else fitToGym(record.data, known.swaps, library, today, known.leave))
    }.value?.firstOrNull() ?: return
    if (fit.stuck.isNotEmpty()) LabHint("${fit.gym} has nothing like ${fit.stuck.joinToString(" or ")}.")
    if (fit.texts.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Text("Better for ${fit.gym}")
        fit.texts.forEach { LabHint(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ log.swapForGym(record.id) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Text(if (fit.texts.size == 1) "Swap it" else "Swap all ${fit.texts.size}") }
            TextButton({ log.keepAtThisGym(record.data) }, Modifier.heightIn(min = 52.dp)) { Text("Keep as is") }
        }
    }
}
