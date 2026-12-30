package com.thelab.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** What the owner chose about how things are shown and said. Not in backups. */
internal fun displaySettings(context: Context): SharedPreferences = context.getSharedPreferences("display_settings", Context.MODE_PRIVATE)

/**
 * Which features and feature parts the owner has hidden. Hiding only changes what is on screen. It never
 * deletes anything, and a hidden feature must keep its logged history.
 */
class FeatureVisibility(hidden: Set<String> = emptySet(), private val save: (Set<String>) -> Unit = {}) {
    private var hidden by mutableStateOf(hidden)

    fun isShown(id: String) = id !in hidden

    fun setShown(id: String, shown: Boolean) {
        hidden = if (shown) hidden - id else hidden + id
        save(hidden)
    }

    /** Always ask by the part itself when it doesn't start on. Its id is saved once it was turned on. */
    fun isShown(part: FeaturePart) = isShown(part.id) == part.startsOn

    fun setShown(part: FeaturePart, shown: Boolean) = setShown(part.id, shown == part.startsOn)

    companion object {
        /** Emits after every change to the saved choices, [Voice] included, for a widget. Screens follow [LocalFeatureVisibility]. */
        fun changes(context: Context): Flow<Unit> = callbackFlow {
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
            displaySettings(context).registerOnSharedPreferenceChangeListener(listener)
            awaitClose { displaySettings(context).unregisterOnSharedPreferenceChangeListener(listener) }
        }

        /** The choices saved on this phone. */
        fun load(context: Context): FeatureVisibility {
            val settings = displaySettings(context)
            return FeatureVisibility(settings.getStringSet("hidden", null).orEmpty().toSet()) { hidden ->
                settings.edit().putStringSet("hidden", hidden).apply()
            }
        }
    }
}

val LocalFeatureVisibility = staticCompositionLocalOf { FeatureVisibility() }

/** False when the owner has hidden [part] in Settings. */
@Composable
fun isShown(part: FeaturePart) = LocalFeatureVisibility.current.isShown(part)
