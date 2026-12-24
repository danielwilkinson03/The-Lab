package com.thelab.core

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.edit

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

    companion object {
        /** The choices saved on this phone. */
        fun load(context: Context): FeatureVisibility {
            val settings = context.getSharedPreferences("display_settings", Context.MODE_PRIVATE)
            return FeatureVisibility(settings.getStringSet("hidden", null).orEmpty().toSet()) { hidden ->
                settings.edit { putStringSet("hidden", hidden) }
            }
        }
    }
}

val LocalFeatureVisibility = staticCompositionLocalOf { FeatureVisibility() }

/** False when the owner has hidden [part] in Settings. */
@Composable
fun isShown(part: FeaturePart) = LocalFeatureVisibility.current.isShown(part.id)
