package com.thelab.food.log

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PLANNED_FOOD
import com.thelab.core.data.RECIPE
import com.thelab.core.data.Record
import com.thelab.core.isShown
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.NumberEntry
import com.thelab.core.ui.confirmLeaving
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.food.ChangeEntry
import com.thelab.food.ChangeFoodButton
import com.thelab.food.FoodAmountScreen
import com.thelab.food.LogFood
import com.thelab.food.custom.ChangeOnceScreen
import com.thelab.food.custom.RECIPE_ONCE_PART
import com.thelab.food.custom.RECIPE_PREFIX
import com.thelab.food.custom.RecipeOnce
import com.thelab.food.custom.RecipeOnceSaver
import com.thelab.food.library.Food
import com.thelab.food.today.watchLeft
import java.math.BigDecimal
import java.time.ZonedDateTime

/** Asks how much of a food and logs it. See [LogFood]. */
@Composable
fun LogFoodScreen(key: LogFood, navigator: Navigator) {
    val log = rememberFoodLog()
    val now = LocalNow.current
    var slot by rememberSaveable(stateSaver = Slot.Saver) { mutableStateOf(key.slot) }
    val today = rememberNow().toLocalDate()
    val plan = slot.isPlan()
    val left = watchLeft(slot.day ?: today, plan)
    val (found, failed) = watch(
        "log-${key.foodId}-${key.entryId}",
        read = {
            // The entry it was opened from, or else the last time this food was logged.
            val last = key.entryId?.let { get(FOOD_ENTRY, it) }?.data
                ?: between(FOOD_ENTRY, today.minusDays(HISTORY_DAYS), today).map { it.data }.lastOrNull { it.foodId != null && it.foodId == key.foodId }
            val recipe = key.foodId?.takeIf { it.startsWith(RECIPE_PREFIX) }?.let { get(RECIPE, it.removePrefix(RECIPE_PREFIX)) }?.data
            // The number of the last save, to look the food up again after the owner changed it on another page.
            Triple(rev, last, recipe)
        },
        prepare = { (_, last, recipe) -> Triple(key.foodId?.let { log.find(it) }, last, recipe) },
    )
    if (failed) return LabScreen("Log food", onBack = navigator::back) { LabUnreadable() }
    val (current, last, recipe) = found ?: return LabScreen("Log food", onBack = navigator::back) {}
    if (current == null && last != null && !last.hasAmount) return NumbersScreen(null, key.slot, navigator, key, like = last)
    val food: Food = current ?: last?.takeIf { it.hasAmount }?.asFood()
        ?: return Gone("Log food", "This food can't be found any more. Go back and search for it, or use Quick add.", navigator)

    // The recipe as it was made this time. Until it is logged it is only on this page, so leaving asks first.
    var once by rememberSaveable(stateSaver = RecipeOnceSaver) { mutableStateOf(null) }
    var changing by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    val leave = confirmLeaving(once != null, navigator::back)
    val start = once ?: recipe?.let { RecipeOnce(it) }
    if (changing && start != null) {
        return ChangeOnceScreen(
            start,
            onBack = { changing = false },
            onDone = {
                once = it.takeIf { it.isChanged }
                changing = false
            },
        )
    }
    val changed = once?.asFood()

    FoodAmountScreen(
        food = changed ?: food,
        action = if (plan) "Plan" else "Log",
        onBack = leave,
        onDone = { portion ->
            val time = slot.at(now())
            // Without the recipe's id, so that logging this again repeats these numbers instead of the saved recipe's.
            val entry = if (changed != null) portion.toEntry(time).copy(foodId = null)
            else if (current != null) portion.toEntry(time)
            else last!!.copy(day = time.day, at = time.at).with(portion)
            log.add(listOf(entry), plan) { navigator.close(key) }
        },
        // The amount chosen before the recipe was changed, or else last time's.
        start = chosen?.let { (amount, unit) -> (changed ?: food).portionLike(BigDecimal(amount), unit) } ?: last?.let((changed ?: food)::portionLike),
        left = left,
    ) { portion ->
        ProblemLine(null)
        SlotPicker(slot) { slot = it }
        if (start != null && (changed != null || isShown(RECIPE_ONCE_PART))) {
            LabSecondaryButton(if (changed == null) "Change it just this once" else "Change it again", {
                chosen = portion?.let { it.amount.toPlainString() to it.serving.label }
                changing = true
            }, icon = LabIcons.edit)
        }
        if (changed != null) LabHint("Changed just this once. Your saved recipe stays the same.")
        else if (current != null) ChangeFoodButton(current, navigator)
    }
}

/** Changes how much was eaten or planned and when, or deletes the entry. The numbers stay those that were logged. */
@Composable
fun ChangeEntryScreen(key: ChangeEntry, navigator: Navigator) {
    val id = key.entryId
    val now = LocalNow.current
    val (shown, failed) = watch("change-$id", { get(if (key.planned) PLANNED_FOOD else FOOD_ENTRY, id) })
    if (failed) return LabScreen("Change entry", onBack = navigator::back) { LabUnreadable() }
    val record = shown ?: return LabScreen("Change entry", onBack = navigator::back) {}
    val entry = record.data
    if (!entry.hasAmount) return NumbersScreen(record, Slot(plan = key.planned), navigator, key)

    val log = rememberFoodLog()
    // The real date, not "today", which would become another day if this page is still open at midnight.
    var slot by rememberSaveable(stateSaver = Slot.Saver) { mutableStateOf(Slot(entry.day, entry.at.hour, key.planned)) }
    val food = entry.asFood()
    FoodAmountScreen(
        food = food,
        action = "Save",
        onBack = navigator::back,
        onDone = { portion ->
            val changed = entry.movedTo(slot, now()).with(portion)
            log.change(record, changed, key.planned) { navigator.close(key) }
        },
        start = food.portionLike(entry),
    ) {
        ProblemLine(null)
        SlotPicker(slot, plans = key.planned, isSaved = true) { slot = it }
        LabSecondaryButton(if (key.planned) "Remove from plan" else "Delete", { log.delete(listOf(record), key.planned) { navigator.close(key) } }, icon = LabIcons.delete)
    }
}

/**
 * Only numbers: a quick add, or an entry that never had an amount.
 *
 * @param record the entry to change, if any.
 * @param key this screen's own.
 * @param start where a new entry goes. For [record], only whether it is planned.
 * @param like an entry to log again, with its numbers filled in.
 */
@Composable
fun NumbersScreen(record: Record<FoodEntry>?, start: Slot, navigator: Navigator, key: NavKey, like: FoodEntry? = null) {
    val log = rememberFoodLog()
    val now = LocalNow.current
    val old = record?.data ?: like
    var slot by rememberSaveable(stateSaver = Slot.Saver) { mutableStateOf(record?.data?.let { Slot(it.day, it.at.hour, start.plan) } ?: start) }
    val plan = if (record != null) start.plan else slot.isPlan()
    val name = rememberTextFieldState(old?.name?.takeIf { it != QUICK_ADD_NAME }.orEmpty())
    var typingName by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(Nutrient.ENERGY) }
    val focus = LocalFocusManager.current
    val fields = listOf(Nutrient.ENERGY to "Calories", Nutrient.PROTEIN to "Protein", Nutrient.CARBS to "Carbs", Nutrient.FAT to "Fat")
        .associate { (n, label) ->
            val saved = old?.nutrients?.let(n.of)
            n to NumberBox(label, saved, saved?.let { n.shown(it) }, rememberNumberEntry(saved?.let { n.shown(it) }, if (n == Nutrient.ENERGY) 0 else 1, 5))
        }
    val typed = Nutrients(
        fields.getValue(Nutrient.ENERGY).value, fields.getValue(Nutrient.PROTEIN).value,
        fields.getValue(Nutrient.CARBS).value, fields.getValue(Nutrient.FAT).value, old?.fiberMg,
    )
    var problem by remember(typed) { mutableStateOf<String?>(null) }
    val fromMacros = typed.caloriesFromMacros().takeIf { typed.energyCal == null }

    fun save() {
        val time = slot.at(now())
        val numbers = if (fromMacros != null) typed.copy(energyCal = fromMacros) else typed
        val title = name.text.toString().trim().ifEmpty { QUICK_ADD_NAME }
        val base = record?.data?.movedTo(slot, now())
            ?: like?.copy(day = time.day, at = time.at)
            ?: FoodEntry(time.day, time.at, title, null, QUICK_ADD, null, null, null, numbers)
        val entry = base.copy(
            name = title, energyCal = numbers.energyCal, proteinMg = numbers.proteinMg, carbsMg = numbers.carbsMg, fatMg = numbers.fatMg,
        )
        problem = if (numbers.copy(fiberMg = null) == Nutrients.UNKNOWN) "Type at least one number first." else entry.problem
        if (problem != null) return
        if (record == null) log.add(listOf(entry), plan) { navigator.close(key) } else log.change(record, entry, plan) { navigator.close(key) }
    }

    LabScreen(
        title = if (record == null) "Quick add" else "Change entry",
        onBack = navigator::back,
        bottom = {
            // The keyboard for the name needs this space.
            if (!typingName) LabNumberPad(fields.getValue(selected).entry, if (record != null) "Save" else if (plan) "Plan" else "Log", ::save)
        },
    ) {
        ProblemLine(problem)
        for (pair in fields.entries.chunked(2)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { (n, box) ->
                    LabNumberField(
                        box.label, box.entry, selected == n && !typingName,
                        {
                            focus.clearFocus()
                            selected = n
                        },
                        Modifier.weight(1f), unit = if (n == Nutrient.ENERGY) "kcal" else "g",
                    )
                }
            }
        }
        if (fromMacros != null) LabHint("Calories worked out from the macros: ${Nutrients.UNKNOWN.copy(energyCal = fromMacros).kcalText()}")
        OutlinedTextField(
            state = name,
            modifier = Modifier.fillMaxWidth().onFocusChanged { typingName = it.isFocused },
            label = { Text("Name (optional)") },
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            onKeyboardAction = { focus.clearFocus() },
        )
        SlotPicker(slot, plans = plan, isSaved = record != null) { slot = it }
        if (record != null) LabSecondaryButton(if (plan) "Remove from plan" else "Delete", { log.delete(listOf(record), plan) { navigator.close(key) } }, icon = LabIcons.delete)
    }
}

private class NumberBox(val label: String, private val saved: Long?, private val shown: BigDecimal?, val entry: NumberEntry) {
    /** The saved number is finer than the one on screen, so it is kept unless something else was typed. */
    val value: Long?
        get() {
            val typed = entry.value ?: return null
            return if (shown != null && typed.compareTo(shown) == 0) saved else typed.movePointRight(3).toLong()
        }
}

/** 4 kcal for a gram of protein or carbs and 9 for fat. `null` when no macro is known. */
internal fun Nutrients.caloriesFromMacros(): Long? =
    if (proteinMg == null && carbsMg == null && fatMg == null) null
    else (proteinMg ?: 0) * 4 + (carbsMg ?: 0) * 4 + (fatMg ?: 0) * 9

/**
 * Moves an entry only as far as asked: the minutes stay when the hour wasn't changed. A snack after midnight that
 * counts toward the day before stays after midnight, unless it moves to the date it was really eaten.
 */
internal fun FoodEntry.movedTo(slot: Slot, now: ZonedDateTime): FoodEntry {
    val time = slot.at(now)
    val sameHour = slot.hour == at.hour
    if (time.day == day && sameHour) return this
    val eatenOn = at.toLocalDate()
    val staysLate = eatenOn > day && time.day != eatenOn && slot.hour != null && slot.hour < LATE_NIGHT_ENDS
    val date = if (staysLate) time.day.plusDays(1) else time.day
    return copy(day = time.day, at = if (sameHour) at.moved(eatenOn, date, now) else time.at.moved(time.at.toLocalDate(), if (slot.hour == null) time.at.toLocalDate() else date, now))
}

private val FoodEntry.problem get() = if (canBeSaved) null else "That's more than the app can save. Check the amount."

@Composable
private fun Gone(title: String, text: String, navigator: Navigator) {
    LabScreen(title, onBack = navigator::back) { LabCard(title = "Sorry") { Text(text) } }
}
