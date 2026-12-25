package com.thelab.food.log

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.PLANNED_FOOD
import com.thelab.core.data.Record
import com.thelab.core.isShown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.food.BarcodeScan
import com.thelab.food.EditFood
import com.thelab.food.FoodSearchScreen
import com.thelab.food.LogFood
import com.thelab.food.MyFoods
import com.thelab.food.QuickAdd
import com.thelab.food.ScanBarcode
import com.thelab.food.photo.PHOTO_PART
import com.thelab.food.photo.PhotoMeal
import java.time.ZonedDateTime

/** What is usually eaten around a slot's time. The numbers are the foods' current ones, ready to log. */
data class Usuals(val meals: List<Meal>, val foods: List<Record<FoodEntry>>)

@Composable
fun rememberUsuals(slot: Slot, now: ZonedDateTime): Watched<Usuals> {
    val time = slot.at(now)
    val clock = time.at.toLocalTime()
    val log = rememberFoodLog()
    // Every half hour is a new question.
    return watch(
        "usuals-${time.day}-${clock.hour}-${clock.minute / 30}",
        // The number of the last save makes a changed recipe count at once, not only a changed log.
        read = { rev to between(FOOD_ENTRY, time.day.minusDays(HISTORY_DAYS), time.day) },
    ) { (_, history) ->
        Usuals(
            meals = usualMeals(history.map { it.data }.filter { it.day != time.day }, time.day, clock).map { meal -> Meal(meal.entries.map { log.current(it) }) },
            foods = usualFoods(history, time.day, clock).map { it.copy(data = log.current(it.data)) },
        )
    }
}

/** Finds food to log or plan: usual foods first, and search as soon as something is typed. */
@Composable
fun AddFoodScreen(start: Slot, navigator: Navigator) {
    val now = LocalNow.current
    val log = rememberFoodLog()
    var slot by rememberSaveable(stateSaver = Slot.Saver) { mutableStateOf(start) }
    val plan = slot.isPlan()
    // What was logged with one tap on this page, to show a tick and allow taking it back.
    var added by rememberSaveable { mutableStateOf(hashMapOf<String, ArrayList<String>>()) }
    val day = slot.at(rememberNow()).day
    // The time this page opened, so that the list never moves under a thumb.
    val opened = remember(slot, day) { now() }
    val saved = watch("ids-$day-$plan", { between(if (plan) PLANNED_FOOD else FOOD_ENTRY, day, day).map { it.id }.toSet() }).value.orEmpty()

    fun isAdded(key: String) = added[key].orEmpty().any { it in saved }
    fun toggle(key: String, entries: List<FoodEntry>) {
        if (isAdded(key)) log.takeBack(added.getValue(key), entries, plan)
        else log.addNow(entries, slot.at(now()), plan) { added = HashMap(added).apply { put(key, ArrayList(it)) } }
    }

    FoodSearchScreen(
        onBack = navigator::back,
        beforeTyping = {
            SlotPicker(slot) {
                slot = it
                added = hashMapOf()
            }
            val ways = listOfNotNull(
                ("Scan" to ScanBarcode(slot)).takeIf { isShown(BarcodeScan) },
                // Claude can only suggest food that was eaten.
                ("Photo" to PhotoMeal(slot)).takeIf { isShown(PHOTO_PART) && !plan },
                "My foods" to MyFoods(slot),
                "Quick add" to QuickAdd(slot),
            )
            for (row in ways.chunked(if (ways.size == 4) 2 else 3)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (label, screen) -> LabSecondaryButton(label, { navigator.open(screen) }, Modifier.weight(1f)) }
                }
            }
            val (usuals, failed) = rememberUsuals(slot, opened)
            if (failed) LabUnreadable()
            if (usuals == null) return@FoodSearchScreen
            // A meal of one food is already in the list below.
            val meals = usuals.meals.filter { it.entries.size > 1 }
            if (meals.isNotEmpty()) {
                LabCard(title = "Usual meals") {
                    meals.forEach { meal ->
                        val key = "meal-${meal.foods.sorted()}"
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f)) { MealSummary(meal) }
                            AddButton("this meal", isAdded(key)) { toggle(key, meal.entries) }
                        }
                    }
                }
            }
            if (usuals.foods.isNotEmpty()) {
                LabCard(title = "Usual foods") {
                    usuals.foods.forEach { (id, _, food) ->
                        EntryRow(food, onClick = { navigator.open(LogFood(food.foodId, slot, id)) }) {
                            AddButton(food.name, isAdded(food.foodKey)) { toggle(food.foodKey, listOf(food)) }
                        }
                    }
                }
            } else {
                LabHint("Foods you log show up here, with the serving you had last time.")
            }
        },
        bottom = {
            UndoLine()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LabSecondaryButton("New food", { navigator.open(EditFood(logInto = slot)) }, Modifier.weight(1f))
                LabButton("Done", onClick = navigator::back, Modifier.weight(1f))
            }
        },
        onPick = { navigator.open(LogFood(it.id, slot)) },
    )
}
