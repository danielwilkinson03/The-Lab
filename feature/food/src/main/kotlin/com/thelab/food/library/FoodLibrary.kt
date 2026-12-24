package com.thelab.food.library

import android.annotation.SuppressLint
import android.content.Context
import com.thelab.food.library.UsdaFoods.Prefixes
import com.thelab.food.library.UsdaFoods.Shelf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Every food that can be looked up, all of it stored on the phone. Search and barcode scanning both go through here. */
class FoodLibrary internal constructor(context: Context) {
    private val usda = UsdaFoods(context)

    /** Best match first. A query that is still being typed works too. */
    suspend fun search(query: String, limit: Int = 50): List<Food> = lookUp(query, limit).foods

    /** [barcode] as scanned: UPC-A, UPC-E or EAN, with or without leading zeros. `null` when it is unknown. */
    suspend fun findBarcode(barcode: String): Food? = withContext(Dispatchers.IO) {
        val digits = barcode.filter(Char::isDigit)
        expandUpcE(digits)?.let { usda.findBarcode(it.toLong()) }
            ?: digits.trimStart('0').takeIf { it.length in 6..14 }?.let { usda.findBarcode(it.toLong()) }
    }

    suspend fun find(id: String): Food? = withContext(Dispatchers.IO) {
        fun number(prefix: String) = if (id.startsWith(prefix)) id.removePrefix(prefix).toLongOrNull() else null
        number(UsdaFoods.FDC_PREFIX)?.let(usda::findFdcId) ?: number(UsdaFoods.BARCODE_PREFIX)?.let(usda::findBarcode)
    }

    internal suspend fun lookUp(query: String, limit: Int = 50): Matches = withContext(Dispatchers.IO) {
        if (query.count(Char::isDigit) >= 8 && query.none(Char::isLetter)) {
            return@withContext Matches(listOfNotNull(findBarcode(query)))
        }
        val words = searchWords(query)
        if (!isLongEnough(query)) return@withContext Matches(emptyList())
        val found = withAll(words, Prefixes.LAST, limit).ifEmpty { withAll(words, Prefixes.ALL, limit) }
        if (found.isNotEmpty() || words.size == 1) return@withContext Matches(found)
        // One word too many or misspelled: the longest set of results without any one of them.
        val closest = words.map { left -> withAll(words - left, Prefixes.LAST, limit) }.maxBy { it.size }
        Matches(closest, exact = false)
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
