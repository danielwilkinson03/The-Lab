package com.thelab.food

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.LabFeature
import com.thelab.core.Navigator
import com.thelab.core.ui.LabCard
import com.thelab.food.log.AddFoodScreen
import com.thelab.food.log.ChangeEntryScreen
import com.thelab.food.log.FoodHomeScreen
import com.thelab.food.log.FoodTodayCard
import com.thelab.food.log.LogFoodScreen
import com.thelab.food.log.NumbersScreen
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.targets.targetScreens

object FoodFeature : LabFeature {
    override val id = "food"
    override val home = FoodHome
    override val label = "Food"
    override val icon = R.drawable.ic_food
    override val parts = listOf(BarcodeScan, TARGETS_PART)

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<FoodHome> { FoodHomeScreen(navigator) }
        entry<AddFood> { AddFoodScreen(it.slot, navigator) }
        entry<LogFood> { LogFoodScreen(it, navigator) }
        entry<ChangeEntry> { ChangeEntryScreen(it, navigator) }
        entry<QuickAdd> { NumbersScreen(record = null, it.slot, navigator, it) }
        myFoodsScreens(navigator)
        scanScreens(navigator)
        targetScreens(navigator)
    }

    @Composable
    override fun TodayCard(navigator: Navigator) {
        LabCard(title = label, icon = icon, onClick = { navigator.open(FoodHome) }) { FoodTodayCard() }
    }
}
