package com.thelab.food

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.LabFeature
import com.thelab.core.Navigator
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabScreen
import com.thelab.food.library.Food
import com.thelab.food.library.FoodLibrary
import kotlinx.serialization.Serializable

@Serializable
data object FoodHome : NavKey

@Serializable
data object FoodSearch : NavKey

/** [id] is a [com.thelab.food.library.Food.id]. */
@Serializable
data class FoodAmount(val id: String) : NavKey

object FoodFeature : LabFeature {
    override val id = "food"
    override val home = FoodHome
    override val label = "Food"
    override val icon = R.drawable.ic_food

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<FoodHome> {
            LabScreen(title = label) {
                LabCard(title = "Look up a food", icon = R.drawable.ic_search, onClick = { navigator.open(FoodSearch) }) {
                    Text("Calories and macros for everyday and packaged foods, with no signal needed. Logging isn't built yet.")
                }
            }
        }
        entry<FoodSearch> {
            FoodSearchScreen(onBack = navigator::back, onPick = { navigator.open(FoodAmount(it.id)) })
        }
        entry<FoodAmount> { key ->
            val library = FoodLibrary.of(LocalContext.current)
            val food by produceState<Food?>(null, key.id) { value = library.find(key.id) }
            food?.let { FoodAmountScreen(it, action = "Done", onBack = navigator::back, onDone = { navigator.back() }) }
        }
    }

    @Composable
    override fun TodayCard(navigator: Navigator) {
        LabCard(title = label, icon = icon, onClick = { navigator.open(FoodHome) }) { Text("Look up calories and macros. Logging isn't built yet.") }
    }
}
