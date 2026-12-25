package com.thelab.app.macrofactor

import com.thelab.core.data.WeightUnit
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/* Turns the text in a cell into a day, a time or a number. `null` always means that it can't be read, never zero. */

/** What a column of an export holds. Names are compared in lower case and without the unit. */
enum class Column(vararg val names: String) {
    DATE("date", "day"),
    TIME("time", "time of day"),
    FOOD("food name", "food"),
    SERVING("serving size", "serving", "serving name", "serving unit"),
    AMOUNT("serving qty", "serving quantity", "quantity", "qty", "servings"),
    ENERGY("calories", "energy"),
    PROTEIN("protein"),
    CARBS("carbs", "carbohydrates", "carbohydrate", "total carbs"),
    FAT("fat", "total fat"),
    FIBER("fiber", "fibre", "dietary fiber"),
    WEIGHT("weight", "scale weight"),
    WORKOUT("workout", "workout name"),
    WORKOUT_LENGTH("workout duration", "workout length"),
    EXERCISE("exercise", "exercise name"),
    SET_TYPE("set type"),
    REPS("reps", "repetitions"),
    RIR("rir", "reps in reserve"),
    LENGTH("duration", "set duration"),
    DISTANCE("distance", "distance short", "distance long"),
    PARTIAL("partial logging"),
    NAME("name"),
    MUSCLES("primary muscle groups"),
    OTHER_MUSCLES("secondary muscle groups"),
    EQUIPMENT("resistance equipment"),
    METRIC("trackable metric"),
}

/** @property unit in lower case, such as "lbs", or empty when the header has none. */
data class Header(val column: Column, val unit: String)

private val IN_BRACKETS = Regex("\\(([^)]*)\\)")
private val UNIT_AT_END = Regex(" (kg|kgs|lb|lbs|kcal|kj|g|mg)$")

/** `null` for a column that nothing is known to be in. "Trend Weight" and "Target Calories" are among those. */
fun headerOf(text: String): Header? {
    val lower = text.trim().lowercase()
    val bare = lower.replace(IN_BRACKETS, " ").replace(Regex("[^a-z]+"), " ").trim()
    val atEnd = UNIT_AT_END.find(bare)
    val name = if (atEnd == null) bare else bare.removeRange(atEnd.range)
    val column = Column.entries.firstOrNull { name in it.names } ?: return null
    // Distance has two brackets: which of the two it is, and then the unit.
    return Header(column, (IN_BRACKETS.findAll(lower).lastOrNull()?.groupValues?.get(1) ?: atEnd?.groupValues?.get(1)).orEmpty().trim())
}

/** A number as a spreadsheet stores it, or as people write it: 1,850.5. */
fun number(text: String): BigDecimal? = when {
    // Longer ones are never something that was logged, and an exponent could make a short one huge.
    text.length > 40 -> null
    WITH_COMMAS.matches(text) -> text.replace(",", "").toBigDecimalOrNull()
    else -> text.toBigDecimalOrNull()?.takeIf { it.signum() == 0 || it.precision() - it.scale() in -20..12 }
}

private val WITH_COMMAS = Regex("-?\\d{1,3}(,\\d{3})+(\\.\\d+)?")

/** Small calories, from kcal or kJ. */
fun energyCal(value: BigDecimal, unit: String): Long? = when (unit) {
    "", "kcal", "cal", "cals", "calories" -> value.scaled(THOUSAND)
    "kj" -> value.divide(BigDecimal("4.184"), 6, RoundingMode.HALF_UP).scaled(THOUSAND)
    else -> null
}

fun milligrams(value: BigDecimal, unit: String): Long? = when (unit) {
    "", "g", "grams" -> value.scaled(THOUSAND)
    "mg" -> value.scaled(BigDecimal.ONE)
    else -> null
}

fun centimeters(value: BigDecimal, unit: String): Long? = CENTIMETERS[unit]?.let { value.scaled(it) }

private val THOUSAND = BigDecimal(1000)
private val CENTIMETERS = mapOf(
    "cm" to "1", "m" to "100", "meters" to "100", "km" to "100000", "in" to "2.54", "ft" to "30.48", "feet" to "30.48",
    "yd" to "91.44", "yds" to "91.44", "yards" to "91.44", "mi" to "160934.4", "miles" to "160934.4",
).mapValues { BigDecimal(it.value) }

fun weightUnit(unit: String): WeightUnit? = when (unit) {
    "kg", "kgs" -> WeightUnit.KG
    "lb", "lbs" -> WeightUnit.LB
    else -> null
}

private fun BigDecimal.scaled(by: BigDecimal): Long = (this * by).setScale(0, RoundingMode.HALF_UP).toLong()

/** Seconds from "1:30", "1h 5m", or a number whose unit is known. `null` when it could mean two things. */
fun seconds(text: String, unit: String): Long? {
    val parts = text.split(':').map { it.trim().toLongOrNull() }
    // m:ss and h:mm look the same in a cell, so only the header can tell.
    val hoursFirst = unit.startsWith("h")
    return when {
        parts.size == 3 && null !in parts -> parts[0]!! * 3600 + parts[1]!! * 60 + parts[2]!!
        parts.size == 2 && null !in parts -> if (hoursFirst) parts[0]!! * 3600 + parts[1]!! * 60 else if (unit.startsWith("m")) parts[0]!! * 60 + parts[1]!! else null
        else -> {
            val value = number(text)
            val written = WRITTEN_LENGTH.matchEntire(text.lowercase())?.groupValues?.drop(1)
            when {
                value == null -> written?.takeIf { parts -> parts.any { it.isNotEmpty() } }?.map { it.toLongOrNull() ?: 0 }?.let { (h, m, s) -> h * 3600 + m * 60 + s }
                // A spreadsheet stores a time as part of a day.
                ':' in unit && value < BigDecimal.ONE -> value.scaled(BigDecimal(86_400))
                // MacroFactor writes whole seconds and leaves the unit out.
                unit.isEmpty() && value.stripTrailingZeros().scale() <= 0 || unit in setOf("s", "sec", "secs", "seconds") -> value.scaled(BigDecimal.ONE)
                unit in setOf("min", "mins", "minutes") -> value.scaled(BigDecimal(60))
                unit in setOf("h", "hr", "hrs", "hours") -> value.scaled(BigDecimal(3600))
                else -> null
            }
        }
    }
}

private val WRITTEN_LENGTH = Regex("(?:(\\d{1,4}) ?h(?:r|rs|ours?)?)? ?(?:(\\d{1,4}) ?m(?:in|ins|inutes?)?)? ?(?:(\\d{1,5}) ?s(?:ec|ecs|econds?)?)?")

/** @property time only when the cell with the day has one too. */
data class Moment(val day: LocalDate, val time: LocalTime?)

/** Reads days. 4/5/2031 is April in one country and May in another, so it looks at the whole column first. */
class DayReader(column: List<String>, private val from1904: Boolean) {
    private val slashed = column.mapNotNull { SLASHED.matchEntire(it)?.destructured }
    private val dayFirst = slashed.any { (first) -> first.toInt() > 12 }
    private val monthFirst = slashed.any { (_, second) -> second.toInt() > 12 }

    /** True when nothing in the column says which number is the month. */
    val isUnclear = slashed.isNotEmpty() && dayFirst == monthFirst

    fun read(text: String): Moment? = try {
        val slash = SLASHED.matchEntire(text)?.destructured
        val serial = text.toBigDecimalOrNull()
        when {
            slash != null -> slash.let { (first, second, year, time) ->
                if (isUnclear) null
                else Moment(if (dayFirst) LocalDate.of(year.toInt(), second.toInt(), first.toInt()) else LocalDate.of(year.toInt(), first.toInt(), second.toInt()), readTime(time.trim()))
            }
            serial != null -> if (serial < BigDecimal(20_000) || serial > BigDecimal(100_000)) null else {
                val days = serial.toBigInteger().toLong()
                val rest = serial - BigDecimal(days)
                Moment((if (from1904) START_1904 else START).plusDays(days), if (rest.signum() == 0) null else readTime(rest.toPlainString()))
            }
            ISO.containsMatchIn(text) -> Moment(LocalDate.parse(text.take(10)), readTime(text.drop(11)))
            else -> WRITTEN.firstNotNullOfOrNull { format -> runCatching { LocalDate.parse(text, format) }.getOrNull() }?.let { Moment(it, null) }
        }
    } catch (_: DateTimeException) {
        null
    }

    private companion object {
        val SLASHED = Regex("(\\d{1,2})[/.](\\d{1,2})[/.](\\d{4})( .*)?")
        val ISO = Regex("^\\d{4}-\\d{2}-\\d{2}([T ]|$)")
        /** Day 0 of a spreadsheet. It counts a February 29, 1900 that never was, so this is a day earlier than expected. */
        val START: LocalDate = LocalDate.of(1899, 12, 30)
        val START_1904: LocalDate = LocalDate.of(1904, 1, 1)
        val WRITTEN = listOf("MMM d, yyyy", "MMMM d, yyyy", "EEE, MMM d, yyyy", "EEEE, MMMM d, yyyy", "d MMM yyyy", "d MMMM yyyy")
            .map { DateTimeFormatter.ofPattern(it, Locale.US) }
    }
}

/** "18:05", "6:05 PM", or the part of the day a spreadsheet stores. */
fun readTime(text: String): LocalTime? {
    val part = text.toBigDecimalOrNull()
    if (part != null) {
        if (part.signum() < 0 || part >= BigDecimal.ONE) return null
        // To the nearest second: 6:05 is stored as 0.25347222.
        return LocalTime.ofSecondOfDay(part.scaled(BigDecimal(86_400)).coerceAtMost(86_399))
    }
    val typed = text.trim().replace('\u202F', ' ').uppercase(Locale.US)
    return TIMES.firstNotNullOfOrNull { runCatching { LocalTime.parse(typed, it) }.getOrNull() }
}

private val TIMES = listOf("H:mm[:ss]", "h:mm[:ss] a", "h:mm[:ss]a").map { DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.US) }
