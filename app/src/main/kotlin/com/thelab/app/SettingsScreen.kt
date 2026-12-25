package com.thelab.app

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.thelab.core.LabFeature
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.ui.ASK_CLAUDE_PART
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSwitchRow
import com.thelab.food.FoodFeature
import com.thelab.food.today.FoodWidgetCard
import com.thelab.habits.HabitWidgetCard
import com.thelab.habits.HabitsFeature
import kotlinx.serialization.Serializable

@Serializable
data object Settings : NavKey

@Serializable
data object ClaudeConnection : NavKey

/** Opened from the gear on Today. Each group of settings is one card. */
@Composable
fun SettingsScreen(features: List<LabFeature>, navigator: Navigator) {
    LabScreen(title = "Settings", onBack = navigator::back) {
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
            LabSwitchRow(
                label = ASK_CLAUDE_PART.label,
                checked = visibility.isShown(ASK_CLAUDE_PART.id),
                onChange = { visibility.setShown(ASK_CLAUDE_PART.id, it) },
                description = ASK_CLAUDE_PART.description,
            )
        }
        UnitsCard()
        LabCard(title = "Claude connection", onClick = { navigator.open(ClaudeConnection) }) {
            LabHint("Let Claude read your numbers, and choose which ones.")
        }
        BackupCard()
        if (LocalFeatureVisibility.current.isShown(FoodFeature.id)) FoodWidgetCard()
        if (LocalFeatureVisibility.current.isShown(HabitsFeature.id)) HabitWidgetCard()
        LabHint("Version ${BuildConfig.VERSION_NAME}")
    }
}
