package com.thelab.workouts.adjust

import android.content.Context
import com.thelab.core.OnePerApp
import com.thelab.core.data.AUTOMATIC_CHANGE
import com.thelab.core.data.Reader
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What was changed about the sets still to do in one workout.
 *
 * @property made oldest first.
 * @property refused exercises whose weight the owner wants to keep, by their id in the workout.
 */
@Serializable
internal data class Adjusted(val workoutId: String, val made: List<Adjustment> = emptyList(), val refused: Set<String> = emptySet()) {
    /** The change that the set done last led to, while the exercise still goes by it. */
    fun of(exercise: WorkoutExercise): Adjustment? = made.lastOrNull { it.exerciseId == exercise.id && it.because == exercise.lastDone?.id }

    /** Whether the app chose the weight that [set] has now. */
    fun chose(set: WorkoutSet) = set.weightG != null && made.lastOrNull { set.id in it.sets }?.sets?.get(set.id)?.after?.weightG == set.weightG
}

/** Whether to leave [exerciseId] alone: the owner kept its weight, or undid the change on the page that lists them. */
internal fun Reader.isRefused(adjusted: Adjusted, exerciseId: String): Boolean = exerciseId in adjusted.refused ||
    adjusted.made.any { change -> change.exerciseId == exerciseId && change.changeId?.let { get(AUTOMATIC_CHANGE, it) }?.data?.undoneAt != null }

/**
 * Remembers what was changed in the latest workout, also after the app was closed. It only matters until the workout is
 * finished, so it is kept in the app's settings, and not in the history.
 */
internal class Adjustments private constructor(app: Context) {
    private val saved = app.getSharedPreferences("adjustments", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        // Without it, the app only can't take a change back by itself.
        saved.getString("latest", null)?.let { runCatching { FORMAT.decodeFromString(Adjusted.serializer(), it) }.getOrNull() },
    )

    val latest: StateFlow<Adjusted?> get() = state

    fun of(workoutId: String): Adjusted = state.value?.takeIf { it.workoutId == workoutId } ?: Adjusted(workoutId)

    @Synchronized
    fun set(new: Adjusted) {
        if (new == of(new.workoutId)) return
        saved.edit().putString("latest", FORMAT.encodeToString(Adjusted.serializer(), new)).apply()
        state.value = new
    }

    companion object {
        private val FORMAT = Json { ignoreUnknownKeys = true }
        private val one = OnePerApp { Adjustments(it) }

        fun of(context: Context): Adjustments = one.of(context)
    }
}
