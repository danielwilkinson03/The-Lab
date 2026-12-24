package com.thelab.food

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.food.custom.EditFoodScreen
import com.thelab.food.custom.EditRecipeScreen
import com.thelab.food.custom.MyFoodsScreen
import kotlinx.serialization.Serializable

/** The owner's own foods and recipes. */
@Serializable
data object MyFoods : NavKey

/** Adds a food, or changes the one with this [id]. [barcode] is for a new food whose code was scanned and not found. */
@Serializable
data class EditFood(val id: String? = null, val barcode: String? = null) : NavKey

/** Adds a recipe, or changes the one with this [id]. */
@Serializable
data class EditRecipe(val id: String? = null) : NavKey

internal fun EntryProviderScope<NavKey>.myFoodsScreens(navigator: Navigator) {
    entry<MyFoods> {
        MyFoodsScreen(
            onBack = navigator::back,
            onFood = { navigator.open(EditFood(it)) },
            onRecipe = { navigator.open(EditRecipe(it)) },
        )
    }
    entry<EditFood> { key -> EditFoodScreen(key.id, key.barcode, navigator::back, onSaved = { navigator.back() }) }
    entry<EditRecipe> { key -> EditRecipeScreen(key.id, navigator::back, onSaved = { navigator.back() }) }
}
