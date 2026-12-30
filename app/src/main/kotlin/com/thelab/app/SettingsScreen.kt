package com.thelab.app

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.thelab.core.LabFeature
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.ui.ASK_CLAUDE_PART
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSwitchRow
import com.thelab.core.ui.SHARE_CARDS_PART
import com.thelab.core.ui.rememberNotificationPermission
import com.thelab.food.BarcodeScan
import com.thelab.food.FoodFeature
import com.thelab.food.ScanTileCard
import com.thelab.food.today.FoodWidgetCard
import com.thelab.habits.HabitWidgetCard
import com.thelab.habits.HabitsFeature
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
data object Settings : NavKey

@Serializable
data object ClaudeConnection : NavKey

@Serializable
data object ImportHistory : NavKey

/** Opened from the gear on Today. Each group of settings is one card. */
@Composable
fun SettingsScreen(features: List<LabFeature>, navigator: Navigator) {
    LabScreen(title = "Settings", onBack = navigator::back) {
        LabCard(title = "What to show", icon = LabIcons.show) {
            LabHint("Turn off anything you don't use. Your logged history is kept, and it's all there if you turn it back on.")
            val visibility = LocalFeatureVisibility.current
            val scope = rememberCoroutineScope()
            features.forEach { feature ->
                val shown = visibility.isShown(feature.id)
                LabHued(feature.hue) { LabSwitchRow(feature.label, shown, { visibility.setShown(feature.id, it) }, icon = feature.icon) }
                if (shown) {
                    feature.parts.forEach { part ->
                        LabSwitchRow(
                            label = part.label,
                            checked = visibility.isShown(part),
                            onChange = { on ->
                                visibility.setShown(part, on)
                                if (on) part.sample?.let { scope.launch { it() } }
                            },
                            modifier = Modifier.padding(start = 40.dp),
                            description = part.description,
                        )
                    }
                }
            }
            val notifications = rememberNotificationPermission()
            for (part in listOf(NEXT_PART, WEEKLY_REVIEW_PART, WEEK_TIPS_PART, WEEK_READY_PART, RECAP_PART, SHARE_CARDS_PART, PATTERNS_PART, EXPERIMENTS_PART, EXPERIMENT_MORNING_PART, LIFE_PAUSE_PART, ASK_CLAUDE_PART, SHORTCUTS_PART)) {
                val outer = when (part) {
                    WEEK_TIPS_PART, WEEK_READY_PART -> WEEKLY_REVIEW_PART
                    EXPERIMENT_MORNING_PART -> EXPERIMENTS_PART
                    else -> null
                }
                if (outer != null && !visibility.isShown(outer.id)) continue
                LabSwitchRow(
                    label = part.label,
                    checked = visibility.isShown(part.id),
                    onChange = {
                        visibility.setShown(part.id, it)
                        if ((part == WEEK_READY_PART || part == EXPERIMENT_MORNING_PART) && it && !notifications.allowed) notifications.ask()
                    },
                    modifier = if (outer != null) Modifier.padding(start = 24.dp) else Modifier,
                    description = part.description,
                )
            }
        }
        LabCard(title = "Customize Today", icon = LabIcons.arrange, onClick = { navigator.open(ArrangeToday) }) {
            LabHint("Choose the charts, trackers and tools on your Today page, and their order.")
        }
        LabCard(title = "Automatic changes", icon = LabIcons.automatic, onClick = { navigator.open(Automatic) }) {
            LabHint("Choose what the app may change by itself, and undo what it changed.")
        }
        VoiceCard()
        UnitsCard()
        LabHued(LabHue.PINK) {
            LabCard(title = "Claude connection", icon = LabIcons.link, onClick = { navigator.open(ClaudeConnection) }) {
                LabHint("Let Claude read your numbers, and choose which ones.")
            }
        }
        BackupCard()
        LabCard(title = "MacroFactor history", icon = LabIcons.bringIn, onClick = { navigator.open(ImportHistory) }) {
            LabHint("Bring over the food, weigh-ins and workouts you logged before The Lab.")
        }
        if (LocalFeatureVisibility.current.isShown(FoodFeature.id)) LabHued(FoodFeature.hue) { FoodWidgetCard() }
        if (LocalFeatureVisibility.current.isShown(HabitsFeature.id)) LabHued(HabitsFeature.hue) { HabitWidgetCard() }
        if (LocalFeatureVisibility.current.isShown(FoodFeature.id) && LocalFeatureVisibility.current.isShown(BarcodeScan.id)) LabHued(FoodFeature.hue) { ScanTileCard() }
        LabCard(title = "Licenses", icon = LabIcons.info, onClick = { navigator.open(Licenses) }) {
            LabHint("Who made the exercise demos, the body map, the fonts and the icons.")
        }
        LabHint("Version ${BuildConfig.VERSION_NAME}")
    }
}
