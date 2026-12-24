package com.thelab.habits

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.LabFeature
import com.thelab.core.Navigator
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabScreen
import kotlinx.serialization.Serializable

@Serializable
data object HabitsHome : NavKey

object HabitsFeature : LabFeature {
    override val id = "habits"
    override val home = HabitsHome
    override val label = "Habits"
    override val icon = R.drawable.ic_habits

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<HabitsHome> {
            LabScreen(title = label) { Text("Habit tracking isn't built yet.") }
        }
    }

    @Composable
    override fun TodayCard(navigator: Navigator) {
        LabCard(title = label, icon = icon, onClick = { navigator.open(HabitsHome) }) { Text("Habit tracking isn't built yet.") }
    }
}
