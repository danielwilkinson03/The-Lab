package com.thelab.food.library

import android.annotation.SuppressLint
import android.content.Context
import com.thelab.core.data.CUSTOM_FOOD
import com.thelab.core.data.LabStore
import com.thelab.core.data.RECIPE
import com.thelab.core.data.RESTAURANT_MENU
import com.thelab.core.data.Reader
import com.thelab.core.data.customFoodByBarcode
import com.thelab.core.data.withoutLeadingZeros
import com.thelab.food.custom.CUSTOM_PREFIX
import com.thelab.food.custom.RECIPE_PREFIX
import com.thelab.food.custom.asFood
import com.thelab.food.custom.ownFoods
import com.thelab.food.library.UsdaFoods.Prefixes
import com.thelab.food.library.UsdaFoods.Shelf
import com.thelab.food.restaurants.MENU_PREFIX
import com.thelab.food.restaurants.foods
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Every food that can be looked up, all of it stored on the phone. Search and barcode scanning both go through here. */
class FoodLibrary internal constructor(context: Context) {
    private val usda = UsdaFoods(context)
    private val store = LabStore.of(context)

    /** The menus as they were at one change number. They can be long, and reading them again for every letter typed is slow. */
    @Volatile private var menus: Pair<Long, List<Food>>? = null

    /** Best match first. A query that is still being typed works too. */
    suspend fun search(query: String, limit: Int = 50): List<Food> = lookUp(query, limit).foods

    /** [barcode] as scanned: UPC-A, UPC-E or EAN, with or without leading zeros. `null` when it is unknown. */
    suspend fun findBarcode(barcode: String): Food? = withContext(Dispatchers.IO) {
        val digits = barcode.filter(Char::isDigit)
        // What the owner typed from the label in their hand beats the USDA's copy of it.
        val codes = listOfNotNull(expandUpcE(digits)?.trimStart('0'), withoutLeadingZeros(digits))
        codes.firstNotNullOfOrNull { code -> own { customFoodByBarcode(code) }?.asFood() }
            ?: codes.filter { it.length >= 6 }.firstNotNullOfOrNull { usda.findBarcode(it.toLong()) }
    }

    /** The food with this [Food.id], or the owner's own version when they corrected it since. */
    suspend fun find(id: String): Food? = withContext(Dispatchers.IO) {
        fun number(prefix: String) = if (id.startsWith(prefix)) id.removePrefix(prefix).toLongOrNull() else null
        when {
            id.startsWith(CUSTOM_PREFIX) -> store.read { get(CUSTOM_FOOD, id.removePrefix(CUSTOM_PREFIX)) }?.asFood()
            id.startsWith(RECIPE_PREFIX) -> store.read { get(RECIPE, id.removePrefix(RECIPE_PREFIX)) }?.asFood()
            id.startsWith(MENU_PREFIX) -> store.read { menuFoods() }.find { it.id == id }
            else -> number(UsdaFoods.FDC_PREFIX)?.let(usda::findFdcId) ?: number(UsdaFoods.BARCODE_PREFIX)?.let { code -> own { customFoodByBarcode("$code") }?.asFood() ?: usda.findBarcode(code) }
        }
    }

    internal suspend fun lookUp(query: String, limit: Int = 50): Matches = withContext(Dispatchers.IO) {
        if (query.count(Char::isDigit) >= 8 && query.none(Char::isLetter)) {
            return@withContext Matches(listOfNotNull(findBarcode(query)))
        }
        val words = searchWords(query)
        if (!isLongEnough(query)) return@withContext Matches(emptyList())
        val all = own { ownFoods() }.orEmpty()
        val onMenus = own { menuFoods() }.orEmpty()
        val replaced = all.mapNotNull { it.barcode }.toSet()
        // The owner's foods come first, and stand in for the packaged food they were typed in to correct.
        fun ownAnd(words: List<String>, usda: List<Food>): List<Food> {
            val typed = words.joinToString(" ")
            // A restaurant's food leads only when the restaurant was named. A search for "chicken" is mostly about chicken.
            val (named, other) = onMenus.matching(typed).partition { food -> food.brand.orEmpty().hasWordFrom(words) }
            // It still comes before packaged foods, because these are the places the owner goes to.
            val (common, packaged) = usda.filter { it.barcode == null || it.barcode !in replaced }.partition { it.barcode == null }
            val asksForBrand = usda.firstOrNull()?.barcode != null && common.isNotEmpty()
            val rest = other.take(limit / 5)
            val middle = if (asksForBrand) packaged + rest + common else common + rest + packaged
            return (all.matching(typed) + named + middle).take(limit)
        }
        val found = ownAnd(words, withAll(words, Prefixes.LAST, limit).ifEmpty { withAll(words, Prefixes.ALL, limit) })
        if (found.isNotEmpty() || words.size == 1) return@withContext Matches(found)
        // One word too many or misspelled: the longest set of results without any one of them.
        val closest = words.map { left -> ownAnd(words - left, withAll(words - left, Prefixes.LAST, limit)) }.maxBy { it.size }
        Matches(closest, exact = false)
    }

    /** The USDA's foods can still be found when the owner's can't be read. The My foods page says when that happens. */
    private suspend fun <T> own(read: Reader.() -> T): T? = try {
        store.read(read)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun Reader.menuFoods(): List<Food> {
        menus?.let { (at, foods) -> if (at == rev) return foods }
        return all(RESTAURANT_MENU).flatMap { it.foods() }.also { menus = rev to it }
    }

    private fun withAll(words: List<String>, prefixes: Prefixes, limit: Int): List<Food> {
        val common = started(Shelf.COMMON, words, prefixes, limit = 3000)
            .ifEmpty { usda.search(Shelf.COMMON, words, Prefixes.ALL, limit = 3000) }
            .sortedByDescending { it.food.score(words, it.standing) }
        // A finished word first, so that "egg" isn't crowded out by eggplant.
        val finished = usda.search(Shelf.PACKAGED, words, Prefixes.NONE, limit = 300)
        val started = if (finished.size < 50) started(Shelf.PACKAGED, words, prefixes, limit = 300) else emptyList()
        val packaged = (finished + started).map { it.food }.distinctBy { it.id }.sortedByDescending { it.score(words) }

        val asksForBrand = common.none { it.standing > 0 } &&
            packaged.take(5).count { food -> searchWords(food.brand.orEmpty()).any { it in words } } >= 3
        val kept = common.take(maxOf(limit * 2 / 5, limit - packaged.size)).map { it.food }
        return if (asksForBrand) packaged.take(limit - kept.size) + kept else kept + packaged.take(limit - kept.size)
    }

    /**
     * The index holds the stems of words, such as "chocol". Someone who has typed "chocolat" is past the stem but
     * not at a whole word yet, so this also looks with fewer letters and keeps what really starts as typed.
     */
    private fun started(shelf: Shelf, words: List<String>, prefixes: Prefixes, limit: Int): List<UsdaFoods.Found> {
        val found = usda.search(shelf, words, prefixes, limit)
        val last = words.last()
        if (found.size >= 10 || prefixes == Prefixes.NONE || last.length < 4) return found
        val more = (1..minOf(4, last.length - 3)).flatMap { cut -> usda.search(shelf, words.dropLast(1) + last.dropLast(cut), prefixes, limit) }
            .filter { (food) -> plainWords("${food.name} ${food.brand.orEmpty()}").any { it.startsWith(last) } }
        return (found + more).distinctBy { it.food.id }
    }

    /** @property exact false when nothing had every word, and these leave one out. */
    internal class Matches(val foods: List<Food>, val exact: Boolean = true)

    companion object {
        @SuppressLint("StaticFieldLeak") // Only ever holds the app itself.
        private var current: Pair<Context, FoodLibrary>? = null

        /** False while there is too little to search for, such as one letter. */
        internal fun isLongEnough(query: String) = searchWords(query).any { it.length > 1 }

        /** The app's one library. */
        @Synchronized
        fun of(context: Context): FoodLibrary {
            val app = context.applicationContext
            current?.let { (owner, library) -> if (owner === app) return library }
            return FoodLibrary(app).also { current = app to it }
        }
    }
}

/** Small packages carry a UPC-E: a full UPC-A with some of its zeros left out. `null` when [digits] can't be one. */
internal fun expandUpcE(digits: String): String? {
    if (digits.length != 8 || digits[0] !in '0'..'1') return null
    val (system, middle, check) = Triple(digits[0], digits.substring(1, 7), digits[7])
    val body = when (val last = middle[5]) {
        in '0'..'2' -> middle.substring(0, 2) + last + "0000" + middle.substring(2, 5)
        '3' -> middle.substring(0, 3) + "00000" + middle.substring(3, 5)
        '4' -> middle.substring(0, 4) + "00000" + middle[4]
        else -> middle.substring(0, 5) + "0000" + last
    }
    val full = "$system$body$check"
    val sum = full.mapIndexed { i, digit -> digit.digitToInt() * if (i % 2 == 0) 3 else 1 }.sum()
    return full.takeIf { sum % 10 == 0 }
}
