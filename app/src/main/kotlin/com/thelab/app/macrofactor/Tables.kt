package com.thelab.app.macrofactor

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipException
import java.util.zip.ZipFile

/*
 * Reads a spreadsheet (.xlsx) or a .csv file into plain rows of text. A spreadsheet is a zip file with one XML file
 * for each sheet, and one with all the texts, so nothing outside Android is needed.
 */

/** One sheet. Only the columns that something is known to be in are kept, because an export has over fifty. */
class Table(
    /** The file, and the sheet in it if it has several. */
    val name: String,
    /** Empty when no row looks like the names of columns. */
    val header: List<String>,
    val rows: List<Row>,
    /** True for a spreadsheet that counts its days from 1904, as old ones from a Mac do. */
    val from1904: Boolean = false,
) {
    /** @property number as a spreadsheet app shows it, to find the row again. */
    class Row(val number: Int, val cells: List<String>)
}

/** The file isn't a spreadsheet, or it is damaged. */
class UnreadableFile(cause: Throwable? = null) : IOException("Not a readable spreadsheet", cause)

/** Reads every sheet in [file]. [keep] says for the text in a header whether that column is wanted. */
fun readTables(file: File, name: String, keep: (String) -> Boolean): List<Table> {
    val isZip = file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
    val short = name.substringBeforeLast('.')
    return try {
        if (isZip) ZipFile(file).use { readWorkbook(it, short, keep) }
        else {
            val text = file.readText()
            // A picture or a PDF. Text never has this character.
            if ('\u0000' in text) throw UnreadableFile()
            listOf(TableBuilder(short, keep).apply { readCsv(text, ::add) }.build())
        }
    } catch (e: ZipException) {
        throw UnreadableFile(e)
    } catch (e: XmlPullParserException) {
        throw UnreadableFile(e)
    } catch (e: NumberFormatException) {
        throw UnreadableFile(e)
    }
}

private class TableBuilder(private val name: String, private val keep: (String) -> Boolean) {
    private var header = emptyList<String>()
    private var columns = emptyList<Int>()
    private val rows = mutableListOf<Table.Row>()

    fun add(number: Int, cells: List<String>) {
        if (header.isEmpty()) {
            // A title or an empty line can come before the names of the columns.
            val known = cells.indices.filter { keep(cells[it]) }
            if (known.size < 2) return
            columns = known
            header = known.map { cells[it] }
        } else {
            val kept = columns.map { cells.getOrNull(it)?.trim().orEmpty() }
            if (kept.any { it.isNotEmpty() }) rows += Table.Row(number, kept)
        }
    }

    fun build(from1904: Boolean = false) = Table(name, header, rows, from1904)
}

private fun readWorkbook(zip: ZipFile, name: String, keep: (String) -> Boolean): List<Table> {
    fun open(path: String): InputStream? = zip.getEntry(path)?.let(zip::getInputStream)
    val sheets = mutableListOf<Pair<String, String>>()
    var from1904 = false
    (open("xl/workbook.xml") ?: throw UnreadableFile()).elements { tag, xml ->
        if (tag == "sheet") sheets += xml.attribute("name").orEmpty() to xml.attribute("id").orEmpty()
        if (tag == "workbookPr") from1904 = xml.attribute("date1904") in setOf("1", "true")
    }
    val paths = mutableMapOf<String, String>()
    open("xl/_rels/workbook.xml.rels")?.elements { tag, xml ->
        if (tag == "Relationship") paths[xml.attribute("Id").orEmpty()] = xml.attribute("Target").orEmpty()
    }
    val texts = open("xl/sharedStrings.xml")?.let(::readTexts).orEmpty()
    return sheets.map { (sheet, id) ->
        val target = paths[id] ?: throw UnreadableFile()
        val content = open(if (target.startsWith("/")) target.drop(1) else "xl/$target") ?: throw UnreadableFile()
        TableBuilder(if (sheets.size == 1) name else "$name, $sheet", keep).apply { readSheet(content, texts, ::add) }.build(from1904)
    }
}

/** The texts that cells refer to by number. One text can be in pieces with different fonts. */
private fun readTexts(input: InputStream): List<String> = buildList {
    val text = StringBuilder()
    var inPhonetic = false
    input.parse { event, xml ->
        when {
            event == XmlPullParser.START_TAG && xml.name == "si" -> text.clear()
            xml.name == "rPh" -> inPhonetic = event == XmlPullParser.START_TAG
            event == XmlPullParser.START_TAG && xml.name == "t" && !inPhonetic -> text.append(xml.nextText())
            event == XmlPullParser.END_TAG && xml.name == "si" -> add(text.toString())
        }
    }
}

private fun readSheet(input: InputStream, texts: List<String>, onRow: (Int, List<String>) -> Unit) {
    var number = 0
    var cells = mutableListOf<String>()
    var type: String? = null
    var column = 0
    input.parse { event, xml ->
        if (event == XmlPullParser.START_TAG) when (xml.name) {
            "row" -> {
                // Both numbers may be left out, and then it is simply the next one.
                number = xml.attribute("r")?.toInt() ?: (number + 1)
                cells = mutableListOf()
                column = -1
            }
            "c" -> {
                type = xml.attribute("t")
                column = xml.attribute("r")?.let(::columnOf) ?: (column + 1)
                if (column !in 0..16_383) throw UnreadableFile()
            }
            "v", "t" -> {
                val value = xml.nextText()
                while (cells.size <= column) cells += ""
                cells[column] = when (type) {
                    "s" -> texts.getOrNull(value.trim().toInt()) ?: throw UnreadableFile()
                    // Such as #DIV/0!
                    "e" -> ""
                    else -> cells[column] + value
                }
            }
        } else if (event == XmlPullParser.END_TAG && xml.name == "row") onRow(number, cells)
    }
}

/** 0 for A1, 27 for AB1. */
private fun columnOf(cell: String) = cell.takeWhile { it in 'A'..'Z' }.fold(0) { sum, letter -> sum * 26 + (letter - 'A' + 1) } - 1

private fun InputStream.elements(onStart: (String, XmlPullParser) -> Unit) =
    parse { event, xml -> if (event == XmlPullParser.START_TAG) onStart(xml.name, xml) }

private fun InputStream.parse(onEvent: (Int, XmlPullParser) -> Unit) = use {
    val xml = Xml.newPullParser()
    xml.setInput(it, null)
    while (xml.next() != XmlPullParser.END_DOCUMENT) if (xml.eventType == XmlPullParser.START_TAG || xml.eventType == XmlPullParser.END_TAG) onEvent(xml.eventType, xml)
}

/** By its name without a namespace: the id of a sheet is r:id. */
private fun XmlPullParser.attribute(name: String): String? =
    (0 until attributeCount).firstOrNull { getAttributeName(it) == name }?.let(::getAttributeValue)

/** Text in quotes can have commas, line ends and doubled quotes in it. */
private fun readCsv(text: String, onRow: (Int, List<String>) -> Unit) {
    val cells = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var number = 1
    fun endRow() {
        cells += cell.toString()
        cell.clear()
        onRow(number++, cells.toList())
        cells.clear()
    }
    var i = if (text.startsWith('\uFEFF')) 1 else 0
    while (i < text.length) {
        val c = text[i]
        when {
            quoted && c == '"' && text.getOrNull(i + 1) == '"' -> cell.append(text[i++])
            c == '"' -> quoted = !quoted
            quoted -> cell.append(c)
            c == ',' -> {
                cells += cell.toString()
                cell.clear()
            }
            c == '\n' -> endRow()
            c != '\r' -> cell.append(c)
        }
        i++
    }
    if (cell.isNotEmpty() || cells.isNotEmpty()) endRow()
}
