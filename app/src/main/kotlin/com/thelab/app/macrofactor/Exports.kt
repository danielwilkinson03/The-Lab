package com.thelab.app.macrofactor

import com.thelab.core.data.Exercise
import com.thelab.core.data.Nutrients
import com.thelab.core.data.SetType
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.toGrams
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/*
 * Finds food, weigh-ins and workouts in exports from MacroFactor and MacroFactor Workouts. MacroFactor doesn't publish
 * what is in its files, so this goes by the names of the columns and never by their place. What it can't read is
 * reported, never guessed.
 */

data class PastFood(
    val day: LocalDate, val time: LocalTime?, val name: String, val amount: BigDecimal?, val serving: String?, val nutrients: Nutrients,
)

data class PastDay(val day: LocalDate, val nutrients: Nutrients)

data class PastWeight(val day: LocalDate, val time: LocalTime?, val weightG: Long)

data class PastWorkout(val day: LocalDate, val time: LocalTime?, val name: String, val lengthS: Long?, val exercises: List<PastExercise>)

/** @property name as MacroFactor calls it. */
data class PastExercise(val name: String, val sets: List<PastSet>)

/** @property halfG half of [weightG], rounded from the number in the file so that it equals the same weight logged by hand. */
data class PastSet(
    val type: SetType, val weightG: Long?, val reps: Long?, val rirTenths: Long?, val seconds: Long?, val distanceCm: Long?, val halfG: Long? = null,
)

/** A row that can't be used, and why. */
data class Problem(val table: String, val row: Int, val why: String)

class PastHistory(
    val foods: List<PastFood>,
    /** What was eaten on a whole day. Only useful for days without [foods]. */
    val days: List<PastDay>,
    val weights: List<PastWeight>,
    val workouts: List<PastWorkout>,
    /** Days the owner marked as only partly logged. Their numbers are too low, so averages must leave them out. */
    val partialDays: Set<LocalDate>,
    /** Exercises the owner made in MacroFactor, by name. */
    val ownExercises: Map<String, Exercise>,
    val problems: List<Problem>,
    /** Sheets with nothing in them that this can bring over. */
    val unused: List<String>,
    /** True when a weight has no unit anywhere, so the owner has to say which it is. */
    val needsUnit: Boolean,
)

/**
 * @param today nothing can have happened after it.
 * @param unit for files that don't say whether weights are in kg or lb.
 */
fun readHistory(tables: List<Table>, today: LocalDate, unit: WeightUnit?): PastHistory {
    val reader = HistoryReader(today, unit)
    tables.forEach(reader::read)
    return reader.result()
}

private class HistoryReader(private val today: LocalDate, private val unit: WeightUnit?) {
    private val foods = mutableListOf<PastFood>()
    private val days = LinkedHashMap<LocalDate, PastDay>()
    private val weights = LinkedHashMap<LocalDate, PastWeight>()
    private val sets = mutableListOf<SetRow>()
    private val partialDays = mutableSetOf<LocalDate>()
    private val ownExercises = mutableMapOf<String, Exercise>()
    private val problems = mutableListOf<Problem>()
    private val unused = mutableListOf<String>()
    private var needsUnit = false

    private class SetRow(val day: LocalDate, val time: LocalTime?, val workout: String, val lengthS: Long?, val exercise: String, val set: PastSet, val side: Char?)

    private inner class Sheet(val table: Table) {
        val headers = table.header.map { headerOf(it)!! }
        private val days = DayReader(table.rows.map { it.text(Column.DATE) }, table.from1904)

        operator fun contains(column: Column) = headers.any { it.column == column }

        fun Table.Row.text(column: Column): String = headers.indices.firstOrNull { headers[it].column == column }?.let(cells::get).orEmpty()

        fun unitOf(column: Column) = headers.first { it.column == column }.unit

        fun problem(row: Table.Row, why: String) {
            problems += Problem(table.name, row.number, why)
        }

        fun day(row: Table.Row): Moment? {
            val text = row.text(Column.DATE)
            val moment = days.read(text)
            when {
                text.isEmpty() -> problem(row, "It has no date.")
                days.isUnclear && moment == null -> problem(row, "The date $text could be two different days.")
                moment == null -> problem(row, "The date \"$text\" can't be read.")
                moment.day.year < 2000 || moment.day > today -> problem(row, "The date $text can't be right.")
                else -> return moment
            }
            return null
        }

        fun time(row: Table.Row, moment: Moment): LocalTime? = readTime(row.text(Column.TIME)) ?: moment.time

        /** `null` when a number is there but can't be read, after reporting it. */
        fun nutrients(row: Table.Row): Nutrients? {
            fun of(column: Column, convert: (BigDecimal, String) -> Long?): Long? {
                val text = row.text(column)
                if (text.isEmpty()) return null
                return number(text)?.takeIf { it.signum() >= 0 }?.let { convert(it, unitOf(column)) } ?: throw BadCell("The ${column.names.first()} \"$text\" can't be read.")
            }
            return orReport(row) {
                Nutrients(
                    of(Column.ENERGY, ::energyCal), of(Column.PROTEIN, ::milligrams), of(Column.CARBS, ::milligrams),
                    of(Column.FAT, ::milligrams), of(Column.FIBER, ::milligrams),
                )
            }
        }

        /** The unit of the weight column, or what the owner said it is. */
        fun weightUnit(): WeightUnit? = weightUnit(unitOf(Column.WEIGHT)) ?: unit.also { needsUnit = true }

        fun <T> orReport(row: Table.Row, read: () -> T): T? = try {
            read()
        } catch (e: BadCell) {
            problem(row, e.message!!)
            null
        }
    }

    private class BadCell(message: String) : Exception(message)

    fun read(table: Table) {
        val sheet = Sheet(table)
        // What was planned looks just like what was eaten.
        val isPlan = PLANS.containsMatchIn(table.name.lowercase())
        when {
            Column.NAME in sheet && Column.MUSCLES in sheet && Column.EQUIPMENT in sheet -> readOwnExercises(sheet)
            Column.DATE !in sheet -> unused += table.name
            Column.PARTIAL in sheet -> readPartialDays(sheet)
            Column.EXERCISE in sheet && listOf(Column.REPS, Column.LENGTH, Column.DISTANCE).any { it in sheet } -> readSets(sheet)
            Column.FOOD in sheet && Column.ENERGY in sheet -> readFoods(sheet)
            Column.EXERCISE in sheet || Column.FOOD in sheet || isPlan -> unused += table.name
            Column.WEIGHT in sheet || Column.ENERGY in sheet -> {
                if (Column.WEIGHT in sheet) readWeights(sheet)
                if (Column.ENERGY in sheet) readDays(sheet)
            }
            else -> unused += table.name
        }
    }

    private fun readFoods(sheet: Sheet) = with(sheet) {
        for (row in table.rows) {
            val name = row.text(Column.FOOD)
            val moment = day(row) ?: continue
            val nutrients = nutrients(row) ?: continue
            val amount = row.text(Column.AMOUNT)
            when {
                name.isEmpty() -> problem(row, "The food has no name.")
                nutrients == Nutrients.UNKNOWN -> problem(row, "\"$name\" has no numbers.")
                else -> foods += PastFood(moment.day, time(row, moment), name, number(amount)?.takeIf { it.signum() > 0 }, row.text(Column.SERVING).ifEmpty { null }, nutrients)
            }
        }
    }

    private fun readDays(sheet: Sheet) = with(sheet) {
        for (row in table.rows) {
            // A day without food is either empty or 0, and neither says that it was a fast.
            if (number(row.text(Column.ENERGY))?.signum() == 0 || row.text(Column.ENERGY).isEmpty()) continue
            val moment = day(row) ?: continue
            val nutrients = nutrients(row) ?: continue
            days.putIfAbsent(moment.day, PastDay(moment.day, nutrients))
        }
    }

    private fun readPartialDays(sheet: Sheet) = with(sheet) {
        for (row in table.rows) if (row.text(Column.PARTIAL).lowercase() in setOf("yes", "true", "1")) day(row)?.let { partialDays += it.day }
    }

    private fun readOwnExercises(sheet: Sheet) = with(sheet) {
        for (row in table.rows) {
            val name = row.text(Column.NAME)
            // Without a muscle the owner has to pick one, so then it is chosen by hand.
            if (name.isNotEmpty()) ownExercise(name, row.text(Column.MUSCLES), row.text(Column.OTHER_MUSCLES), row.text(Column.EQUIPMENT), row.text(Column.METRIC))?.let { ownExercises[name] = it }
        }
    }

    private fun readWeights(sheet: Sheet) = with(sheet) {
        val unit = weightUnit() ?: return@with
        for (row in table.rows) {
            val text = row.text(Column.WEIGHT)
            if (text.isEmpty() || number(text)?.signum() == 0) continue
            val moment = day(row) ?: continue
            val grams = number(text)?.let(unit::toGrams)
            // A person weighs more than 20 kg, so anything else is a mix-up of columns or units.
            if (grams == null || grams !in 20_000..500_000) problem(row, "The weight \"$text\" can't be right.")
            else weights.putIfAbsent(moment.day, PastWeight(moment.day, time(row, moment), grams))
        }
    }

    private fun readSets(sheet: Sheet) = with(sheet) {
        val hasLoad = Column.WEIGHT in sheet && table.rows.any { row -> row.text(Column.WEIGHT).let { it.isNotEmpty() && number(it)?.signum() != 0 } }
        val unit = if (hasLoad) weightUnit() ?: return@with else null
        var last: SetRow? = null
        for (row in table.rows) {
            // Merged cells have their text only in the first row.
            val goesOn = row.text(Column.DATE).isEmpty() && last != null
            val moment = if (goesOn) Moment(last.day, last.time) else {
                // After a date that can't be read, the rows below it must not join the workout before.
                last = null
                day(row) ?: continue
            }
            val exercise = row.text(Column.EXERCISE).ifEmpty { if (goesOn) last!!.exercise else "" }
            val lengthText = row.text(Column.WORKOUT_LENGTH)
            val set = readSet(row, unit) ?: continue
            if (exercise.isEmpty()) {
                problem(row, "The exercise has no name.")
                continue
            }
            if (set.reps == null && set.seconds == null && set.distanceCm == null) {
                problem(row, "This set of $exercise has no reps, time or distance.")
                continue
            }
            last = SetRow(
                moment.day, if (goesOn) moment.time else time(row, moment),
                row.text(Column.WORKOUT).ifEmpty { if (goesOn) last!!.workout else "Workout" },
                if (lengthText.isEmpty()) (if (goesOn) last!!.lengthS else null) else seconds(lengthText, unitOf(Column.WORKOUT_LENGTH)),
                exercise, set, SIDE.find(row.text(Column.SET_TYPE))?.groupValues?.get(1)?.single()?.uppercaseChar(),
            )
            sets += last
        }
    }

    private fun Sheet.readSet(row: Table.Row, unit: WeightUnit?): PastSet? = orReport(row) {
        fun <T> cell(column: Column, read: (String) -> T?): T? {
            val text = row.text(column)
            if (text.isEmpty()) return null
            return read(text) ?: throw BadCell("The ${column.names.first()} \"$text\" can't be read.")
        }
        // There are two columns for distance, a short and a long one.
        val distance = headers.indices.filter { headers[it].column == Column.DISTANCE }.firstNotNullOfOrNull { i ->
            val value = row.cells[i].ifEmpty { "0" }.let { number(it) ?: throw BadCell("The distance \"$it\" can't be read.") }
            if (value.signum() == 0) null else centimeters(value, headers[i].unit) ?: throw BadCell("The distance \"${row.cells[i]}\" has no unit.")
        }
        fun weight(share: BigDecimal) = cell(Column.WEIGHT) { text -> number(text)?.let { if (it.signum() == 0) 0 else unit?.toGrams(it * share) } }?.takeIf { it != 0L }
        PastSet(
            type = typeOf(row.text(Column.SET_TYPE)),
            weightG = weight(BigDecimal.ONE),
            reps = cell(Column.REPS) { text -> number(text)?.let { value -> runCatching { value.longValueExact() }.getOrNull() }?.takeIf { it >= 0 } },
            rirTenths = cell(Column.RIR) { text -> number(text.removeSuffix("+").trim())?.takeIf { it.signum() >= 0 }?.let { (it * BigDecimal.TEN).toLong() } },
            seconds = cell(Column.LENGTH) { text ->
                val unit = unitOf(Column.LENGTH)
                if (number(text)?.signum() == 0) 0 else seconds(text, unit)
            }?.takeIf { it != 0L },
            distanceCm = distance,
            halfG = weight(HALF),
        )
    }

    private fun typeOf(text: String): SetType {
        val lower = text.lowercase()
        return when {
            "warm" in lower -> SetType.WARM_UP
            "drop" in lower -> SetType.DROP
            "rest" in lower && "pause" in lower || "myo" in lower || "cluster" in lower -> SetType.REST_PAUSE
            else -> SetType.WORKING
        }
    }

    fun result(): PastHistory {
        val workouts = sets.groupBy { Triple(it.day, it.workout, it.lengthS) }.map { (key, rows) ->
            // By name, so that the turns of a superset come together again.
            val exercises = rows.groupBy { it.exercise }.map { (name, sets) -> PastExercise(name, sets.withoutSecondSides().startingWithASet()) }
            PastWorkout(key.first, rows.firstNotNullOfOrNull { it.time }, key.second, key.third, exercises)
        }
        return PastHistory(foods, days.values.toList(), weights.values.toList(), workouts, partialDays, ownExercises, problems, unused, needsUnit)
    }

    /**
     * MacroFactor can log a set for each side, one below the other, and counts the two as one set. So does this when
     * both sides did the same. Otherwise both stay, because one line can't hold them.
     */
    private fun List<SetRow>.withoutSecondSides(): List<PastSet> {
        val kept = mutableListOf<PastSet>()
        var left: PastSet? = null
        for (row in this) {
            val isSecondSide = row.side == 'R' && row.set == left
            if (!isSecondSide) kept += row.set
            left = row.set.takeIf { row.side == 'L' }
        }
        return kept
    }

    /** A drop set goes on from the set before, so the first one can't be one. */
    private fun List<PastSet>.startingWithASet(): List<PastSet> {
        var hasOne = false
        return map { set ->
            val goesOn = set.type == SetType.DROP || set.type == SetType.REST_PAUSE
            (if (goesOn && !hasOne) set.copy(type = SetType.WORKING) else set).also { if (it.type == SetType.WORKING) hasOne = true }
        }
    }

    private companion object {
        val HALF = BigDecimal("0.5")
        val SIDE = Regex("\\(([lr])\\)", RegexOption.IGNORE_CASE)
        val PLANS = Regex("target|program|goal|setting|expenditure|recipe|favou?rite|custom")
    }
}
