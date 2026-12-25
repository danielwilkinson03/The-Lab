package com.thelab.app.macrofactor

import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/* Made-up exports, laid out like MacroFactor's as far as is known. Nothing in them is real. */

/** Writes a spreadsheet as spreadsheet apps do: texts apart from the cells, and nothing at all for an empty cell. */
fun writeSheets(file: File, vararg sheets: Pair<String, List<List<Any?>>>): File {
    val texts = LinkedHashMap<String, Int>()
    fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
    fun letters(column: Int): String = (if (column >= 26) letters(column / 26 - 1) else "") + ('A' + column % 26)
    val contents = sheets.map { (_, rows) ->
        rows.withIndex().joinToString("", "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>", "</sheetData></worksheet>") { (r, row) ->
            row.withIndex().filter { it.value != null }.joinToString("", "<row r=\"${r + 1}\">", "</row>") { (c, value) ->
                val place = letters(c) + (r + 1)
                if (value is String) "<c r=\"$place\" t=\"s\"><v>${texts.getOrPut(value) { texts.size }}</v></c>" else "<c r=\"$place\"><v>$value</v></c>"
            }
        }
    }
    ZipOutputStream(file.outputStream()).use { zip ->
        fun add(path: String, text: String) {
            zip.putNextEntry(ZipEntry(path))
            zip.write(text.toByteArray())
            zip.closeEntry()
        }
        contents.forEachIndexed { i, content -> add("xl/worksheets/sheet${i + 1}.xml", content) }
        add("xl/workbook.xml", sheets.withIndex().joinToString("", "<workbook xmlns:r=\"r\"><workbookPr/><sheets>", "</sheets></workbook>") { (i, sheet) -> "<sheet name=\"${escape(sheet.first)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>" })
        add("xl/_rels/workbook.xml.rels", sheets.indices.joinToString("", "<Relationships>", "</Relationships>") { "<Relationship Id=\"rId${it + 1}\" Target=\"worksheets/sheet${it + 1}.xml\"/>" })
        add("xl/sharedStrings.xml", texts.keys.joinToString("", "<sst>", "</sst>") { "<si><t xml:space=\"preserve\">${escape(it)}</t></si>" })
    }
    return file
}

/** The day as a spreadsheet stores it. */
fun LocalDate.serial(): Long = ChronoUnit.DAYS.between(LocalDate.of(1899, 12, 30), this)

val FOOD_HEADER = listOf("Date", "Time", "Food Name", "Serving Size", "Serving Qty", "Serving Weight (g)", "Calories (kcal)", "Fat (g)", "Carbs (g)", "Protein (g)", "Fiber (g)", "Sodium (mg)")
val WORKOUT_HEADER = listOf("Date", "Workout Duration", "Workout", "Exercise", "Set Type", "Weight (lbs)", "Reps", "RIR", "Duration (m:ss)", "Distance (short) (yd)", "Distance (long) (mi)")

val DAY: LocalDate = LocalDate.of(2025, 3, 10)

fun number(text: Any) = BigDecimal(text.toString())

fun foodRows() = listOf(
    FOOD_HEADER,
    listOf(DAY.serial(), "07:30", "Oats & milk", "1 bowl", 1.5, 250, 420.5, 9, 60.2, 21, 8, 120),
    listOf(DAY.serial(), "07:30", "Coffee", "1 cup", 1, 240, 5, null, 0.5, 0.3, null, 5),
    listOf(DAY.serial(), "07:30", "Coffee", "1 cup", 1, 240, 5, null, 0.5, 0.3, null, 5),
    listOf(DAY.plusDays(1).serial(), "18:05", "Rice", "100 g", 2, 100, 260, 0.6, 56, 5.4, 0.8, 2),
)

fun workoutRows() = listOf(
    WORKOUT_HEADER,
    listOf(DAY.serial(), "1:05:00", "Upper A", "Barbell Bench Press", "Warm-Up Set", 95, 8, null, null, null, null),
    listOf(DAY.serial(), "1:05:00", "Upper A", "Barbell Bench Press", "Standard Set", 185, 8, 2, null, null, null),
    listOf(DAY.serial(), "1:05:00", "Upper A", "Barbell Bench Press", "Standard Set", 185, 7, 1.5, null, null, null),
    listOf(DAY.serial(), "1:05:00", "Upper A", "Bayesian Cable Curl", "Standard Set", 30, 12, 1, null, null, null),
    listOf(DAY.serial(), "1:05:00", "Upper A", "Plank", "Standard Set", null, null, null, "1:30", null, null),
    listOf(DAY.plusDays(2).serial(), null, "Lower A", "Barbell Bench Press", "Standard Set", 190, 6, 0, null, null, null),
)

fun weightRows() = listOf(
    listOf("Date", "Weight (lbs)", "Fat Percent (%)"),
    listOf(DAY.serial(), 180.4, null),
    listOf(DAY.plusDays(1).serial(), 181, null),
    listOf(DAY.plusDays(3).serial(), 180.2, null),
)
