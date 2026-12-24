package com.thelab.food

import androidx.compose.runtime.Composable
import com.thelab.food.library.Food
import com.thelab.food.library.Portion

/** Shows where a food's numbers come from and asks how much of it. [action] is the main key, such as "Log". */
@Composable
fun FoodAmountScreen(food: Food, action: String, onBack: () -> Unit, onDone: (Portion) -> Unit) {
    TODO()
}
