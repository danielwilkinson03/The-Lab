package com.thelab.food

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.food.library.Food
import com.thelab.food.library.Serving
import java.math.BigDecimal
import com.thelab.food.library.Portion

/**
 * Shows where a food's numbers come from and asks how much of it.
 *
 * @param action the main key, such as "Log".
 * @param start fills in an amount and serving, such as the last one.
 * @param extra goes below the amount.
 */
@Composable
fun FoodAmountScreen(
    food: Food,
    action: String,
    onBack: () -> Unit,
    onDone: (Portion) -> Unit,
    start: Portion? = null,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    val entry = rememberNumberEntry(start?.amount)
    val serving = start?.serving ?: food.servings.firstOrNull() ?: Serving(food.measure.unit, BigDecimal.ONE)
    LabScreen(
        food.name, onBack = onBack,
        bottom = { LabNumberPad(entry, action, { entry.value?.let { onDone(Portion(food, it, serving)) } }) },
    ) {
        LabNumberField("Amount", entry, true, {}, unit = serving.label)
        extra()
    }
}
