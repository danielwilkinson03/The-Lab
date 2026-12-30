package com.thelab.food

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.thelab.core.data.Nutrient
import com.thelab.core.isShown
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.food.library.Food
import com.thelab.food.library.FoodLibrary
import com.thelab.food.library.FoodOrigin
import com.thelab.food.library.Portion
import com.thelab.food.library.foodsListedIn
import com.thelab.food.library.usualPortion
import com.thelab.food.restaurants.Restaurants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Finds a food by name. Used for logging and for choosing a recipe's ingredients, so [onPick] decides what happens next.
 *
 * @param beforeTyping what to show while the search box is empty.
 * @param onWholeMeal gets what was typed when it looks like several foods at once, which no single food matches.
 * @param bottom stays in view below the results, like the one of [LabScreen].
 */
@Composable
fun FoodSearchScreen(
    onBack: () -> Unit,
    onPick: (Food) -> Unit,
    onWholeMeal: ((String) -> Unit)? = null,
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    beforeTyping: @Composable ColumnScope.() -> Unit = {},
) {
    val library = FoodLibrary.of(LocalContext.current)
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    // The last answer stays on screen until the next one is ready, so the list doesn't flicker while typing.
    val answer by produceState<Answer>(Answer.Waiting, query, attempt) {
        if (!FoodLibrary.isLongEnough(query)) {
            value = Answer.Waiting
            return@produceState
        }
        if (value !is Answer.Waiting) delay(80)
        value = try {
            Answer.Found(query, library.lookUp(query))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Answer.Failed
        }
    }

    LabScreen(title = "Find a food", onBack = onBack, bottom = bottom) {
        SearchBox(query, onChange = { query = it }, onSearch = focus::clearFocus)
        val shown = answer
        when {
            !FoodLibrary.isLongEnough(query) -> beforeTyping()
            shown is Answer.Waiting -> LabHint(PREPARING)
            shown is Answer.Failed -> CannotOpen(onRetry = { attempt++ })
            shown is Answer.Found -> {
                if (onWholeMeal != null && (!shown.matches.exact || shown.matches.foods.isEmpty()) && foodsListedIn(shown.query) > 1) {
                    LabSecondaryButton("Log this as a whole meal", { focus.clearFocus(); onWholeMeal(shown.query.trim()) }, icon = LabIcons.note)
                }
                Results(shown) {
                    focus.clearFocus()
                    onPick(it)
                }
            }
        }
    }
}

private sealed interface Answer {
    data object Waiting : Answer
    data object Failed : Answer
    class Found(val query: String, val matches: FoodLibrary.Matches) : Answer
}

@Composable
internal fun SearchBox(query: String, onChange: (String) -> Unit, onSearch: () -> Unit, hint: String = "Food, brand or barcode number") {
    TextField(
        value = query,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Search foods" },
        placeholder = { Text(hint) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = { if (query.isNotEmpty()) LabIconButton(R.drawable.ic_clear, "Clear", onClick = { onChange("") }) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

@Composable
private fun Results(answer: Answer.Found, onPick: (Food) -> Unit) {
    val withMenus = isShown(Restaurants)
    val foods = answer.matches.foods.filter { withMenus || it.origin != FoodOrigin.MENU }
    if (foods.isEmpty()) {
        LabHint("No food matches “${answer.query.trim()}”. Try fewer or simpler words, such as “chicken breast”.")
        return
    }
    if (!answer.matches.exact) LabHint("Nothing has all of those words. These are the closest.")
    // Sections in the order of their best match.
    val sections = foods.groupBy { it.origin.section }
    for ((title, found) in sections) {
        var all by rememberSaveable(answer.query, title) { mutableStateOf(false) }
        LabCard(title = title) {
            val shown = if (all || sections.size == 1) found else found.take(SHORT_LIST)
            shown.forEachIndexed { i, food ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FoodRow(food, onClick = { onPick(food) })
            }
            if (shown.size < found.size) {
                TextButton(onClick = { all = true }) { Text("Show ${found.size - shown.size} more") }
            }
        }
    }
}

/** Enough to choose from while the next section still starts on the same screen. */
private const val SHORT_LIST = 6

private val FoodOrigin.section
    get() = when (this) {
        FoodOrigin.CUSTOM, FoodOrigin.RECIPE, FoodOrigin.CLAUDE, FoodOrigin.CLAUDE_ESTIMATE, FoodOrigin.PAST_ENTRY -> "Your foods"
        FoodOrigin.MENU -> "Restaurants"
        FoodOrigin.LABEL -> "Packaged foods"
        FoodOrigin.LAB, FoodOrigin.REFERENCE, FoodOrigin.ESTIMATE -> "Common foods"
    }

/** A food in a list, with the numbers for its usual serving. */
@Composable
fun FoodRow(food: Food, onClick: () -> Unit) {
    val portion = food.usualPortion()
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 64.dp).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(food.name, style = MaterialTheme.typography.bodyLarge)
            LabHint(listOfNotNull(food.brand, portion.describe()).joinToString(" · "))
            LabHint("${macros(portion)} · ${food.origin.label}")
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Nutrient.ENERGY.text(portion.nutrients), style = MaterialTheme.typography.titleMedium)
            LabHint("kcal")
        }
    }
}

private fun macros(portion: Portion) = with(portion.nutrients) {
    "P ${Nutrient.PROTEIN.text(this)}  C ${Nutrient.CARBS.text(this)}  F ${Nutrient.FAT.text(this)}"
}
