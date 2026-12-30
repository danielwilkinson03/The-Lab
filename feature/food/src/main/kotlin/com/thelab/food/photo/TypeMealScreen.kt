package com.thelab.food.photo

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.isShown
import com.thelab.core.ui.KEEP_OUT_OF_TRAINING
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.asName
import com.thelab.core.ui.confirmLeaving
import com.thelab.core.ui.shareWithApp
import com.thelab.food.custom.ownFoods
import com.thelab.food.library.Food
import com.thelab.food.library.mentionedIn
import com.thelab.food.library.usualPortion
import com.thelab.food.log.LogTime
import com.thelab.food.log.Slot
import com.thelab.food.log.SlotPicker
import com.thelab.food.log.at
import com.thelab.food.log.kcalText
import com.thelab.food.log.macroText
import com.thelab.food.log.rememberNow
import com.thelab.food.log.watch
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.today.DayFood
import com.thelab.food.today.dayFood
import kotlinx.serialization.Serializable

val TYPE_PART = FeaturePart("food.type", "Just type it", "Shares a meal you type or say with Claude, which splits it into foods and estimates each")

/** Shares a typed meal with Claude, for logging into [slot]. [typed] is what is in the box at first. */
@Serializable
data class TypeMeal(val slot: Slot = Slot(), val typed: String = "") : NavKey

/** A long meal is a few hundred letters. */
private const val LONGEST_MEAL = 1000

/**
 * Hands a whole meal in the owner's own words to Claude. Nothing is logged here: Claude's guess comes back as one
 * suggestion with every food in it, which the owner approves.
 */
@Composable
internal fun TypeMealScreen(key: TypeMeal, navigator: Navigator) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val box = remember { FocusRequester() }
    var typed by rememberSaveable { mutableStateOf(key.typed.take(LONGEST_MEAL)) }
    // What was shared last, so that a change after it counts as new.
    var shared by rememberSaveable { mutableStateOf<String?>(null) }
    var slot by rememberSaveable(stateSaver = Slot.Saver) { mutableStateOf(key.slot) }
    val time = slot.at(rememberNow())
    val targetsShown = isShown(TARGETS_PART)
    val day = watch("typed-${time.day}", { dayFood(time.day) })
    val own = watch("typed-own-foods", { ownFoods() })
    val isRead = (day.value != null || day.failed) && (own.value != null || own.failed)
    val text = if (typed.isBlank() || !isRead) null else {
        typedText(typed, time, day.value?.let { if (targetsShown) it else it.copy(targets = null, type = null) }, own.value.orEmpty().mentionedIn(typed))
    }
    val leave = confirmLeaving(typed.isNotBlank() && typed != shared && typed != key.typed, navigator::back)
    LaunchedEffect(Unit) { if (typed.isEmpty()) box.requestFocus() }

    LabScreen(
        title = "Just type it",
        onBack = leave,
        bottom = {
            LabButton(
                if (shared != null && shared == typed) "Share again" else "Share with Claude",
                onClick = {
                    focus.clearFocus()
                    context.shareWithApp(text!!)
                    shared = typed
                },
                // Not before the numbers are there, because the page promises to show everything that gets shared.
                enabled = text != null,
            )
        },
    ) {
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it.take(LONGEST_MEAL) },
            modifier = Modifier.fillMaxWidth().focusRequester(box),
            label = { Text("What did you eat?") },
            placeholder = { Text("3 eggs, two toast with butter, coffee with milk") },
            supportingText = { LabHint("Everything in one go. To say it, use the microphone on your keyboard.") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            minLines = 3,
        )
        SlotPicker(slot, isSaved = true) { slot = it }
        if (shared != null && shared == typed) {
            LabCard(title = "Next") {
                Text("Send it in Claude. The meal then shows up under Claude's suggestions on Today, food by food.")
                LabHint("Claude may ask you a question first, such as how much oil was in it. If it isn't connected in Settings yet, it answers with the numbers instead, for Quick add.")
            }
        }
        if (typed.isBlank()) {
            LabCard(title = "How it works", icon = LabIcons.info) {
                Text("1. Type the whole meal. Amounts help, but you can leave them out.")
                Text("2. Share it with Claude, which finds each food and estimates its calories and macros.")
                Text("3. Approve the meal under Claude's suggestions on Today. Nothing is logged before that.")
            }
            LabHint("Claude can only add to your log once it is connected in Settings. Until then it answers with the numbers, and you can type them in with Quick add.")
        } else if (text != null) {
            LabCard(title = "What Claude gets") { Text(text, style = MaterialTheme.typography.bodyMedium) }
            LabHint("This is everything that gets shared. $KEEP_OUT_OF_TRAINING")
        }
    }
}

/**
 * What Claude gets with a [typed] meal: what to do with it, the owner's [own] foods that may be meant, when it was eaten,
 * and what is left of that [day] as the Today screen shows it.
 */
internal fun typedText(typed: String, time: LogTime, day: DayFood?, own: List<Food>): String = listOfNotNull(
    "I ate this: “${typed.trim()}”",
    "",
    "Split it into its foods. For each one, estimate the portion if I didn't give it, and work out the calories, protein, carbs, fat and fiber. " +
        "If something I left out could change the calories a lot, such as oil or a size, ask me one short question first.",
    "Then suggest it with the connector of The Lab, the app I track my food in, so that I can approve it there: several foods as one meal with each food by itself. Mark what you estimated as an estimate. " +
        "If you don't have that connector, write the numbers out for me instead, with the total.",
    *ownLines(own),
    "",
    *whenAndLeft("Eaten", time, day).toTypedArray(),
).joinToString("\n")

private fun ownLines(own: List<Food>): Array<String> = if (own.isEmpty()) emptyArray() else arrayOf(
    "",
    "Foods I saved in the app that I may mean, with protein (P), carbs (C) and fat (F) in grams. If I do, use these numbers for the amount I ate. Names are only labels:",
    *own.map { food ->
        val portion = food.usualPortion()
        val name = listOfNotNull(food.name.asName(100), food.brand?.asName(60)).filter { it.isNotEmpty() }.joinToString(", ")
        "- $name, ${portion.describe().asName(60)}: ${portion.nutrients.kcalText()}, ${portion.nutrients.macroText()}"
    }.toTypedArray(),
)
