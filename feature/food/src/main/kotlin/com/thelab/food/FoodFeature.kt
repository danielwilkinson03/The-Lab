package com.thelab.food

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.LabFeature
import com.thelab.core.Navigator
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabScreen
import com.thelab.core.isShown
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.targets.TargetsCard
import com.thelab.food.targets.targetScreens
import kotlinx.serialization.Serializable

@Serializable
data object FoodHome : NavKey

object FoodFeature : LabFeature {
    override val id = "food"
    override val home = FoodHome
    override val label = "Food"
    override val icon = R.drawable.ic_food
    override val parts = listOf(TARGETS_PART)

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<FoodHome> {
            LabScreen(title = label) {
                Text("Food logging isn't built yet.")
                if (isShown(TARGETS_PART)) TargetsCard(navigator)
            }
        }
        targetScreens(navigator)
    }

    @Composable
    override fun TodayCard(navigator: Navigator) {
        LabCard(title = label, icon = icon, onClick = { navigator.open(FoodHome) }) { Text("Food and macro tracking isn't built yet.") }
    }
}
