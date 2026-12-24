package com.thelab.food.library

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import com.thelab.core.data.Nutrients
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal
import java.util.zip.GZIPInputStream

/**
 * The USDA's foods, which come with the app and are only ever read. docs/FOOD_DATA.md says what is in them.
 * Nothing the owner logged is in here, so the unpacked copy can be thrown away and made again.
 */
internal class UsdaFoods(private val context: Context) {
    private val folder = File(context.noBackupFilesDir, "usda")
    private var opened: SQLiteDatabase? = null

    private val database: SQLiteDatabase
        @Synchronized get() = opened?.takeIf { it.isOpen } ?: open().also { opened = it }

    /** Up to [limit] foods with all [words], ordinary ones first. [prefixes] also finds words that only start the same. */
    fun search(shelf: Shelf, words: List<String>, prefixes: Prefixes, limit: Int): List<Found> {
        val query = words.withIndex().joinToString(" ") { (i, word) ->
            val open = prefixes == Prefixes.ALL || prefixes == Prefixes.LAST && i == words.lastIndex
            if (open && word.length > 1) "$word*" else word
        }
        return select("id IN (SELECT docid FROM ${shelf.table} WHERE words MATCH ? ORDER BY docid LIMIT $limit) ORDER BY id", query)
    }

    fun findBarcode(barcode: Long): Food? = select("barcode = ?", "$barcode").firstOrNull()?.food

    fun findFdcId(fdcId: Long): Food? = select("fdc_id = ?", "$fdcId").firstOrNull()?.food

    private fun select(where: String, vararg args: String): List<Found> = try {
        read(where, args)
    } catch (_: SQLiteDatabaseCorruptException) {
        makeNewCopy()
        read(where, args)
    }

    @Synchronized
    private fun makeNewCopy() {
        opened?.close()
        folder.deleteRecursively()
    }

    private fun read(where: String, args: Array<out String>): List<Found> =
        database.rawQuery("SELECT $COLUMNS FROM food WHERE $where", args).use { rows ->
            buildList(rows.count) { while (rows.moveToNext()) add(rows.food()) }
        }

    private fun Cursor.food(): Found {
        val barcode = if (isNull(11)) null else getString(11)
        val food = Food(
            id = if (barcode == null) "$FDC_PREFIX${getLong(0)}" else "$BARCODE_PREFIX$barcode",
            name = getString(3),
            brand = if (isNull(4)) null else getString(4),
            origin = ORIGINS[getInt(1)],
            measure = MEASURES[getInt(5)],
            per = HUNDRED,
            nutrients = Nutrients(amount(6), amount(7), amount(8), amount(9), amount(10)),
            servings = getString(12).lines().filter(String::isNotEmpty).map {
                val (label, size) = it.split('\t')
                Serving(label, BigDecimal(size))
            },
            barcode = barcode,
        )
        return Found(food, standing = getInt(2))
    }

    private fun Cursor.amount(column: Int) = if (isNull(column)) null else getLong(column)

    /** SQLite can't read a file inside the app itself, so the first use after an update unpacks it. Takes a few seconds. */
    private fun open(): SQLiteDatabase {
        val version = context.assets.open("usda-foods.version").use { it.reader().readText().trim() }
        folder.mkdirs()
        val file = File(folder, "foods-$version.db")
        if (!file.exists()) {
            folder.listFiles()?.forEach { it.deleteRecursively() }
            val unfinished = File(folder, "unfinished")
            // The compressed file ends with a checksum, so a damaged copy fails here.
            FileOutputStream(unfinished).use { out ->
                GZIPInputStream(context.assets.open("usda-foods.bin"), 1 shl 16).use { it.copyTo(out, 1 shl 16) }
                out.fd.sync()
            }
            check(unfinished.renameTo(file)) { "Couldn't finish unpacking the food database" }
        }
        return SQLiteDatabase.openDatabase(file, SQLiteDatabase.OpenParams.Builder().setOpenFlags(SQLiteDatabase.OPEN_READONLY).build())
    }

    /** [standing] is 1 for an everyday food, -1 for one that few people mean, and otherwise 0. */
    data class Found(val food: Food, val standing: Int)

    enum class Shelf(val table: String) { COMMON("common"), PACKAGED("packaged") }

    enum class Prefixes { NONE, LAST, ALL }

    companion object {
        const val FDC_PREFIX = "usda-"
        const val BARCODE_PREFIX = "upc-"

        private const val COLUMNS = "fdc_id, origin, standing, name, brand, measure, energy_cal, protein_mg, carbs_mg, fat_mg, fiber_mg, barcode, servings"

        // In the order of the numbers in food-data/build_food_database.py.
        private val ORIGINS = listOf(FoodOrigin.LAB, FoodOrigin.REFERENCE, FoodOrigin.ESTIMATE, FoodOrigin.LABEL)
        private val MEASURES = listOf(Measure.GRAMS, Measure.MILLILITERS)
        private val HUNDRED = BigDecimal(100)
    }
}
