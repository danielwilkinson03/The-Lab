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
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.food.library.Food
import com.thelab.food.library.FoodLibrary
import com.thelab.core.isShown
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.targets.TargetsCard
import com.thelab.food.targets.targetScreens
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
    override val parts = listOf(TARGETS_PART)

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<FoodHome> {
            LabScreen(title = label) {
                LabCard(title = "Look up a food", icon = R.drawable.ic_search, onClick = { navigator.open(FoodSearch) }) {
                    Text("Calories and macros for everyday and packaged foods, with no signal needed. Logging isn't built yet.")
                }
                LabCard(title = "My foods", icon = R.drawable.ic_food, onClick = { navigator.open(MyFoods) }) {
                    Text("Your own foods, and recipes by cooked weight.")
                }
                if (isShown(TARGETS_PART)) TargetsCard(navigator)
            }
        }
        entry<FoodSearch> {
            FoodSearchScreen(
                onBack = navigator::back,
                onPick = { navigator.open(FoodAmount(it.id)) },
                bottom = { LabSecondaryButton("Add a food that isn't listed", onClick = { navigator.open(EditFood()) }) },
            )
        }
        entry<FoodAmount> { key ->
            val library = FoodLibrary.of(LocalContext.current)
            val loaded by produceState<Result<Food?>?>(null, key.id) { value = Result.success(library.find(key.id)) }
            loaded?.let {
                val food = it.getOrNull()
                if (food == null) {
                    LabScreen(title = "Food not found", onBack = navigator::back) { Text("This food is no longer in the app.") }
                } else {
                    FoodAmountScreen(food, action = "Done", onBack = navigator::back, onDone = { navigator.back() }) { ChangeFoodButton(food, navigator) }
                }
            }
        }
        myFoodsScreens(navigator)
        targetScreens(navigator)
    }

    @Composable
    override fun TodayCard(navigator: Navigator) {
        LabCard(title = label, icon = icon, onClick = { navigator.open(FoodHome) }) { Text("Look up calories and macros. Logging isn't built yet.") }
    }
}
