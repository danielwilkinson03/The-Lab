package com.thelab.food.label

import com.thelab.core.data.Nutrients
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** What a US nutrition label says about one serving. `null` means it couldn't be read for certain. */
internal data class LabelNumbers(
    val serving: ServingSize? = null,
    val calories: BigDecimal? = null,
    val fat: BigDecimal? = null,
    val carbs: BigDecimal? = null,
    val fiber: BigDecimal? = null,
    val protein: BigDecimal? = null,
) {
    val nutrients
        get() = Nutrients(
            energyCal = calories?.thousandths(),
            proteinMg = protein?.thousandths(),
            carbsMg = carbs?.thousandths(),
            fatMg = fat?.thousandths(),
            fiberMg = fiber?.thousandths(),
        )
}

/** Such as "2/3 cup", which is 55 grams. */
internal data class ServingSize(val name: String?, val size: BigDecimal, val inMilliliters: Boolean)

internal fun BigDecimal.thousandths() = movePointRight(3).setScale(0, RoundingMode.HALF_UP).toLong()

/**
 * Finds the numbers for one serving between everything else that is printed on a package.
 *
 * Leaving a number out is fine, because the owner then types it. A wrong one is not, so each number has to fit the
 * rest of its row: a gram sign, and the percentage of the daily value beside it.
 */
internal fun readLabel(lines: List<TextLine>): LabelNumbers {
    val page = Page(lines)
    val serving = page.serving()
    val most = serving?.takeIf { !it.inMilliliters }?.size
    fun grams(name: Regex, vararg daily: Int) = page.grams(name, daily)?.takeIf { most == null || it <= most }
    val fat = grams(FAT, 78, 65)
    val carbs = grams(CARBS, 275, 300)
    // Fiber is part of the carbs.
    val fiber = grams(FIBER, 28, 25)?.takeIf { carbs == null || it <= carbs }
    val protein = grams(PROTEIN)
    // A shiny spot can hide a digit of the calories, which nothing beside them would show. Sugar alcohols and some
    // fibers count for less than ordinary carbs, so carbs only count for half here.
    val atLeast = 9 * (fat?.toDouble() ?: 0.0) + 4 * (protein?.toDouble() ?: 0.0) + 2 * (carbs?.toDouble() ?: 0.0)
    val calories = page.calories()?.takeIf { it.toDouble() >= 0.8 * atLeast - 10 }
    return LabelNumbers(serving, calories, fat, carbs, fiber, protein)
}

private class Page(private val lines: List<TextLine>) {
    /** Text that continues on the next line, as on small labels where everything runs on like a sentence. */
    private val sentences = lines.filter { it.text.count { c -> c == ',' } >= 2 }.map { line ->
        generateSequence(line, ::below).take(3).joinToString(" ") { it.text }
    }

    fun grams(name: Regex, daily: IntArray): BigDecimal? {
        val readings = lines.flatMap { line ->
            name.findAll(line.text).mapNotNull { found -> gramsAfter(line, found.range.last + 1, daily) }
        }
        // A label can say it twice, such as in two languages, but then both have to agree.
        val seen = readings.ifEmpty { sentences.mapNotNull { text -> name.find(text)?.let { gramsIn(text.substring(it.range.last + 1), daily) } } }
        return seen.distinctBy { it.stripTrailingZeros() }.singleOrNull()
    }

    private fun gramsAfter(line: TextLine, end: Int, daily: IntArray): BigDecimal? {
        val rest = line.text.substring(end)
        if (rest.any { it.isDigit() } || GRAMS_AT_START.containsMatchIn(rest)) {
            if ('%' in rest) return gramsIn(rest, daily)
            // On a round package the percentage can seem to stand a row higher or lower.
            return gramsIn(rest + " " + rightOf(line, line.text.length).joinToString(" ") { it.text }, daily)
                ?: percentagesNear(line).firstNotNullOfOrNull { gramsIn("$rest ${it.text}", daily) }
        }
        // More words after the name mean that this isn't the row of the name, such as in a list of ingredients.
        if (rest.count { it.isLetter() } > MOST_EXTRA_LETTERS) return null
        return gramsIn(rightOf(line, end).joinToString(" ") { it.text }, daily)
    }

    private fun gramsIn(row: String, daily: IntArray): BigDecimal? {
        val found = GRAMS_AT_START.find(row) ?: return null
        val (less, digits, unit) = found.destructured
        val number = number(digits) ?: return null
        val percent = PERCENT.find(row, found.range.last + 1)?.takeIf { row.substring(found.range.last + 1, it.range.first).none { c -> c.isLetter() } }
            ?.let { number(it.groupValues[1]) }
        // At the bottom of older labels is a list of how much a day is enough.
        if (percent == null && daily.isNotEmpty() && number.compareTo(BigDecimal(daily.last())) == 0) return null
        // The g is often taken for a 9, and "0g" for "Og".
        val choices = if (unit.isNotEmpty()) listOf(number) else listOfNotNull(digits.takeIf { it.length > 1 && it.last() == '9' }?.dropLast(1)?.let(::number))
        val fitting = choices.filter { it < A_KILO && (percent == null || daily.isEmpty() || daily.any { all -> it.fits(percent, all) }) }
        return fitting.firstOrNull()?.let { if (less.isNotEmpty() && it.compareTo(BigDecimal.ONE) == 0) HALF else it }
    }

    private fun percentagesNear(line: TextLine): List<TextLine> {
        val tilt = line.tilt()
        return lines.filter { ONLY_PERCENT.matches(it.text) }.filter { other ->
            val (along, down) = tilt.from(line.right, other.left)
            along > 0 && abs(down) < 1.5f * line.height
        }.sortedBy { distance(line.right, it.left) }
    }

    fun calories(): BigDecimal? {
        val names = lines.flatMap { line -> CALORIES.findAll(line.text).map { line to it.range.last + 1 } }
        val readings = names.mapNotNull { (line, end) ->
            val rest = line.text.substring(end)
            val beside = if (rest.any { it.isDigit() }) rest else rest + " " + rightOf(line, end).joinToString(" ") { it.text }
            COUNT_AT_START.find(beside)?.let { number(it.groupValues[1]) }
                ?: below(line)?.let { COUNT_ALONE.find(it.text) }?.let { number(it.groupValues[1]) }
        }
            .ifEmpty { sentences.mapNotNull { text -> CALORIES.find(text)?.let { COUNT_AT_START.find(text.substring(it.range.last + 1)) }?.let { number(it.groupValues[1]) } } }
        return readings.filter { it <= MOST_CALORIES }.distinctBy { it.stripTrailingZeros() }.singleOrNull()
    }

    fun serving(): ServingSize? {
        for (line in lines) {
            val name = SERVING.find(line.text) ?: continue
            // A second language, such as "Serving size/Tamaño por ración", is not part of the serving.
            val rest = line.text.substring(name.range.last + 1).takeUnless { it.trim().startsWith("/") }.orEmpty()
            val beside = rightOf(line, line.text.length).joinToString(" ") { it.text }
            val next = below(line)?.text.orEmpty()
            val after = below(line)?.let(::below)?.text.orEmpty()
            for (text in listOf("$rest $beside", "$rest $next", "$rest $next $after")) size(text)?.let { return it }
        }
        // The words "Serving size" weren't readable. A weight between brackets is still clear if there is only one.
        return lines.filter { it.text.trimEnd().endsWith(')') && !WHOLE_PACKAGE.containsMatchIn(it.text) }.mapNotNull { size(it.text) }.distinct().singleOrNull()
    }

    private fun size(text: String): ServingSize? {
        val found = SIZE_IN_BRACKETS.find(text) ?: SIZE_WITHOUT_UNIT.find(text) ?: SIZE_ALONE.find(text) ?: return null
        val size = number(found.groupValues[1])?.takeIf { it.signum() > 0 } ?: return null
        val unit = found.groupValues.getOrNull(2).orEmpty()
        // Ounces beside it say almost the same, so a lost digit shows.
        val ounces = OUNCES.find(text.substring(0, found.range.first))?.let { number(it.groupValues[1]) }
        if (ounces != null && size.toDouble() / ounces.toDouble().coerceAtLeast(0.01) !in 22.0..36.0) return null
        val name = text.substring(0, found.range.first).trim(' ', '(', ':', ',', '.', '-', '|').replace(MISREAD_ONE, "1 ").replace(SPACES, " ")
        return ServingSize(name.takeIf { it.isNotEmpty() && it.length <= 40 && it.first().isLetterOrDigit() }, size, inMilliliters = unit.startsWith("m", ignoreCase = true))
    }

    /** What stands in the same row, after character [end] of [line], from near to far. */
    private fun rightOf(line: TextLine, end: Int): List<TextLine> {
        val from = if (end == 0) line.left else line.part(0, end).right
        val tilt = line.tilt()
        val row = ArrayList<TextLine>()
        var at = from
        // From one piece of text to the next, because the rows of a round package bend.
        while (true) {
            val next = lines.filter { other ->
                val (along, down) = tilt.from(at, other.left)
                val room = 0.45f * max(line.height, minOf(other.height, 2 * line.height)) + 0.03f * along
                other !== line && other !in row && along > -0.5f * line.height && abs(down) < room
            }.minByOrNull { distance(at, it.left) } ?: return row
            row += next
            at = next.right
        }
    }

    private fun below(line: TextLine) = lines.filter { it.isBelow(line) }.minByOrNull { distance(line.left, it.left) }

    private fun TextLine.isBelow(line: TextLine): Boolean {
        val (along, down) = line.tilt().from(line.left, left)
        return down > 0.5f * line.height && down < 1.2f * (line.height + height) && abs(along) < 3 * line.height
    }

    /** The direction a line runs in, for telling what is beside it from what is below it. */
    private class Tilt(private val dx: Float, private val dy: Float) {
        /** How far [b] is after [a] along the line, and how far below it. */
        fun from(a: Point, b: Point): Pair<Float, Float> {
            val x = b.x - a.x
            val y = b.y - a.y
            return x * dx + y * dy to y * dx - x * dy
        }
    }

    private fun TextLine.tilt(): Tilt {
        val length = max(distance(left, right), 1f)
        return Tilt((right.x - left.x) / length, (right.y - left.y) / length)
    }

    private fun distance(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)
}

/** True when a label would print this percentage for this many grams, give or take the rounding of both. */
private fun BigDecimal.fits(percent: BigDecimal, all: Int): Boolean {
    val rounding = if (this < BigDecimal(5)) 0.55 else 1.05
    return abs(percent.toDouble() - toDouble() / all * 100) <= rounding / all * 100 + 1.0
}

/** Reads digits, with the letters that look like them. */
private fun number(text: String): BigDecimal? =
    text.map { LOOKALIKES[it] ?: it }.joinToString("").trim('.').toBigDecimalOrNull()

private val LOOKALIKES = mapOf('O' to '0', 'o' to '0', 'l' to '1', 'I' to '1', '|' to '1', ',' to '.')
private const val DIGITS = """[\dOolI|]+(?:[.,]\d+)?"""

private val ANY_CASE = RegexOption.IGNORE_CASE
private val FAT = Regex("""\btota[l1I]\s*fat|^fat(?=\s*/)""", ANY_CASE)
private val CARBS = Regex("""\btota[l1I]\s*carb[a-z]*\.?|^carbohydrate(?=\s*/)""", ANY_CASE)
private val FIBER = Regex("""(?<!soluble )\bfib(er|re)\b""", ANY_CASE)
private val PROTEIN = Regex("""\bprote[a-z]{1,2}\b""", ANY_CASE)

/** Not the line that adults need 2,000 calories a day, and on older labels not the calories from fat. */
private val CALORIES = Regex("""(?<!\d ?)\b[cf]?a.{0,3}ries\b(?!\s*(from|a day|per gram|in ))""", ANY_CASE)
private val SERVING = Regex("""\bs?er?v[a-z]*\.?\s*size:?|^per(?=\s\d)""", ANY_CASE)

private val GRAMS_AT_START = Regex("""^[^\d<]{0,24}?(<|less than)?\s*(?<![\dA-Za-z.,])($DIGITS)\s*(g(?![a-z])|grams?\b)?(?!\d|[.,]\d)(?!\s*(?:%|m[gc]))""", ANY_CASE)
private val COUNT_AT_START = Regex("""^\D{0,24}?(?<![\w.])([\dOo]{1,4})(?![\w%]|[.,]\d)""")
private val COUNT_ALONE = Regex("""^\s*([\dOo]{1,4})(?=\s|$)""")
private val PERCENT = Regex("""($DIGITS)\s*%""")
private val ONLY_PERCENT = Regex("""\s*\d+\s*%\s*""")
private val WHOLE_PACKAGE = Regex("""\b(net|weight|total)|wt|\d\s*[o0]z""", ANY_CASE)
private val OUNCES = Regex("""^[^\w]*(\d+(?:\.\d+)?)\s*(?:fl\.?\s*)?[o0]z\b""", ANY_CASE)
private val SIZE_IN_BRACKETS = Regex("""\([^()]{0,12}?(?<![\w./])($DIGITS)\s*(g|m[l1I])(?![a-z])""", ANY_CASE)
private val SIZE_ALONE = Regex("""^\W*($DIGITS)\s*(g|m[l1I])(?![a-z\d])""", ANY_CASE)

/** Between brackets, a g that was taken for a 9. */
private val SIZE_WITHOUT_UNIT = Regex("""\((\d+)9(?:\)|$)""")
private val MISREAD_ONE = Regex("""^[lI|]\s*(?=[A-Za-z])""")
private val SPACES = Regex("""\s+""")

/** Room for the name in a second language. */
private const val MOST_EXTRA_LETTERS = 14
private val A_KILO = BigDecimal(1000)
private val MOST_CALORIES = BigDecimal(3000)
private val HALF = BigDecimal("0.5")
