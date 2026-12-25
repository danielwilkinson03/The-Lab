package com.thelab.workouts.easier

import android.content.Context
import com.thelab.core.OnePerApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json

/**
 * Remembers what the latest easier workout was before, also after the app was closed. It only matters until the first
 * easier set is done, so it is kept in the app's settings and not in the history.
 */
internal class Befores private constructor(app: Context) {
    private val saved = app.getSharedPreferences("easier", Context.MODE_PRIVATE)

    // Without it, only the way back is gone.
    private val latest = MutableStateFlow(saved.getString("before", null)?.let { runCatching { Json.decodeFromString(Before.serializer(), it) }.getOrNull() })

    val before: StateFlow<Before?> get() = latest

    @Synchronized
    fun set(before: Before) {
        saved.edit().putString("before", Json.encodeToString(Before.serializer(), before)).apply()
        latest.value = before
    }

    companion object {
        private val one = OnePerApp { app -> Befores(app) }

        fun of(context: Context): Befores = one.of(context)
    }
}
