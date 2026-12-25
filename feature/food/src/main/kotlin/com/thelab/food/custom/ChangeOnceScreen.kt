package com.thelab.food.custom

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.FeaturePart
import com.thelab.core.data.Ingredient
import com.thelab.core.data.used
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.confirmLeaving
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.food.R
import com.thelab.food.library.Food
import com.thelab.food.library.Measure
import com.thelab.food.library.Portion
import com.thelab.food.library.units
import com.thelab.food.library.usualPortion
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.math.RoundingMode

val RECIPE_ONCE_PART = FeaturePart("food.recipe_once", "Change a recipe just this once", "Swap, leave out or adjust an ingredient while logging it")

/** Swaps, leaves out or adjusts ingredients for one time. Saves nothing: [onDone] gets the result, to be logged. */
@Composable
internal fun ChangeOnceScreen(
    start: RecipeOnce,
    onBack: () -> Unit,
    onDone: (RecipeOnce) -> Unit,
    screens: IngredientScreens = remember { IngredientScreens() },
) {
    val saved = start.saved
    var once by rememberSaveable(stateSaver = OnceSaver) { mutableStateOf(start) }
    var restarts by rememberSaveable { mutableIntStateOf(0) }
    val weightAtStart = if (restarts == 0) start.cookedWeightMg else saved.cookedWeightMg
    val cooked = FormNumber("Cooked weight", "g", rememberNumberEntry(weightAtStart?.let { BigDecimal.valueOf(it, 3) }, maxDecimals = 1, key = restarts))
    val numbers = rememberFormNumbers(cooked)
    var step by rememberSaveable(stateSaver = IngredientStepSaver) { mutableStateOf<IngredientStep?>(null) }
    val pages = rememberSaveableStateHolder()

    // What is shown may be rounded, so a weight that wasn't touched keeps its exact number.
    val typed = cooked.entry.value
    val untouched = typed != null && weightAtStart != null && typed.compareTo(BigDecimal.valueOf(weightAtStart, 3).stripTrailingZeros()) == 0
    val now = once.copy(cookedWeightMg = if (untouched) weightAtStart else cooked.entry.thousandths()?.takeIf { it > 0 })

    BackHandler(onBack = onBack)
    val leave = confirmLeaving(now != start, onBack)

    val open = step
    if (open != null) {
        IngredientPages(
            open, { step = it }, pages, screens,
            // The same weight as what it replaces is the best first guess.
            startWith = { food, index -> index?.let { once.ingredients[it] ?: saved.ingredients[it] }?.let { food.asMuchAs(it) } ?: food.usualPortion() },
        ) { portion, index ->
            once = once.copy(ingredients = once.ingredients.mapIndexed { i, old -> if (i == index) portion.asIngredient() else old })
        }
        return
    }

    val recipe = now.recipe()
    LabScreen(
        title = "Just this once",
        onBack = leave,
        bottom = {
            FormPad(numbers)
            if (recipe == null) LabHint("Everything is left out. Put something back first.")
            LabButton("Use this time", onClick = { onDone(now) }, enabled = recipe != null)
        },
    ) {
        LabHint("Your saved recipe stays the same.")
        LabCard(title = saved.name) {
            saved.ingredients.forEachIndexed { index, usual ->
                val ingredient = once.ingredients[index]
                OnceRow(
                    usual, ingredient,
                    onAmount = { if (ingredient != null) step = IngredientStep.Amount(ingredient.asPortion(), index) },
                    onSwap = { step = IngredientStep.Find(index) },
                    onLeaveOut = { once = once.copy(ingredients = once.ingredients.mapIndexed { i, old -> if (i == index) null else old }) },
                    onPutBack = { once = once.copy(ingredients = once.ingredients.mapIndexed { i, old -> if (i == index) usual else old }) },
                )
            }
        }
        if (saved.cookedWeightMg != null) {
            NumberRow(numbers, cooked, null)
            if (now.ingredients != saved.ingredients && now.cookedWeightMg == saved.cookedWeightMg) {
                LabHint("This is what the dish usually weighs. To log it by the gram, weigh it again. By the serving, it doesn't matter.")
            }
        }
        if (recipe != null) Totals(recipe)
        if (now.isChanged) {
            LabSecondaryButton("Start over", onClick = {
                once = RecipeOnce(saved)
                numbers.select(null)
                restarts++
            })
        }
    }
}

@Composable
private fun OnceRow(usual: Ingredient, now: Ingredient?, onAmount: () -> Unit, onSwap: () -> Unit, onLeaveOut: () -> Unit, onPutBack: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        if (now == null) {
            Column(modifier = Modifier.weight(1f)) {
                Text(usual.name, style = MaterialTheme.typography.bodyLarge)
                LabHint("Left out")
            }
            TextButton(onClick = onPutBack, modifier = Modifier.semantics { contentDescription = "Put back ${usual.name}" }) { Text("Put back") }
            return@Row
        }
        Column(modifier = Modifier.weight(1f).clickable(onClickLabel = "Change amount", onClick = onAmount)) {
            Text(now.name, style = MaterialTheme.typography.bodyLarge)
            LabHint("${now.asPortion().describe()} · ${now.used.calories()}")
            val amount = usual.asPortion().describe()
            if (!now.isSameFoodAs(usual)) LabHint("Instead of ${usual.name}, $amount")
            else if (now.size.compareTo(usual.size) != 0) LabHint("Usually $amount")
        }
        LabIconButton(R.drawable.ic_swap, "Swap ${now.name}", onSwap)
        LabIconButton(R.drawable.ic_remove, "Leave out ${now.name}", onLeaveOut)
    }
}

/** The same weight or volume of this food, or `null` when they aren't measured alike. */
private fun Food.asMuchAs(other: Ingredient): Portion? {
    if (measure == Measure.SERVINGS || other.asFood().measure != measure) return null
    val size = other.size.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros()
    return if (size.signum() > 0) Portion(this, size, measure.units.first()) else null
}

private val OnceSaver = Saver<RecipeOnce, String>(
    save = { Json.encodeToString(RecipeOnce.serializer(), it) },
    restore = { Json.decodeFromString(RecipeOnce.serializer(), it) },
)

/** `null` is a recipe that wasn't changed. */
internal val RecipeOnceSaver = Saver<RecipeOnce?, String>(
    save = { once -> once?.let { Json.encodeToString(RecipeOnce.serializer(), it) }.orEmpty() },
    restore = { text -> text.ifEmpty { null }?.let { Json.decodeFromString(RecipeOnce.serializer(), it) } },
)
