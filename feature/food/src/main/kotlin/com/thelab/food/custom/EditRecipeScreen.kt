package com.thelab.food.custom

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.data.Ingredient
import com.thelab.core.data.Nutrient
import com.thelab.core.data.RECIPE
import com.thelab.core.data.Recipe
import com.thelab.core.data.Record
import com.thelab.core.data.total
import com.thelab.core.data.used
import com.thelab.core.isShown
import com.thelab.core.ui.ASK_CLAUDE_PART
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.food.FoodAmountScreen
import com.thelab.food.FoodSearchScreen
import com.thelab.food.R
import com.thelab.food.library.Food
import com.thelab.food.library.FoodLibrary
import com.thelab.food.library.Portion
import com.thelab.food.library.short
import com.thelab.food.library.usualPortion
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.math.BigDecimal

/** Finding an ingredient and its amount. Replaceable, so that tests can try the recipe on its own. */
internal class IngredientScreens(
    val find: @Composable (onBack: () -> Unit, onPick: (Food) -> Unit, onNew: () -> Unit) -> Unit = { onBack, onPick, onNew ->
        FoodSearchScreen(onBack, onPick, bottom = { LabSecondaryButton("Add a food that isn't listed", onNew) })
    },
    val amount: @Composable (start: Portion, action: String, onBack: () -> Unit, onDone: (Portion) -> Unit) -> Unit =
        { start, action, onBack, onDone -> FoodAmountScreen(start.food, action, onBack, onDone, start) },
)

/** Adds a recipe, or changes the one with this [id]. */
@Composable
fun EditRecipeScreen(id: String?, onBack: () -> Unit, onSaved: (id: String) -> Unit) =
    EditRecipeScreen(id, onBack, onSaved, remember { IngredientScreens() })

@Composable
internal fun EditRecipeScreen(id: String?, onBack: () -> Unit, onSaved: (id: String) -> Unit, screens: IngredientScreens) {
    EditRecord(RECIPE, id, "recipe", onBack, onSaved) { saved, editor -> RecipeForm(saved, editor, onBack, screens) }
}

/** What is open on top of the form. [index] is the ingredient being changed, or null for a new one. */
private sealed interface Step {
    data object Find : Step
    data object NewFood : Step
    data class Amount(val start: Portion, val index: Int?) : Step
}

@Composable
private fun RecipeForm(saved: Recipe?, editor: Editor<Recipe>, onBack: () -> Unit, screens: IngredientScreens) {
    var name by rememberSaveable { mutableStateOf(saved?.name.orEmpty()) }
    var ingredients by rememberSaveable(stateSaver = IngredientsSaver) { mutableStateOf(saved?.ingredients.orEmpty()) }
    val cooked = FormNumber("Cooked weight", "g", rememberNumberEntry(saved?.cookedWeightMg?.let { BigDecimal.valueOf(it, 3) }, maxDecimals = 1))
    val servings = FormNumber("Servings", null, rememberNumberEntry(BigDecimal.valueOf(saved?.servings ?: 1.0), maxDigits = 4))
    val numbers = rememberFormNumbers(cooked, servings)
    // Everything typed above stays while one of these is open, because it is remembered out here.
    var step by rememberSaveable(stateSaver = StepSaver) { mutableStateOf<Step?>(null) }
    val pages = rememberSaveableStateHolder()
    val library = FoodLibrary.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    val leave = confirmLeaving(listOf(name, IngredientsSaver.text(ingredients), cooked.entry.text, servings.entry.text), onBack)

    when (val open = step) {
        Step.Find -> {
            BackHandler { step = null }
            // Keeps what was searched for, to come back to from the next page.
            pages.SaveableStateProvider("find") {
                screens.find({ step = null }, { step = Step.Amount(it.usualPortion(), null) }, { step = Step.NewFood })
            }
        }
        Step.NewFood -> {
            BackHandler { step = Step.Find }
            EditFoodScreen(
                id = null,
                barcode = null,
                onBack = { step = Step.Find },
                onSaved = { id -> scope.launch { step = library.find(CUSTOM_PREFIX + id)?.let { Step.Amount(it.usualPortion(), null) } } },
            )
        }
        is Step.Amount -> {
            val close = { step = if (open.index == null) Step.Find else null }
            BackHandler(onBack = close)
            screens.amount(open.start, if (open.index == null) "Add" else "Save", close) { portion ->
                val ingredient = portion.asIngredient()
                ingredients = if (open.index == null) ingredients + ingredient
                else ingredients.mapIndexed { i, old -> if (i == open.index) ingredient else old }
                pages.removeState("find")
                step = null
            }
        }
        null -> {
            val servingCount = servings.entry.value?.takeIf { it.signum() > 0 }
            val missing = listOfNotNull(
                "a name".takeIf { name.isBlank() },
                "an ingredient".takeIf { ingredients.isEmpty() },
                "a number of servings".takeIf { servingCount == null },
            )
            val recipe = if (ingredients.isEmpty() || servingCount == null) null else Recipe(
                name = name.trim(),
                ingredients = ingredients,
                cookedWeightMg = cooked.entry.thousandths()?.takeIf { it > 0 },
                servings = servingCount.toDouble(),
            )
            LabScreen(
                title = if (saved == null) "New recipe" else "Edit recipe",
                onBack = leave,
                bottom = {
                    FormPad(numbers)
                    if (missing.isNotEmpty() && numbers.selected == null) LabHint("Still needs ${missing.joinToString(" and ")}.")
                    editor.problem?.let { Text(it) }
                    LabButton("Save recipe", onClick = { recipe?.let(editor::save) }, enabled = missing.isEmpty())
                },
            ) {
                NameField("Name", name, { name = it }, numbers)
                if (ingredients.isNotEmpty()) {
                    LabCard(title = "Ingredients") {
                        ingredients.forEachIndexed { index, ingredient ->
                            IngredientRow(
                                ingredient,
                                onClick = { step = Step.Amount(ingredient.asPortion(), index) },
                                onRemove = { ingredients = ingredients.filterIndexed { i, _ -> i != index } },
                            )
                        }
                    }
                }
                if (ingredients.isEmpty() && isShown(ASK_CLAUDE_PART)) {
                    LabHint("If Claude is connected, it can do this for you: give it a link, a photo or a list, and ask it to add the recipe to The Lab.")
                }
                LabSecondaryButton("Add ingredient", onClick = { step = Step.Find })
                NumberRow(numbers, cooked, servings)
                LabHint("Weigh the finished dish without its pot, and you can log it by the gram. Leave it empty to log by the serving.")
                if (recipe != null) Totals(recipe)
                if (saved != null) {
                    LabSecondaryButton("Delete recipe", editor::delete)
                    LabHint("Changing or deleting this recipe never changes what you already logged.")
                }
            }
        }
    }
}

@Composable
private fun IngredientRow(ingredient: Ingredient, onClick: () -> Unit, onRemove: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        IngredientText(ingredient.name, ingredient, Modifier.weight(1f).clickable(onClickLabel = "Change amount", onClick = onClick))
        LabIconButton(R.drawable.ic_remove, "Remove ${ingredient.name}", onRemove)
    }
}

@Composable
private fun IngredientText(name: String, ingredient: Ingredient, modifier: Modifier) {
    Column(modifier = modifier) {
        Text(name, style = MaterialTheme.typography.bodyLarge)
        LabHint("${ingredient.asPortion().describe()} · ${ingredient.used.calories()}")
    }
}

@Composable
private fun Totals(recipe: Recipe) {
    LabCard(title = "Nutrition") {
        TotalLines(recipe)
    }
}

/**
 * Everything about a recipe that isn't saved yet, to go in a card. The numbers are worked out as on the recipe's own page,
 * so they stay the same once it is saved.
 */
@Composable
fun RecipePreview(recipe: Recipe) {
    Text(recipe.name, style = MaterialTheme.typography.titleLarge)
    LabHint("${count(recipe.ingredients.size, "ingredient")}, makes ${count(recipe.servings, "serving")}")
    recipe.cookedWeightMg?.let { LabHint("The finished dish weighs ${BigDecimal.valueOf(it, 3).short()} g.") }
    TotalLines(recipe)
    Text("Ingredients", modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
    recipe.ingredients.forEach { IngredientText(listOfNotNull(it.name, it.brand).joinToString(", "), it, Modifier.padding(vertical = 4.dp).semantics(mergeDescendants = true) {}) }
    LabHint("The numbers come from Claude and can be estimates. You can change any ingredient after you approve it.")
}

private fun count(number: Number, what: String) = BigDecimal(number.toString()).short().let { if (it == "1") "1 $what" else "$it ${what}s" }

@Composable
private fun TotalLines(recipe: Recipe) {
    val food = Record("new-recipe", 0, recipe).asFood()
    if (recipe.servings != 1.0) Amount("One serving", food.nutrients(food.servings.first().size).summary())
    if (recipe.cookedWeightMg != null) Amount("100 g cooked", food.nutrients(BigDecimal(100)).summary())
    Amount("Whole recipe", recipe.total.summary())
    val missing = Nutrient.entries.groupBy { nutrient ->
        recipe.ingredients.filter { nutrient.of(it.nutrients) == null }.map { it.name }.distinct()
    }
    for ((without, nutrients) in missing) {
        if (without.isEmpty()) continue
        val others = if (without.size > 1) " and ${without.size - 1} more" else ""
        LabHint("Unknown: ${nutrients.joinToString { it.label.lowercase() }}. Not listed for ${without.first()}$others.")
    }
}

@Composable
private fun Amount(label: String, value: String) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    LabHint(value)
}

/** Keeps the open page, and what is typed on it, while the owner looks at another tab. */
private val StepSaver = listSaver<Step?, String>(
    save = {
        when (it) {
            null -> emptyList()
            Step.Find -> listOf("find")
            Step.NewFood -> listOf("new")
            is Step.Amount -> listOf("amount", Json.encodeToString(Ingredient.serializer(), it.start.asIngredient()), it.index?.toString().orEmpty())
        }
    },
    restore = {
        when (it.firstOrNull()) {
            "find" -> Step.Find
            "new" -> Step.NewFood
            "amount" -> Step.Amount(Json.decodeFromString(Ingredient.serializer(), it[1]).asPortion(), it[2].toIntOrNull())
            else -> null
        }
    },
)

private object IngredientsSaver : Saver<List<Ingredient>, String> {
    private val serializer = ListSerializer(Ingredient.serializer())

    fun text(value: List<Ingredient>) = Json.encodeToString(serializer, value)

    override fun SaverScope.save(value: List<Ingredient>) = text(value)

    override fun restore(value: String) = Json.decodeFromString(serializer, value)
}
