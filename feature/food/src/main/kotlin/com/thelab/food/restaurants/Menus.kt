package com.thelab.food.restaurants

import com.thelab.core.data.Editor
import com.thelab.core.data.RESTAURANT_MENU
import com.thelab.core.data.Record
import com.thelab.core.data.RestaurantMenu
import com.thelab.food.library.Food
import com.thelab.food.library.FoodOrigin
import com.thelab.food.library.Measure
import com.thelab.food.library.Serving
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.io.InputStream
import java.math.BigDecimal

/*
 * Menus of the restaurants the owner goes to. They come from a file instead of with the app: this repo is public, and
 * where someone eats is private. docs/FOOD_DATA.md says how to make the file.
 */

/** Starts the id of a saved menu and of each food on it, as in "menu-examplegrill" and "menu-examplegrill-lemonade". */
internal const val MENU_PREFIX = "menu-"

/** Everything on the menu, ready to log. */
internal fun Record<RestaurantMenu>.foods(): List<Food> = data.items.map { item ->
    val grams = item.servingWeightMg?.let { BigDecimal.valueOf(it, 3) }
    val size = grams ?: BigDecimal.ONE
    Food(
        id = "$id-${item.id}",
        name = item.name,
        brand = data.name,
        origin = FoodOrigin.MENU,
        measure = if (grams == null) Measure.SERVINGS else Measure.GRAMS,
        per = size,
        nutrients = item.nutrients,
        servings = listOf(Serving(item.servingName, size)),
    )
}

/** One or more menus, as `food-data/make_menu_file.py` writes them. */
@Serializable
internal class MenuFile(val format: String, val menus: List<Entry>) {
    /** @property id the restaurant's short name. A newer file uses the same one, to replace the menu. */
    @Serializable
    class Entry(val id: String, val menu: RestaurantMenu)

    init {
        require(format == FORMAT) { "not a menu file" }
        require(menus.isNotEmpty() && menus.all { SHORT_NAME.matches(it.id) }) { "a menu needs a short name" }
        require(menus.distinctBy { it.id }.size == menus.size) { "a restaurant is listed twice" }
    }

    companion object {
        const val FORMAT = "the-lab-menus-1"
        private val SHORT_NAME = Regex("[a-z0-9]{3,40}")
    }
}

/** The file can't be used, and no menu was changed. */
internal class BadMenuFile(val reason: Reason, cause: Throwable? = null) : IOException("Not usable as menus: $reason", cause) {
    enum class Reason { NOT_MENUS, DAMAGED, NEWER_APP }
}

internal fun readMenuFile(input: InputStream): MenuFile {
    // Someone may pick a video by mistake. The menus of every large US chain together are smaller than this.
    val bytes = input.readNBytes(LARGEST + 1)
    if (bytes.size > LARGEST) throw BadMenuFile(BadMenuFile.Reason.NOT_MENUS)
    val json = try {
        Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
    } catch (e: SerializationException) {
        throw BadMenuFile(BadMenuFile.Reason.NOT_MENUS, e)
    }
    val format = (json?.get("format") as? JsonPrimitive)?.content.orEmpty()
    if (!format.startsWith("the-lab-menus-")) throw BadMenuFile(BadMenuFile.Reason.NOT_MENUS)
    if (format != MenuFile.FORMAT) throw BadMenuFile(BadMenuFile.Reason.NEWER_APP)
    return try {
        Json.decodeFromJsonElement(MenuFile.serializer(), json!!)
    } catch (e: IllegalArgumentException) { // Includes everything the JSON reader throws.
        throw BadMenuFile(BadMenuFile.Reason.DAMAGED, e)
    }
}

/** Saves the menus in [file], and returns the names of those that were. A menu already here that was checked later stays. */
internal fun Editor.saveMenus(file: MenuFile): List<String> = file.menus.mapNotNull { (id, menu) ->
    val here = get(RESTAURANT_MENU, MENU_PREFIX + id)?.data
    if (here != null && here.checkedOn > menu.checkedOn) return@mapNotNull null
    try {
        set(RESTAURANT_MENU, MENU_PREFIX + id, menu)
    } catch (e: IllegalArgumentException) {
        throw BadMenuFile(BadMenuFile.Reason.DAMAGED, e)
    }
    menu.name
}

private operator fun MenuFile.Entry.component1() = id
private operator fun MenuFile.Entry.component2() = menu

private const val LARGEST = 10_000_000
