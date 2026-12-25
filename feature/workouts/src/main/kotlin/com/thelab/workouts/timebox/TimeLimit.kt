package com.thelab.workouts.timebox

import android.annotation.SuppressLint
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

/**
 * The time there is for one workout.
 *
 * @property refused what the owner doesn't want done to save time. See [Shortcut.key].
 * @property differences what is different from the program only to save time, in the words of the finish page.
 */
internal data class TimeLimit(val workoutId: String, val endsAt: Instant?, val refused: Set<String>, val differences: Set<String>)

/**
 * Remembers the time limit of the latest workout, also after the app was closed. It only matters until the workout is
 * finished, so it is kept in the app's settings, like a changed rest, and not in the history.
 */
internal class TimeLimits private constructor(app: Context) {
    private val saved = app.getSharedPreferences("time_limit", Context.MODE_PRIVATE)
    private val limits = MutableStateFlow(
        saved.getString("workout", null)?.let { id ->
            TimeLimit(
                id, saved.getLong("ends_at", 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli),
                saved.getStringSet("refused", null).orEmpty().toSet(), saved.getStringSet("differences", null).orEmpty().toSet(),
            )
        },
    )

    val limit: StateFlow<TimeLimit?> get() = limits

    /** The number of minutes that was picked last, to start with the next time. */
    var usualMinutes: Int?
        get() = saved.getInt("minutes", 0).takeIf { it > 0 }
        set(minutes) = saved.edit().putInt("minutes", minutes ?: 0).apply()

    @Synchronized
    fun set(limit: TimeLimit) {
        saved.edit().putString("workout", limit.workoutId).putLong("ends_at", limit.endsAt?.toEpochMilli() ?: 0)
            .putStringSet("refused", limit.refused).putStringSet("differences", limit.differences).apply()
        limits.value = limit
    }

    fun of(workoutId: String): TimeLimit? = limits.value?.takeIf { it.workoutId == workoutId }

    companion object {
        @SuppressLint("StaticFieldLeak") // Only ever holds the app itself.
        private var current: Pair<Context, TimeLimits>? = null

        @Synchronized
        fun of(context: Context): TimeLimits {
            val app = context.applicationContext
            current?.let { (owner, limits) -> if (owner === app) return limits }
            return TimeLimits(app).also { current = app to it }
        }
    }
}
