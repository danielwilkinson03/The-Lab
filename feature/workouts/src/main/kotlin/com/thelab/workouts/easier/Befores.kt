package com.thelab.workouts.easier

import android.annotation.SuppressLint
import android.content.Context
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
        @SuppressLint("StaticFieldLeak") // Only ever holds the app itself.
        private var current: Pair<Context, Befores>? = null

        @Synchronized
        fun of(context: Context): Befores {
            val app = context.applicationContext
            current?.let { (owner, befores) -> if (owner === app) return befores }
            return Befores(app).also { current = app to it }
        }
    }
}
