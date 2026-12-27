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
import androidx.compose.runtime.saveable.SaveableStateHolder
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
import com.thelab.core.ui.LabIcons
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

/** What is open on top of a list of ingredients. `index` is the ingredient being changed, or null for a new one. */
internal sealed interface IngredientStep {
    val index: Int?

    data class Find(override val index: Int? = null) : IngredientStep
    data class NewFood(override val index: Int? = null) : IngredientStep

    /** [found] when it was just picked, so that going back returns to the search. */
    data class Amount(val start: Portion, override val index: Int?, val found: Boolean = false) : IngredientStep
}

/** Finds an ingredient or changes its amount. Call it only while a [step] is open, with [pages] remembered outside of it. */
@Composable
internal fun IngredientPages(
    step: IngredientStep,
    onStep: (IngredientStep?) -> Unit,
    pages: SaveableStateHolder,
    screens: IngredientScreens,
    startWith: (food: Food, index: Int?) -> Portion = { food, _ -> food.usualPortion() },
    onDone: (portion: Portion, index: Int?) -> Unit,
) {
    val library = FoodLibrary.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    val index = step.index
    fun pick(food: Food) = onStep(IngredientStep.Amount(startWith(food, index), index, found = true))
    when (step) {
        is IngredientStep.Find -> {
            BackHandler { onStep(null) }
            // Keeps what was searched for, to come back to from the next page.
            pages.SaveableStateProvider("find") {
                screens.find({ onStep(null) }, ::pick, { onStep(IngredientStep.NewFood(index)) })
            }
        }
        is IngredientStep.NewFood -> {
            BackHandler { onStep(IngredientStep.Find(index)) }
            EditFoodScreen(
                id = null,
                barcode = null,
                onBack = { onStep(IngredientStep.Find(index)) },
                onSaved = { id -> scope.launch { library.find(CUSTOM_PREFIX + id).let { if (it == null) onStep(null) else pick(it) } } },
            )
        }
        is IngredientStep.Amount -> {
            val close = { onStep(if (step.found) IngredientStep.Find(index) else null) }
            BackHandler(onBack = close)
            screens.amount(step.start, if (index == null) "Add" else "Save", close) { portion ->
                onDone(portion, index)
                pages.removeState("find")
                onStep(null)
            }
        }
    }
}

@Composable
private fun RecipeForm(saved: Recipe?, editor: Editor<Recipe>, onBack: () -> Unit, screens: IngredientScreens) {
    var name by rememberSaveable { mutableStateOf(saved?.name.orEmpty()) }
    var ingredients by rememberSaveable(stateSaver = IngredientsSaver) { mutableStateOf(saved?.ingredients.orEmpty()) }
    val cooked = FormNumber("Cooked weight", "g", rememberNumberEntry(saved?.cookedWeightMg?.let { BigDecimal.valueOf(it, 3) }, maxDecimals = 1))
    val servings = FormNumber("Servings", null, rememberNumberEntry(BigDecimal.valueOf(saved?.servings ?: 1.0), maxDigits = 4))
    val numbers = rememberFormNumbers(cooked, servings)
    // Everything typed above stays while one of these is open, because it is remembered out here.
    var step by rememberSaveable(stateSaver = IngredientStepSaver) { mutableStateOf<IngredientStep?>(null) }
    val pages = rememberSaveableStateHolder()
    val leave = confirmLeaving(listOf(name, IngredientsSaver.text(ingredients), cooked.entry.text, servings.entry.text), onBack)

    when (val open = step) {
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
                    LabCard(title = "Ingredients", icon = LabIcons.list) {
                        ingredients.forEachIndexed { index, ingredient ->
                            IngredientRow(
                                ingredient,
                                onClick = { step = IngredientStep.Amount(ingredient.asPortion(), index) },
                                onRemove = { ingredients = ingredients.filterIndexed { i, _ -> i != index } },
                            )
                        }
                    }
                }
                if (ingredients.isEmpty() && isShown(ASK_CLAUDE_PART)) {
                    LabHint("If Claude is connected, it can do this for you: give it a link, a photo or a list, and ask it to add the recipe to The Lab.")
                }
                LabSecondaryButton("Add ingredient", onClick = { step = IngredientStep.Find() }, icon = LabIcons.add)
                NumberRow(numbers, cooked, servings)
                LabHint("Weigh the finished dish without its pot, and you can log it by the gram. Leave it empty to log by the serving.")
                if (recipe != null) Totals(recipe)
                if (saved != null) {
                    LabSecondaryButton("Delete recipe", editor::delete, icon = LabIcons.delete)
                    LabHint("Changing or deleting this recipe never changes what you already logged.")
                }
            }
        }
        else -> IngredientPages(open, { step = it }, pages, screens) { portion, index ->
            val ingredient = portion.asIngredient()
            ingredients = if (index == null) ingredients + ingredient else ingredients.mapIndexed { i, old -> if (i == index) ingredient else old }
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
internal fun Totals(recipe: Recipe) {
    LabCard(title = "Nutrition", icon = LabIcons.eaten) {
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
internal val IngredientStepSaver = listSaver<IngredientStep?, String>(
    save = {
        val index = it?.index?.toString().orEmpty()
        when (it) {
            null -> emptyList()
            is IngredientStep.Find -> listOf("find", index)
            is IngredientStep.NewFood -> listOf("new", index)
            is IngredientStep.Amount -> listOf("amount", index, Json.encodeToString(Ingredient.serializer(), it.start.asIngredient()), "${it.found}")
        }
    },
    restore = {
        val index = it.getOrNull(1)?.toIntOrNull()
        when (it.firstOrNull()) {
            "find" -> IngredientStep.Find(index)
            "new" -> IngredientStep.NewFood(index)
            "amount" -> IngredientStep.Amount(Json.decodeFromString(Ingredient.serializer(), it[2]).asPortion(), index, it[3].toBoolean())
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
