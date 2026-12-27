package com.thelab.food

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.labChipColors
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.food.library.Food
import com.thelab.food.library.Portion
import com.thelab.food.library.Serving
import com.thelab.food.library.choices
import com.thelab.food.library.isSameAs
import com.thelab.food.library.isUnit
import com.thelab.food.library.usualPortion
import com.thelab.food.today.DayFood
import com.thelab.food.today.FillChoices
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs

/**
 * Shows where a food's numbers come from and asks how much of it. [action] is the main key, such as "Log".
 *
 * @param start the amount to begin with, such as last time's. Otherwise one usual serving.
 * @param left what is left on the day it is for, to offer amounts that fill it.
 * @param extra shown below the amount. Gets what is chosen so far, or `null` while no number is typed.
 */
@Composable
internal fun FoodAmountScreen(
    food: Food,
    action: String,
    onBack: () -> Unit,
    onDone: (Portion) -> Unit,
    start: Portion? = null,
    left: DayFood? = null,
    extra: @Composable ColumnScope.(Portion?) -> Unit = {},
) {
    val first = start ?: remember(food) { food.usualPortion() }
    // Last time's serving may have changed or gone since. It is still what was eaten, so it stays a choice.
    val choices = remember(food, first) { food.choices.let { all -> if (all.any(first.serving::isSameAs)) all else listOf(first.serving) + all } }
    // Not the place in the list, because changing the owner's own food changes the list.
    var chosen by rememberSaveable(food.id) { mutableStateOf(choices.first(first.serving::isSameAs).key) }
    var startAmount by rememberSaveable(food.id) { mutableStateOf(first.amount.toPlainString()) }
    // Counts the amounts filled in, because one can follow another in the same unit.
    var filled by rememberSaveable(food.id) { mutableIntStateOf(0) }
    val serving = choices.find { it.key == chosen } ?: choices.first()
    val entry = rememberNumberEntry(BigDecimal(startAmount), key = "${food.id} $chosen $filled")
    val portion = entry.value?.let { Portion(food, it, serving) }

    LabScreen(
        title = "How much?",
        onBack = onBack,
        bottom = {
            LabNumberPad(entry, action, onAction = { if (portion?.canBeLogged == true) onDone(portion) })
        },
    ) {
        LabCard(title = food.name) {
            LabHint(listOfNotNull(food.brand, food.origin.label).joinToString(" · "))
            NutritionRow(portion?.nutrients ?: Nutrients.UNKNOWN)
        }
        LabNumberField(
            label = if (serving.isUnit) "Amount" else "How many",
            entry = entry,
            selected = true,
            onSelect = {},
            modifier = Modifier.fillMaxWidth(),
            unit = when {
                serving.isUnit -> serving.label
                portion == null -> null
                else -> "× ${Portion(food, BigDecimal.ONE, serving).describe()}"
            },
        )
        if (portion != null && portion.amount.signum() > 0 && !portion.canBeLogged) LabHint("That is more than can be logged at once.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { choice ->
                FilterChip(
                    selected = choice === serving,
                    colors = labChipColors(choice === serving),
                    onClick = {
                        if (choice !== serving) {
                            // Grams start from the same amount of food. Anything else is counted from one.
                            startAmount = if (choice.isUnit && portion != null && portion.amount.signum() > 0) {
                                portion.size.divide(choice.size, 2, RoundingMode.HALF_UP).toPlainString()
                            } else {
                                "1"
                            }
                            chosen = choice.key
                        }
                    },
                    label = { Text(choice.label) },
                )
            }
        }
        if (left != null) {
            FillChoices(left, food, serving, portion) {
                startAmount = it.amount.toPlainString()
                chosen = it.serving.key
                filled++
            }
        }
        extra(portion)
        LabHint(food.origin.explanation)
        if (food.nutrients.looksWrong()) {
            LabHint("These calories don't match the protein, carbs and fat. That is normal for alcohol, fiber and sugar-free sweeteners. Otherwise, check the label.")
        }
    }
}

private val Serving.key get() = "$label ${size.toPlainString()}"

@Composable
private fun NutritionRow(nutrients: Nutrients) {
    val macros = LabTheme.macros
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Amount("kcal", Nutrient.ENERGY.text(nutrients), macros.calories)
        Amount("Protein", Nutrient.PROTEIN.text(nutrients) + " g", macros.protein)
        Amount("Carbs", Nutrient.CARBS.text(nutrients) + " g", macros.carbs)
        Amount("Fat", Nutrient.FAT.text(nutrients) + " g", macros.fat)
    }
    LabHint("Fiber ${Nutrient.FIBER.text(nutrients)} g")
}

@Composable
private fun Amount(label: String, amount: String, color: Color) {
    Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Text(amount, style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(modifier = Modifier.size(8.dp), shape = CircleShape, color = color) {}
            LabHint(label)
        }
    }
}

/** What to show for this nutrient: "–" when unknown, never 0. */
internal fun Nutrient.text(nutrients: Nutrients): String = of(nutrients)?.let { "%,.${if (this == Nutrient.ENERGY) 0 else 1}f".format(Locale.US, shown(it)) } ?: "–"

/** More than 20% and 20 kcal away from 4 per gram of protein and carbs and 9 per gram of fat, for the amount in [this]. */
internal fun Nutrients.looksWrong(): Boolean {
    val energy = (energyCal ?: return false) / 1000.0
    val expected = (4 * (proteinMg ?: return false) + 4 * (carbsMg ?: return false) + 9 * (fatMg ?: return false)) / 1000.0
    return abs(energy - expected) > maxOf(20.0, 0.2 * energy)
}
