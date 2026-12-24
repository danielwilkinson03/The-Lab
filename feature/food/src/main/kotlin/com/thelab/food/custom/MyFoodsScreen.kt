package com.thelab.food.custom

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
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
import com.thelab.core.data.Reader
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.food.library.Food
import com.thelab.food.library.Measure
import kotlinx.coroutines.flow.catch

/** Every custom food and recipe, ready to log or to search. */
internal fun Reader.ownFoods(): List<Food> = all(CUSTOM_FOOD).map { it.asFood() } + all(RECIPE).map { it.asFood() }

/** Lists the owner's own foods and recipes, to add to them or change them. */
@Composable
fun MyFoodsScreen(onBack: () -> Unit, onFood: (id: String?) -> Unit, onRecipe: (id: String?) -> Unit) {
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
                LabSecondaryButton("New food", { onFood(null) }, Modifier.weight(1f))
                LabSecondaryButton("New recipe", { onRecipe(null) }, Modifier.weight(1f))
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
        if (recipes.isNotEmpty()) Text("Recipes", style = MaterialTheme.typography.titleMedium)
        for (recipe in recipes) {
            LabCard(title = recipe.data.name, onClick = { onRecipe(recipe.id) }) { FirstServing(recipe.asFood()) }
        }
        if (foods.isNotEmpty()) Text("Foods", style = MaterialTheme.typography.titleMedium)
        for (food in foods) {
            LabCard(title = food.data.name, onClick = { onFood(food.id) }) {
                food.data.brand?.let { LabHint(it) }
                FirstServing(food.asFood())
            }
        }
    }
}

@Composable
private fun FirstServing(food: Food) {
    val serving = food.servings.first()
    val size = if (food.measure == Measure.SERVINGS) "" else " (${serving.size.plain()} ${food.measure.unit})"
    LabHint("${serving.label.replaceFirstChar(Char::uppercase)}$size")
    LabHint(food.nutrients(serving.size).summary())
}
