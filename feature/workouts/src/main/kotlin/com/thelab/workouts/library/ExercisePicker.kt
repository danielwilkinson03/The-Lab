package com.thelab.workouts.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.Equipment
import com.thelab.core.data.Reader
import com.thelab.core.isShown
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.EditExercise
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.R
import com.thelab.workouts.demo.DEMOS_PART
import com.thelab.workouts.demo.demosOf

/**
 * Finds an exercise by name, muscle or equipment. [onPick] decides what happens next. An exercise that isn't there
 * can be made on the way, and is found when the owner comes back.
 *
 * @param bottom stays in view below the results, like the one of [LabScreen].
 * @param several empties the search box after each pick, ready for the next one.
 * @param cardio starts with only cardio, until the owner taps another filter.
 * @param picks whether a tap uses the exercise for something. Then each one with a demo has a button to look at it first.
 * @param first picks the best choices out of all exercises, which come before the others until the owner searches.
 */
@Composable
fun ExercisePicker(
    title: String,
    navigator: Navigator,
    onBack: () -> Unit,
    onPick: (LibraryExercise) -> Unit,
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    several: Boolean = false,
    cardio: Boolean = false,
    picks: Boolean = true,
    first: (Reader.(List<LibraryExercise>) -> FirstChoices?)? = null,
) {
    val context = LocalContext.current
    val library = ExerciseLibrary.of(context)
    val showsDemos = picks && isShown(DEMOS_PART)
    val today = rememberToday()
    val focus = LocalFocusManager.current
    val saved = rememberSaved(today, showsDemos) {
        val all = library.all(this, today)
        Choices(all, first?.invoke(this, all), if (showsDemos) demosOf(context).keys else emptySet())
    }
    var query by rememberSaveable { mutableStateOf("") }
    // Its name, because Android can only save plain values.
    var areaName by rememberSaveable { mutableStateOf(if (cardio) Area.Cardio.label else null) }
    val area = Area.ALL.firstOrNull { it.label == areaName }
    var equipment by rememberSaveable { mutableStateOf<Equipment?>(null) }

    LabScreen(title, onBack = onBack, bottom = bottom) {
        SearchBox(query, onChange = { query = it }, onSearch = focus::clearFocus)
        LabChips(Area.ALL, setOfNotNull(area), { it.label }, { areaName = it.takeIf { it != area }?.label }, inOneRow = true)
        LabChips(Equipment.entries, setOfNotNull(equipment), { it.label }, { equipment = it.takeIf { it != equipment } }, inOneRow = true)
        if (saved.unreadable) LabUnreadable()
        val (all, best, demos) = saved.value ?: return@LabScreen
        val matches = remember(all, query, area, equipment) { all.matching(query, area, equipment) }
        val pick = { exercise: LibraryExercise ->
            focus.clearFocus()
            if (several) query = ""
            onPick(exercise)
        }
        val see = { exercise: LibraryExercise -> if (exercise.id in demos) ({ navigator.open(ExerciseInfo(exercise.id)) }) else null }
        if (best != null && best.exercises.isNotEmpty() && query.isBlank() && area == null && equipment == null) {
            LabCard(title = best.title) {
                best.exercises.forEachIndexed { i, exercise ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    ExerciseRow(exercise, onClick = { pick(exercise) }, showUses = true, onSee = see(exercise))
                }
            }
        }
        Results(matches, query, area, equipment, pick, see)
        LabSecondaryButton("Make your own exercise", onClick = {
            focus.clearFocus()
            navigator.open(EditExercise(name = query.trim(), cardio = area == Area.Cardio))
        }, icon = LabIcons.add)
    }
}

/** @property demos the ids of the exercises that have one. */
private data class Choices(val all: List<LibraryExercise>, val best: FirstChoices?, val demos: Set<String>)

/** What [ExercisePicker] shows before everything else, best first. */
class FirstChoices(val title: String, val exercises: List<LibraryExercise>)

@Composable
private fun Results(matches: Matches, query: String, area: Area?, equipment: Equipment?, onPick: (LibraryExercise) -> Unit, see: (LibraryExercise) -> (() -> Unit)?) {
    val found = matches.exercises
    if (found.isEmpty()) {
        LabHint(if (query.isBlank()) "No exercises fit both filters." else "No exercise matches. Try fewer words, take a filter off, or make your own.")
        return
    }
    if (!matches.exact) LabHint("Nothing has all of those words. These are the closest.")
    var shown by rememberSaveable(query, area, equipment) { mutableIntStateOf(PAGE) }
    val title = when {
        query.isNotBlank() || area != null || equipment != null -> if (found.size == 1) "1 exercise" else "${found.size} exercises"
        found.first().uses > 0 -> "Yours first"
        else -> "Common exercises first"
    }
    LabCard(title = title) {
        found.take(shown).forEachIndexed { i, exercise ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ExerciseRow(exercise, onClick = { onPick(exercise) }, onSee = see(exercise))
        }
        if (shown < found.size) TextButton(onClick = { shown += PAGE }) { Text("Show more") }
    }
}

private const val PAGE = 40

/** An exercise in a list. [onSee] adds a button that shows how it is done. */
@Composable
fun ExerciseRow(item: LibraryExercise, onClick: () -> Unit, showUses: Boolean = false, onSee: (() -> Unit)? = null) = Row(verticalAlignment = Alignment.CenterVertically) {
    Column(modifier = Modifier.weight(1f).clickable(onClick = onClick).heightIn(min = 60.dp).padding(vertical = 8.dp)) {
        Text(item.exercise.name, style = MaterialTheme.typography.bodyLarge)
        val origin = when (item.origin) {
            LibraryExercise.Origin.APP -> null
            LibraryExercise.Origin.CHANGED -> "changed by you"
            LibraryExercise.Origin.OWN -> "yours"
        }
        val uses = if (!showUses || item.uses == 0) null else if (item.uses == 1) "done once lately" else "done ${item.uses} times lately"
        LabHint(listOfNotNull(item.exercise.kindText, item.exercise.equipment.label.lowercase(), origin, uses).joinToString(" · "))
    }
    if (onSee != null) LabIconButton(LabIcons.show, "How to do ${item.exercise.name}", onSee)
}

@Composable
private fun SearchBox(query: String, onChange: (String) -> Unit, onSearch: () -> Unit) {
    TextField(
        value = query,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Search exercises" },
        placeholder = { Text("Exercise, muscle or equipment") },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = { if (query.isNotEmpty()) LabIconButton(R.drawable.ic_clear, "Clear", onClick = { onChange("") }) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
    )
}
