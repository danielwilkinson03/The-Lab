package com.thelab.food

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.CustomFood
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.food.custom.CUSTOM_PREFIX
import com.thelab.food.custom.EditFoodScreen
import com.thelab.food.custom.EditRecipeScreen
import com.thelab.food.custom.MyFoodsScreen
import com.thelab.food.custom.RECIPE_PREFIX
import com.thelab.food.custom.asCustomFood
import com.thelab.food.library.Food
import com.thelab.food.library.FoodLibrary
import com.thelab.food.library.FoodOrigin
import com.thelab.food.log.Slot
import kotlinx.serialization.Serializable

/** The owner's own foods and recipes, for logging into [slot]. */
@Serializable
data class MyFoods(val slot: Slot = Slot()) : NavKey

/**
 * Adds a food, or changes the one with this [id].
 *
 * @property barcode for a new food whose code was scanned and not found.
 * @property copyOf the [Food.id] of a food whose numbers the owner wants to correct. Theirs is then used instead.
 * @property online what Open Food Facts says about the barcode, for the owner to check.
 * @property logInto asks how much of it was eaten once it is saved, to log it there.
 */
@Serializable
data class EditFood(
    val id: String? = null,
    val barcode: String? = null,
    val copyOf: String? = null,
    val logInto: Slot? = null,
    val online: CustomFood? = null,
) : NavKey

/** Adds a recipe, or changes the one with this [id]. */
@Serializable
data class EditRecipe(val id: String? = null) : NavKey

/** For the page of a food: changes the owner's own, or corrects a packaged one. Shows nothing for a food that can't be wrong this way. */
@Composable
internal fun ChangeFoodButton(food: Food, navigator: Navigator) {
    when (food.origin) {
        FoodOrigin.CUSTOM -> LabSecondaryButton("Change this food", onClick = { navigator.open(EditFood(id = food.id.removePrefix(CUSTOM_PREFIX))) })
        FoodOrigin.RECIPE -> LabSecondaryButton("Change this recipe", onClick = { navigator.open(EditRecipe(food.id.removePrefix(RECIPE_PREFIX))) })
        FoodOrigin.LABEL -> LabSecondaryButton("Doesn't match your label?", onClick = { navigator.open(EditFood(copyOf = food.id)) })
        else -> Unit
    }
}

internal fun EntryProviderScope<NavKey>.myFoodsScreens(navigator: Navigator) {
    entry<MyFoods> { key ->
        MyFoodsScreen(
            onBack = navigator::back,
            onPick = { navigator.open(LogFood(it.id, key.slot)) },
            onNewFood = { navigator.open(EditFood()) },
            onNewRecipe = { navigator.open(EditRecipe()) },
        )
    }
    entry<EditFood> { key ->
        val library = FoodLibrary.of(LocalContext.current)
        val start by produceState<Result<CustomFood?>?>(if (key.copyOf == null) Result.success(key.online) else null) {
            if (key.copyOf != null) value = runCatching { library.find(key.copyOf)?.asCustomFood() }
        }
        start?.let {
            EditFoodScreen(
                id = key.id,
                barcode = key.barcode,
                onBack = navigator::back,
                onSaved = { id ->
                    navigator.close(key)
                    if (key.logInto != null) navigator.open(LogFood(CUSTOM_PREFIX + id, key.logInto))
                },
                start = it.getOrNull(),
            )
        }
    }
    entry<EditRecipe> { key -> EditRecipeScreen(key.id, navigator::back, onSaved = { navigator.close(key) }) }
}
