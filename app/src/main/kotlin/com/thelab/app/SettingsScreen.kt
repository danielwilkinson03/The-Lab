package com.thelab.app

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.thelab.core.LabFeature
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSwitchRow
import kotlinx.serialization.Serializable

@Serializable
data object Settings : NavKey

/** Opened from the gear on Today. Each group of settings is one card. */
@Composable
fun SettingsScreen(features: List<LabFeature>, onBack: () -> Unit) {
    LabScreen(title = "Settings", onBack = onBack) {
        LabCard(title = "What to show") {
            LabHint("Turn off anything you don't use. Your logged history is kept, and it's all there if you turn it back on.")
            val visibility = LocalFeatureVisibility.current
            features.forEach { feature ->
                val shown = visibility.isShown(feature.id)
                LabSwitchRow(feature.label, shown, { visibility.setShown(feature.id, it) })
                if (shown) {
                    feature.parts.forEach { part ->
                        LabSwitchRow(
                            label = part.label,
                            checked = visibility.isShown(part.id),
                            onChange = { visibility.setShown(part.id, it) },
                            modifier = Modifier.padding(start = 24.dp),
                            description = part.description,
                        )
                    }
                }
            }
        }
        UnitsCard()
        BackupCard()
        LabHint("Version ${BuildConfig.VERSION_NAME}")
    }
}
