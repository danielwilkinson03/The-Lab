package com.thelab.workouts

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
data object WorkoutsHome : NavKey

object WorkoutsFeature : LabFeature {
    override val id = "workouts"
    override val home = WorkoutsHome
    override val label = "Workouts"
    override val icon = R.drawable.ic_workouts

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<WorkoutsHome> {
            LabScreen(title = label) { Text("Workout logging isn't built yet.") }
        }
    }

    @Composable
    override fun TodayCard(navigator: Navigator) {
        LabCard(title = label, icon = icon, onClick = { navigator.open(WorkoutsHome) }) { Text("Workout logging isn't built yet.") }
    }
}
