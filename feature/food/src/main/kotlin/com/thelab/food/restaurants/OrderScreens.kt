package com.thelab.food.restaurants

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.DayStatus
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.RESTAURANT_MENU
import com.thelab.core.data.Record
import com.thelab.core.data.RestaurantMenu
import com.thelab.core.data.withPlanned
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.BuildWithClaudeButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.asName
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.food.SearchBox
import com.thelab.food.log.HISTORY_DAYS
import com.thelab.food.log.LocalNow
import com.thelab.food.log.LogTime
import com.thelab.food.log.ProblemLine
import com.thelab.food.log.Slot
import com.thelab.food.log.Watched
import com.thelab.food.log.addNow
import com.thelab.food.log.at
import com.thelab.food.log.foodKey
import com.thelab.food.log.hourName
import com.thelab.food.log.inSentence
import com.thelab.food.log.isAround
import com.thelab.food.log.isPlan
import com.thelab.food.log.lineIn
import com.thelab.food.log.rememberFoodLog
import com.thelab.food.log.rememberNow
import com.thelab.food.log.shortName
import com.thelab.food.log.watch
import com.thelab.food.photo.MealPhotos
import com.thelab.food.photo.PhotoWords
import com.thelab.food.photo.SharePhotoScreen
import com.thelab.food.photo.whenAndLeft
import com.thelab.food.plan.OpenText
import com.thelab.food.plan.PLAN_PART
import com.thelab.food.plan.plannedMeals
import com.thelab.food.plan.upToDate
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.today.DayFood
import com.thelab.food.today.Idea
import com.thelab.food.today.IdeaCard
import com.thelab.food.today.dayFood
import com.thelab.food.today.left
import com.thelab.food.today.line
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

val ORDER_PART = FeaturePart("food.order", "What should I order?", "Finds what fits what's left on a restaurant's menu, or asks Claude about one you photograph")

/** Asks where the owner eats, for an order that goes into [slot]. */
@Serializable
data class WhatToOrder(val slot: Slot = Slot()) : NavKey

/** @property id of the saved menu to order from. */
@Serializable
data class OrderFrom(val id: String, val slot: Slot = Slot()) : NavKey

/** Shares a photo of a menu with Claude. */
@Serializable
data class PhotoMenu(val slot: Slot = Slot()) : NavKey

internal fun EntryProviderScope<NavKey>.orderScreens(navigator: Navigator) {
    entry<WhatToOrder> { WhatToOrderScreen(it, navigator) }
    entry<OrderFrom> { OrderScreen(it, navigator) }
    entry<PhotoMenu> { PhotoMenuScreen(it, navigator) }
}

/** The day an order counts toward. [usual] is the share of it that a meal at this time mostly takes. */
private class OrderDay(val day: DayFood, val hasPlan: Boolean, val usual: Share)

/** @param time doesn't have to be exact: every half hour is a new question. */
@Composable
private fun rememberOrderDay(time: LogTime): Watched<OrderDay> {
    val log = rememberFoodLog()
    val planShown = isShown(PLAN_PART)
    val targetsShown = isShown(TARGETS_PART)
    val clock = time.at.toLocalTime()
    return watch(
        "order-day-${time.day}-${clock.hour}-${clock.minute / 30}-$planShown-$targetsShown",
        read = { Triple(dayFood(time.day), if (planShown) plannedMeals(time.day) else emptyList(), between(FOOD_ENTRY, time.day.minusDays(HISTORY_DAYS), time.day)) },
    ) { (day, meals, history) ->
        val planned = log.upToDate(meals).flatMap { it.entries }
        val withPlan = day.copy(food = day.food.withPlanned(planned))
        val isLast = planned.any { it.at > time.at && !it.isAround(clock) }
        OrderDay(
            if (targetsShown) withPlan else withPlan.copy(targets = null, type = null, shiftCal = 0),
            planned.isNotEmpty(),
            usualShare(history.map { it.data }, time.day, clock, isLast),
        )
    }
}

@Composable
private fun WhatToOrderScreen(key: WhatToOrder, navigator: Navigator) {
    val menusShown = isShown(Restaurants)
    val (menus, failed) = watch("order-places-$menusShown", { if (menusShown) all(RESTAURANT_MENU).map { it.id to it.data.name }.sortedBy { it.second.lowercase() } else emptyList() })
    val time = key.slot.at(rememberNow())
    val day = rememberOrderDay(time)
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    val found = remember(menus, query) { menus.orEmpty().placesLike(query) { it.second } }
    fun open(id: String) {
        focus.clearFocus()
        navigator.open(OrderFrom(id, key.slot))
    }
    LabScreen(title = "What should I order?", onBack = navigator::back) {
        if (failed) LabUnreadable()
        if (menus == null) return@LabScreen
        SearchBox(query, { query = it }, onSearch = { if (query.isBlank() || found.isEmpty()) focus.clearFocus() else open(found.first().first) }, hint = "Where are you eating?")
        if (found.isNotEmpty()) {
            LabCard(title = "Your places", icon = LabIcons.place) {
                found.forEachIndexed { i, (id, name) ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(Modifier.fillMaxWidth().clickable { open(id) }.heightIn(min = 52.dp).padding(vertical = 8.dp), verticalArrangement = Arrangement.Center) {
                        Text(name, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        val typed = query.asName(60)
        LabCard(title = if (typed.isNotEmpty() && found.isEmpty()) "“$typed” isn't saved on this phone" else "Somewhere else?", icon = LabIcons.search) {
            LabHint(if (typed.isEmpty()) "Type its name to ask Claude, or take a photo of the menu there." else "Claude can look up its menu, or read a photo of it, and pick what fits what you have left.")
            Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                val ready = day.value != null || day.failed
                if (typed.isNotEmpty()) BuildWithClaudeButton("Ask Claude about $typed", if (ready) orderText(typed, time, day.value?.day) else null)
                LabSecondaryButton("Photo of a menu", { focus.clearFocus(); navigator.open(PhotoMenu(key.slot)) }, icon = LabIcons.camera)
            }
        }
    }
}

/** Orders from one saved menu, each logged or planned with one tap. */
@Composable
private fun OrderScreen(key: OrderFrom, navigator: Navigator) {
    val log = rememberFoodLog()
    val now = LocalNow.current
    val today = rememberNow().toLocalDate()
    // The time this page opened, so that the orders never move under a thumb.
    val time = remember(today) { key.slot.at(now()) }
    val isPlan = key.slot.isPlan()
    val (found, failed) = watch("menu-${key.id}", { listOfNotNull(get(RESTAURANT_MENU, key.id)) })
    val (shown, dayFailed) = rememberOrderDay(time)
    val menu = found?.firstOrNull()
    if (menu == null || shown == null) {
        LabScreen("What should I order?", onBack = navigator::back) {
            if (failed || dayFailed) LabUnreadable()
            if (found != null && menu == null) LabHint("This menu was removed.")
        }
        return
    }
    var by by rememberSaveable { mutableStateOf<OrderBy?>(null) }
    var share by rememberSaveable { mutableStateOf<Share?>(null) }
    var without by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val hasTarget = shown.day.targets?.energyCal != null
    val hasProtein = remember(menu) { menu.data.items.any { it.nutrients.proteinMg != null } }
    val ways = OrderBy.entries.filter { (it != OrderBy.FIT || hasTarget) && (it != OrderBy.PROTEIN || hasProtein) }
    val chosenShare = share ?: shown.usual
    val chosenBy = by?.takeIf { it in ways } ?: ways.first()
    // The last answer stays until the next one is there, so that nothing jumps.
    var answer by remember { mutableStateOf<Orders?>(null) }
    LaunchedEffect(menu, shown, time, chosenBy, chosenShare, without) {
        answer = withContext(Dispatchers.Default) { shown.day.orders(menu, time, chosenBy, if (hasTarget) chosenShare else Share.ALL, without.toSet()) }
    }
    val orders = answer
    val shownWays = if (orders?.onlyDrinks == true) ways - OrderBy.FIT else ways

    LabScreen(
        title = menu.data.name,
        onBack = navigator::back,
        actions = { AskClaudeButton(orders?.ideas?.takeIf { it.isNotEmpty() }?.let { askAboutOrders(menu, shown.day, it, time) }) },
        bottom = { ProblemLine(null) },
    ) {
        val which = time.day.shortName(today).inSentence().let { if (it.first().isLowerCase()) it else "on $it" }
        LabCard(title = if (!hasTarget) "Eaten${if (shown.hasPlan) " and planned" else ""} $which" else if (shown.hasPlan) "Left $which after your plan" else "Left $which", icon = LabIcons.eaten) {
            OpenText(shown.day)
            if (hasTarget && shown.day.food.status == DayStatus.MISSING) LabHint("Nothing is logged yet, so this is the whole day.")
            if (hasTarget && shown.day.left().any { it.isLeast }) LabHint("Some food that day isn't logged or has numbers missing, so there may be less left.")
            if (!hasTarget) LabHint("Choose a phase in the Food tab to see what fits.")
        }
        if (orders == null) return@LabScreen
        LabChips(shownWays, listOf(if (chosenBy in shownWays) chosenBy else OrderBy.LIGHT), { it.label }, { by = it }, inOneRow = true)
        if (hasTarget && !orders.goesOver && !orders.onlyDrinks && chosenBy != OrderBy.LIGHT) {
            LabHint("How much of it is for this meal?")
            LabChips(Share.entries, listOf(chosenShare), { it.label }, { share = it }, inOneRow = true)
        }
        if (orders.goesOver) LabHint("No meal here fits in the calories you have left. These go over the least.")
        if (orders.onlyDrinks && orders.ideas.isNotEmpty()) LabHint("This menu has no meals, so these are drinks and sweets.")
        orders.ideas.forEachIndexed { i, idea ->
            key(idea.foods.map { it.foodKey }) {
                val slotTime = { key.slot.at(now()) }
                IdeaCard(
                    idea,
                    title = "Order this: ".takeIf { i == 0 && chosenBy == OrderBy.FIT && !orders.goesOver && !orders.onlyDrinks }.orEmpty() + idea.foods.joinToString(" + ") { it.name },
                    onLeaveOut = { without = ArrayList(without + it.foodKey) },
                    onLog = if (isPlan) null else ({ log.addNow(idea.foods, slotTime()) { navigator.close(key) } }),
                    logText = if (key.slot.hour == null && time.day == today) "Log now" else "Log at ${hourName(time.at.hour)}",
                    planText = if (isPlan) "Plan for ${hourName(time.at.hour)}" else null,
                    onPlan = { log.addNow(idea.foods, slotTime(), plan = true) { navigator.close(key) } },
                )
            }
        }
        if (orders.ideas.isEmpty()) LabHint(if (without.isEmpty()) "There is nothing on this menu to suggest." else "Nothing else on this menu fits.")
        if (without.isNotEmpty()) LabSecondaryButton("Bring back what I left out", { without = arrayListOf() })
        LabSecondaryButton("See the whole menu", { navigator.open(OpenMenu(key.id, key.slot)) }, icon = LabIcons.list)
        if (!hasProtein) LabHint("This menu gives only calories, so protein can't be compared.")
        LabHint("${if (orders.onlyDrinks) "" else "${if (orders.withoutBreakfast) "Breakfast, most drinks" else "Most drinks"}, desserts, sauces and extras are left out here, so add those from the menu. "}Numbers are from ${menu.data.source}, checked ${DATE.format(menu.data.checkedOn)}.")
        if (menu.data.isOld(today)) LabHint(OLD)
    }
}

private val MENU_WORDS = PhotoWords(
    title = "Photo of a menu",
    steps = listOf(
        "1. Take or choose a photo of the menu.",
        "2. Share it with Claude, which picks what fits what you have left, and says what to swap or leave off.",
        "3. Tell Claude what you ordered. Once Claude is connected in Settings, approve it under Claude's suggestions on Today.",
    ),
    note = "Claude's numbers for a menu are estimates. More than one page? Add the other photos in Claude before you send.",
    next = "Send it in Claude. When you've ordered, tell it what you got, so that it can suggest the entry for your log.",
    hint = "If only the photo arrived, ask Claude what to order with what you have left in The Lab.",
    longest = MealPhotos.LONGEST_SIDE_TO_READ,
)

@Composable
private fun PhotoMenuScreen(key: PhotoMenu, navigator: Navigator) {
    val time = key.slot.at(rememberNow())
    val (shown, failed) = rememberOrderDay(time)
    SharePhotoScreen(MENU_WORDS, if (shown != null || failed) orderText(null, time, shown?.day) else null, navigator)
}

/** What Claude gets to pick an order: from the photo that goes along, or from the menu of [place]. */
internal fun orderText(place: String?, time: LogTime, day: DayFood?): String = listOfNotNull(
    if (place == null) "This is the menu where I'm eating. What should I order?"
    else "I'm eating at the restaurant named “$place”. What should I order? Look up its menu and the nutrition numbers it publishes. Search only for the restaurant and its food, and never put my numbers in a search.",
    "Rank up to 4 choices by how well they fit what I have left, and reach my protein first. Keep room for what I may still eat that day. For each, give calories, protein, carbs and fat, " +
        "say whether they are published or your estimate, and say what to swap or leave off to make it fit better. Start with the one you'd pick.",
    "Don't log anything yet. When I say what I ordered, suggest it as one food entry, marked as an estimate, with the connector of The Lab, the app I track my food in, so that I can approve it there. " +
        "If you don't have that connector, write the numbers out for me instead.",
    "",
    *whenAndLeft("Eating", time, day).toTypedArray(),
).joinToString("\n")

/** The page for Claude. */
internal fun askAboutOrders(menu: Record<RestaurantMenu>, day: DayFood, ideas: List<Idea>, time: LogTime): String = askClaudeText(
    "Ideas from the app for what to order at ${menu.data.name.asName(60)} on ${time.day.inFull()}. None of this has been eaten yet.",
    "Left of my targets now: ${day.line()}",
    *ideas.flatMapIndexed { i, idea -> listOf("", "Idea ${i + 1}:") + idea.foods.map { it.lineIn(it.day) } + "Left after it: ${idea.after.line()}" }.toTypedArray(),
)
