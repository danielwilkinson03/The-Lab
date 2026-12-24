package com.thelab.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.LabFeature
import com.thelab.core.Navigator
import com.thelab.core.ui.LabScreen
import kotlinx.serialization.Serializable

@Serializable
data object TodayHome : NavKey

/** The first tab: one card from each of the other features. */
class TodayFeature(private val features: List<LabFeature>) : LabFeature {
    override val home = TodayHome
    override val label = "Today"
    override val icon = R.drawable.ic_today

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<TodayHome> {
            LabScreen(title = label) {
                features.forEach { it.TodayCard(navigator) }
                Text(
                    text = "Version ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    @Composable
    override fun TodayCard(navigator: Navigator) = Unit
}
