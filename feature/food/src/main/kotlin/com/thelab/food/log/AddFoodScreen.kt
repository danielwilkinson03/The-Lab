package com.thelab.food.log

import androidx.annotation.DrawableRes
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
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Record
import com.thelab.core.isShown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabTile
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
import com.thelab.food.photo.TYPE_PART
import com.thelab.food.photo.TypeMeal
import com.thelab.food.restaurants.ChooseRestaurant
import com.thelab.food.restaurants.ORDER_PART
import com.thelab.food.restaurants.Restaurants
import com.thelab.food.restaurants.WhatToOrder
import java.time.ZonedDateTime

/** What is usually eaten around a slot's time. The numbers are the foods' current ones, ready to log. */
data class Usuals(val meals: List<Meal>, val foods: List<Record<FoodEntry>>)

@Composable
fun rememberUsuals(slot: Slot, now: ZonedDateTime): Watched<Usuals> {
    val time = slot.at(now)
    val clock = time.at.toLocalTime()
    val log = rememberFoodLog()
    // Every half hour is a new question.
    val read = watch(
        "usuals-${time.day}-${clock.hour}-${clock.minute / 30}",
        // The number of the last save makes a changed recipe count at once, not only a changed log.
        read = { rev to between(FOOD_ENTRY, time.day.minusDays(HISTORY_DAYS), time.day) },
    ) { (_, history) ->
        Usuals(
            meals = usualMeals(history.map { it.data }.filter { it.day != time.day }, time.day, clock).map { meal -> Meal(meal.entries.map { log.current(it) }) },
            foods = usualFoods(history, time.day, clock).map { it.copy(data = log.current(it.data)) },
        )
    }
    // The last answer stays until the next one is there. A meal that went away meanwhile would move the buttons below it.
    val last = remember { mutableStateOf(read) }
    if (read.value != null || read.failed) last.value = read
    return last.value
}

internal class WayToLog(val label: String, @get:DrawableRes val icon: Int, val screen: NavKey)

/** Everything but searching, each with its own page. */
@Composable
internal fun waysToLog(slot: Slot): List<WayToLog> = listOfNotNull(
    WayToLog("Scan", LabIcons.scan, ScanBarcode(slot)).takeIf { isShown(BarcodeScan) },
    // Claude can only suggest food that was eaten.
    WayToLog("Photo", LabIcons.camera, PhotoMeal(slot)).takeIf { isShown(PHOTO_PART) && !slot.isPlan() },
    WayToLog("Type it", LabIcons.note, TypeMeal(slot)).takeIf { canType(slot) },
    WayToLog("My foods", LabIcons.bookmark, MyFoods(slot)),
    WayToLog("Quick add", LabIcons.quick, QuickAdd(slot)),
    WayToLog("Restaurants", LabIcons.place, ChooseRestaurant(slot)).takeIf { isShown(Restaurants) },
    WayToLog("What to order", LabIcons.question, WhatToOrder(slot)).takeIf { isShown(ORDER_PART) },
)

/** Claude can only suggest food that was eaten. */
@Composable
private fun canType(slot: Slot) = isShown(TYPE_PART) && !slot.isPlan()

@Composable
internal fun WaysToLog(ways: List<WayToLog>, inARow: Int = if (ways.size == 4) 2 else 3, onOpen: (NavKey) -> Unit) {
    for (row in ways.chunked(inARow)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { LabTile(it.label, it.icon, { onOpen(it.screen) }, Modifier.weight(1f)) }
        }
    }
}

/** Finds food to log or plan: usual foods first, and search as soon as something is typed. */
@Composable
fun AddFoodScreen(start: Slot, navigator: Navigator) {
    val now = LocalNow.current
    var slot by rememberSaveable(stateSaver = Slot.Saver) { mutableStateOf(start) }
    val oneTap = rememberOneTapLog(slot)
    val day = slot.at(rememberNow()).day
    // The time this page opened, so that the list never moves under a thumb.
    val opened = remember(slot, day) { now() }

    val typeMeal = { typed: String -> navigator.open(TypeMeal(slot, typed)) }.takeIf { canType(slot) }
    FoodSearchScreen(
        onWholeMeal = typeMeal,
        onBack = navigator::back,
        beforeTyping = {
            SlotPicker(slot) { slot = it }
            WaysToLog(waysToLog(slot), onOpen = navigator::open)
            val (usuals, failed) = rememberUsuals(slot, opened)
            if (failed) LabUnreadable()
            if (usuals == null) return@FoodSearchScreen
            // A meal of one food is already in the list below.
            val meals = usuals.meals.filter { it.entries.size > 1 }
            if (meals.isNotEmpty()) {
                LabCard(title = "Usual meals", icon = LabIcons.usual) {
                    meals.forEach { meal ->
                        val key = "meal-${meal.foods.sorted()}"
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f)) { MealSummary(meal) }
                            AddButton("this meal", oneTap.isAdded(key)) { oneTap.toggle(key, meal.entries) }
                        }
                    }
                }
            }
            if (usuals.foods.isNotEmpty()) {
                LabCard(title = "Usual foods", icon = LabIcons.usual) {
                    usuals.foods.forEach { (id, _, food) ->
                        EntryRow(food, onClick = { navigator.open(LogFood(food.foodId, slot, id)) }) {
                            AddButton(food.name, oneTap.isAdded(food.foodKey)) { oneTap.toggle(food.foodKey, listOf(food)) }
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
                LabSecondaryButton("New food", { navigator.open(EditFood(logInto = slot)) }, Modifier.weight(1f), icon = LabIcons.add)
                LabButton("Done", onClick = navigator::back, Modifier.weight(1f))
            }
        },
        onPick = { navigator.open(LogFood(it.id, slot)) },
    )
}
