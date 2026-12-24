package com.thelab.food

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import com.thelab.core.ui.LabScreen
import com.thelab.food.library.Food

/**
 * Finds a food by name. Used for logging and for choosing a recipe's ingredients, so [onPick] decides what happens next.
 *
 * @param beforeTyping is shown until something is typed.
 */
@Composable
fun FoodSearchScreen(
    onBack: () -> Unit,
    beforeTyping: @Composable ColumnScope.() -> Unit = {},
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    onPick: (Food) -> Unit,
) {
    LabScreen("Add food", onBack = onBack, bottom = bottom, content = beforeTyping)
}
