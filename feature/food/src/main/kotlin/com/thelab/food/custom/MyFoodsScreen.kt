package com.thelab.food.custom

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.thelab.core.data.CUSTOM_FOOD
import com.thelab.core.data.LabStore
import com.thelab.core.data.RECIPE
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.food.FoodRow
import com.thelab.food.library.Food
import kotlinx.coroutines.flow.catch

/** Lists the owner's own foods and recipes. The page that [onPick] opens can also change them. */
@Composable
fun MyFoodsScreen(onBack: () -> Unit, onPick: (Food) -> Unit, onNewFood: () -> Unit, onNewRecipe: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val lists = remember {
        LabStore.of(app)
            .watch { Result.success(all(CUSTOM_FOOD).sortedBy { it.data.name.lowercase() } to all(RECIPE).sortedBy { it.data.name.lowercase() }) }
            .catch { emit(Result.failure(it)) }
    }
    val loaded by lists.collectAsState(null)
    LabScreen(
        title = "My foods",
        onBack = onBack,
        bottom = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LabSecondaryButton("New food", onNewFood, Modifier.weight(1f), icon = LabIcons.add)
                LabSecondaryButton("New recipe", onNewRecipe, Modifier.weight(1f), icon = LabIcons.book)
            }
        },
    ) {
        val (foods, recipes) = loaded?.getOrElse {
            Text("Your saved data can't be read right now. Nothing was deleted.")
            null
        } ?: return@LabScreen
        if (foods.isEmpty() && recipes.isEmpty()) {
            Text("Add a food when you can't find it, or a recipe you cook often. After that you can log it like any other food.")
        }
        if (recipes.isNotEmpty()) Section("Recipes", recipes.map { it.asFood() }, onPick)
        if (foods.isNotEmpty()) Section("Foods", foods.map { it.asFood() }, onPick)
    }
}

@Composable
private fun Section(title: String, foods: List<Food>, onPick: (Food) -> Unit) {
    LabCard(title = title) {
        foods.forEachIndexed { i, food ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            FoodRow(food, onClick = { onPick(food) })
        }
    }
}
