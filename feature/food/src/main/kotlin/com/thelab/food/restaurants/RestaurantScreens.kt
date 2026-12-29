package com.thelab.food.restaurants

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.LabStore
import com.thelab.core.data.RESTAURANT_MENU
import com.thelab.core.data.Record
import com.thelab.core.data.RestaurantMenu
import com.thelab.core.isShown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.food.LogFood
import com.thelab.food.SearchBox
import com.thelab.food.library.Food
import com.thelab.food.library.matching
import com.thelab.food.library.usualPortion
import com.thelab.food.log.AddButton
import com.thelab.food.log.EntryRow
import com.thelab.food.log.LocalNow
import com.thelab.food.log.Slot
import com.thelab.food.log.UndoLine
import com.thelab.food.log.at
import com.thelab.food.log.isPlan
import com.thelab.food.log.kcalText
import com.thelab.food.log.rememberNow
import com.thelab.food.log.rememberOneTapLog
import com.thelab.food.log.toEntry
import com.thelab.food.log.total
import com.thelab.food.log.watch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.FileNotFoundException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

val Restaurants = FeaturePart("food.restaurants", "Restaurants", "Menus of the places you go to.")

/** The restaurants whose menus are saved, for logging into [slot]. */
@Serializable
data class ChooseRestaurant(val slot: Slot = Slot()) : NavKey

/** @property id of the saved menu. */
@Serializable
data class OpenMenu(val id: String, val slot: Slot = Slot()) : NavKey

internal fun EntryProviderScope<NavKey>.restaurantScreens(navigator: Navigator) {
    entry<ChooseRestaurant> { ChooseRestaurantScreen(it, navigator) }
    entry<OpenMenu> { MenuScreen(it, navigator) }
}

@Composable
private fun ChooseRestaurantScreen(key: ChooseRestaurant, navigator: Navigator) {
    val app = LocalContext.current.applicationContext
    val model = viewModel { MenusModel(LabStore.of(app), app.contentResolver) }
    val open = rememberLauncherForActivityResult(OpenDocument()) { it?.let(model::add) }
    val (menus, failed) = watch("menus", { all(RESTAURANT_MENU).sortedBy { it.data.name.lowercase() } })
    val today = rememberNow().toLocalDate()
    LabScreen(
        title = "Restaurants",
        onBack = navigator::back,
        bottom = {
            model.message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            // Any type of file, because some places forget what type a file is.
            LabSecondaryButton("Add menus from a file", { open.launch(arrayOf("*/*")) }, enabled = !model.busy, icon = LabIcons.file)
        },
    ) {
        if (failed) LabUnreadable()
        if (menus == null) return@LabScreen
        if (menus.isEmpty()) {
            LabHint("No menus yet. Ask Claude for a menu file with the places you go to, save it on this phone, then add it below.")
            return@LabScreen
        }
        LabCard(title = "Your places", icon = LabIcons.place) {
            menus.forEachIndexed { i, (id, _, menu) ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(
                    Modifier.fillMaxWidth().clickable { navigator.open(OpenMenu(id, key.slot)) }.heightIn(min = 60.dp).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(menu.name, style = MaterialTheme.typography.bodyLarge)
                    LabHint("${if (menu.items.size == 1) "1 item" else "${menu.items.size} items"} · checked ${DATE.format(menu.checkedOn)}")
                    if (menu.isOld(today)) LabHint(OLD)
                }
            }
        }
    }
}

/** Everything on one menu. The plus logs one serving, and tapping several adds up a build-your-own meal. */
@Composable
private fun MenuScreen(key: OpenMenu, navigator: Navigator) {
    val (found, failed) = watch("menu-${key.id}", { listOfNotNull(get(RESTAURANT_MENU, key.id)) })
    val record = found?.firstOrNull()
    if (record == null) {
        LabScreen("Menu", onBack = navigator::back) {
            if (failed) LabUnreadable()
            if (found != null) LabHint("This menu was removed.")
        }
        return
    }
    val menu = record.data
    val foods = remember(record) { record.foods() }
    val now = LocalNow.current
    val time = key.slot.at(now())
    val oneTap = rememberOneTapLog(key.slot)
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    val sections = menu.items.map { it.section }.distinct()
    var chosen by rememberSaveable { mutableStateOf(sections.first()) }
    // A coffee menu has hundreds of drinks under one heading, too many to draw at once.
    var shownItems by rememberSaveable(chosen) { mutableIntStateOf(AT_ONCE) }
    val section = if (chosen in sections) chosen else sections.first()

    @Composable
    fun Items(title: String, shown: List<Food>) = LabCard(title = title) {
        shown.forEachIndexed { i, food ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val entry = food.usualPortion().toEntry(time)
            // The page's title already says which restaurant it is.
            EntryRow(entry.copy(brand = null), onClick = { focus.clearFocus(); navigator.open(LogFood(food.id, key.slot)) }) {
                AddButton(food.name, oneTap.isAdded(food.id)) { oneTap.toggle(food.id, listOf(entry)) }
            }
        }
    }

    LabScreen(
        title = menu.name,
        onBack = navigator::back,
        bottom = {
            val added = foods.filter { oneTap.isAdded(it.id) }
            if (added.size > 1) LabHint("${if (key.slot.isPlan()) "Planned" else "Added"} here: ${added.size} items, ${added.map { it.usualPortion().nutrients }.total().kcalText()}")
            UndoLine()
            LabButton("Done", navigator::back)
        },
    ) {
        SearchBox(query, { query = it }, focus::clearFocus, hint = "Search this menu")
        if (query.isNotBlank()) {
            // Naming the restaurant again would match everything on its menu.
            val matches = remember(foods, query) {
                val byId = foods.associateBy { it.id }
                foods.map { it.copy(brand = null) }.matching(query).map { byId.getValue(it.id) }
            }
            if (matches.isEmpty()) LabHint("Nothing on this menu matches “${query.trim()}”.") else Items("Matches", matches.take(AT_ONCE))
        } else {
            if (isShown(ORDER_PART)) LabSecondaryButton("What should I order?", { focus.clearFocus(); navigator.open(OrderFrom(key.id, key.slot)) }, icon = LabIcons.question)
            if (sections.size > 1) LabChips(sections, listOf(section), { it }, { chosen = it }, inOneRow = true)
            val listed = foods.zip(menu.items).filter { (_, item) -> item.section == section }.map { it.first }
            Items(section, listed.take(shownItems))
            if (listed.size > shownItems) LabSecondaryButton("Show more (${listed.size - shownItems} left)", { shownItems += AT_ONCE })
        }
        LabHint("From ${menu.source}, checked ${DATE.format(menu.checkedOn)}.")
        if (menu.isOld(rememberNow().toLocalDate())) LabHint(OLD)
        RemoveMenu(record)
    }
}

@Composable
private fun RemoveMenu(record: Record<RestaurantMenu>) {
    val app = LocalContext.current.applicationContext
    val model = viewModel(key = "remove-${record.id}") { MenusModel(LabStore.of(app), app.contentResolver) }
    var asking by rememberSaveable { mutableStateOf(false) }
    LabSecondaryButton("Remove this menu", { asking = true })
    model.message?.let { LabHint(it) }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Remove ${record.data.name}?") },
        text = { Text("What you already logged stays. You can add the menu again from its file.") },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                model.remove(record.id)
            }) { Text("Remove") }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}

private class MenusModel(private val store: LabStore, private val files: ContentResolver) : ViewModel() {
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    fun add(file: Uri) = run("That file couldn't be opened. No menu was changed.") {
        val menus = withContext(Dispatchers.IO) { (files.openInputStream(file) ?: throw FileNotFoundException()).use(::readMenuFile) }
        val saved = store.edit { saveMenus(menus) }
        if (saved.isEmpty()) "The menus you have are newer than the ones in that file." else "Added ${saved.joinToString()}."
    }

    fun remove(id: String) = run("The menu couldn't be removed.") {
        store.edit { clear(RESTAURANT_MENU, id) }
        null
    }

    private fun run(failed: String, block: suspend () -> String?) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            message = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: BadMenuFile) {
                when (e.reason) {
                    BadMenuFile.Reason.NOT_MENUS -> "That file isn't a menu file for The Lab. No menu was changed."
                    BadMenuFile.Reason.DAMAGED -> "That menu file has a mistake in it, so it can't be used. No menu was changed."
                    BadMenuFile.Reason.NEWER_APP -> "That file is for a newer version of The Lab. Update the app, then try again."
                }
            } catch (_: Exception) {
                failed
            } finally {
                busy = false
            }
        }
    }
}

/** Restaurants change recipes and portions every few months. */
internal fun RestaurantMenu.isOld(today: LocalDate) = checkedOn.plusMonths(6) < today

private const val AT_ONCE = 50
internal const val OLD = "These numbers are over 6 months old. Ask Claude for a newer menu file."
internal val DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
