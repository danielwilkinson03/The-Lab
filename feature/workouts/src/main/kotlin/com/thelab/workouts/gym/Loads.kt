package com.thelab.workouts.gym

import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Gym
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.shownLoad
import com.thelab.core.data.toGrams
import java.math.BigDecimal
import kotlin.math.abs

/*
 * Which weights a gym can load, and which plates that takes. Plain functions of saved data, for the screens, the
 * advice and Claude.
 *
 * Sums are in hundredths of the unit that the gym's plates are marked in, because 45 lb is not a whole number of
 * grams: ten plates added up in grams would be off. Each total is turned into grams once, at the end.
 */

/** The most a set can weigh, in grams. */
private const val MOST_G = 1_000_000L

/**
 * The weights that can be used for one exercise, all in the saved kind of grams. Make it with [loadsFor].
 *
 * @property known false when the gym doesn't say, and these are only steps of 5 lb or 2.5 kg.
 * @property unit what the equipment is marked in.
 */
class Loads internal constructor(val known: Boolean, val unit: WeightUnit, internal val source: Source) {
    /**
     * [grams] in the gym's unit. A weight typed in the owner's other unit is rounded on the way: 65 lb is typed as
     * 29.48 kg, which is 64.99 lb. That still counts as the weight it stands for.
     */
    private fun meant(grams: Long): Long {
        val exact = unit.hundredths(grams)
        return source.around(exact).minByOrNull { abs(it - exact) }?.takeIf { abs(it - exact) <= 2 } ?: exact
    }

    /** The closest weight there is. The lighter one when two are as close. */
    fun nearest(grams: Long): Long {
        val wanted = unit.hundredths(grams)
        return source.around(wanted).minWithOrNull(compareBy({ abs(it - wanted) }, { it }))?.let(unit::grams) ?: grams
    }

    /** The next heavier weight, or `null` when there is none. */
    fun above(grams: Long): Long? {
        val now = meant(grams)
        return source.around(now).filter { it > now }.minOrNull()?.let(unit::grams)
    }

    /** The next lighter weight, or `null` when there is none. */
    fun below(grams: Long): Long? {
        val now = meant(grams)
        return source.around(now).filter { it < now }.maxOrNull()?.let(unit::grams)
    }

    fun has(grams: Long): Boolean = meant(grams).let { it in source.around(it) }

    /** What to put on for the closest weight there is, or `null` when this exercise doesn't use plates. */
    fun plates(grams: Long): PlateSetup? {
        val plates = source as? PlateSums ?: return null
        if (plates.belt && grams < 0) return null
        val total = unit.hundredths(nearest(grams))
        val sizes = plates.fewest((total - plates.empty) / plates.ends) ?: return null
        return PlateSetup(
            weightG = unit.grams(total),
            emptyG = unit.grams(plates.empty),
            plates = sizes.map { (size, count) -> PlateCount(unit.grams(size), count) },
            oneEnd = plates.ends == 1,
            hasBar = plates.hasBar,
            unit = unit,
        )
    }
}

/** [count] plates of the same size, on each side. */
data class PlateCount(val weightG: Long, val count: Int)

/**
 * What to put on a bar or machine.
 *
 * @property weightG everything together. Differs from what was asked for when this gym can't load that.
 * @property plates for one side, heaviest first, which is the order they go on.
 * @property oneEnd true when plates go on one end only. [plates] is then all of them.
 */
data class PlateSetup(
    val weightG: Long,
    val emptyG: Long,
    val plates: List<PlateCount>,
    val oneEnd: Boolean,
    val hasBar: Boolean,
    val unit: WeightUnit,
) {
    /** Such as "2 × 45 + 10 per side". */
    val text: String
        get() {
            if (plates.isEmpty()) return if (hasBar) "Just the bar" else "No plates"
            val sizes = plates.joinToString(" + ") { (size, count) -> (if (count > 1) "$count × " else "") + unit.shownLoad(size).toPlainString() }
            return if (oneEnd) sizes else "$sizes per side"
        }
}

/**
 * The weights that [exercise] can be done with at [gym]. A machine that the owner described goes first, then the
 * gym's bar, plates or dumbbells. Otherwise it goes by steps in [unit], the owner's own.
 */
fun loadsFor(gym: Gym?, exerciseId: String, exercise: Exercise, unit: WeightUnit): Loads {
    val steps = Loads(known = false, unit, Steps(if (unit == WeightUnit.LB) 500 else 250))
    if (gym == null) return steps
    fun known(source: Source) = Loads(known = true, gym.weightUnit, source)
    fun hundredths(grams: Long) = gym.weightUnit.hundredths(grams)
    val onBody = exercise.tracking == Tracking.BODYWEIGHT_REPS
    val hasBar = exercise.equipment in BARS

    gym.machines.firstOrNull { it.exerciseId == exerciseId }?.let { machine ->
        val stack = machine.weightsG?.map(::hundredths)
        return when {
            stack == null -> hundredths(machine.emptyG ?: 0).let { empty -> known(gym.platesOn(empty, machine.oneEnd, hasBar, belt = onBody && empty == 0L)) }
            stack.isEmpty() -> steps
            // A stack that helps takes weight off, which is saved as less than nothing.
            onBody && exercise.equipment == Equipment.MACHINE -> known(Listed(stack.map { -it } + 0))
            onBody -> known(Listed(stack + 0, helps = true))
            else -> known(Listed(stack))
        }
    }
    val oneEnd = exerciseId in ONE_END
    return when (exercise.equipment) {
        Equipment.BARBELL, Equipment.EZ_BAR, Equipment.TRAP_BAR, Equipment.SMITH_MACHINE -> {
            val bar = gym.bars.firstOrNull { it.equipment == exercise.equipment }
            if (bar == null || onBody) steps else known(gym.platesOn(hundredths(bar.weightG), oneEnd, hasBar))
        }
        // What the machine itself weighs is rarely known, so until the owner says, only the plates count.
        Equipment.PLATE_LOADED -> if (gym.plates.isEmpty()) steps else known(gym.platesOn(0, oneEnd, hasBar))
        Equipment.DUMBBELL -> if (gym.dumbbellsG.isEmpty()) steps else known(Listed(gym.dumbbellsG.map(::hundredths)))
        // Weight that is added hangs from a belt.
        Equipment.BODYWEIGHT -> if (gym.plates.isEmpty()) steps else known(gym.platesOn(0, oneEnd = true, hasBar = false, belt = true))
        else -> steps
    }
}

/** The kinds of bar a gym can list. */
internal val BARS = listOf(Equipment.BARBELL, Equipment.EZ_BAR, Equipment.TRAP_BAR, Equipment.SMITH_MACHINE)

/** Exercises of the app that load one end, unless the owner says otherwise for their gym. */
internal val ONE_END = setOf(
    "std-t-bar-row",
    "std-chest-supported-t-bar-row",
    "std-landmine-chest-press",
    "std-landmine-shoulder-press",
    "std-landmine-row",
    "std-landmine-rotation",
    "std-meadows-row",
)

private fun Gym.platesOn(empty: Long, oneEnd: Boolean, hasBar: Boolean, belt: Boolean = false): PlateSums {
    val ends = if (oneEnd) 1 else 2
    // The same size can be listed twice, as when a gym has both iron and rubber ones.
    val sizes = plates.groupBy { weightUnit.hundredths(it.weightG) }.filterKeys { it > 0 }.map { (size, same) ->
        val pairs = if (same.any { it.pairs == null }) null else same.sumOf { it.pairs!! }
        size to pairs?.let { if (oneEnd) it * 2 else it }
    }
    return PlateSums(empty, ends, sizes.sortedByDescending { it.first }, weightUnit.hundredths(MOST_G), hasBar, belt)
}

internal fun WeightUnit.hundredths(grams: Long): Long = shownLoad(grams).movePointRight(2).toLong()

internal fun WeightUnit.grams(hundredths: Long): Long = toGrams(BigDecimal(hundredths).movePointLeft(2))

/** Where weights come from. Everything here is in hundredths of a unit. */
internal sealed interface Source {
    /** Enough weights to contain [weight] if it exists, and the next one on each side of it. */
    fun around(weight: Long): List<Long>
}

/** How much more or less help there is on a bodyweight exercise, where the gym doesn't say. */
private val HELP = Steps(500)

/** Dumbbells and stacks. @param helps also goes below zero, where a band or a machine helps instead. */
internal class Listed(private val weights: List<Long>, private val helps: Boolean = false) : Source {
    override fun around(weight: Long) = if (helps && weight <= 0) weights + HELP.around(weight).filter { it < 0 } else weights
}

/** Every multiple of [step], below zero too: help on a bodyweight exercise. */
internal class Steps(private val step: Long) : Source {
    override fun around(weight: Long): List<Long> = Math.floorDiv(weight, step).let { n -> (n - 1..n + 1).map { it * step } }
}

/**
 * A bar or machine that weighs [empty], with plates on one or two [ends].
 *
 * @param sizes each plate, heaviest first, and how many of it fit on one end, or `null` for as many as needed.
 * @param belt also goes below zero, where a band or a machine helps instead.
 */
internal class PlateSums(
    val empty: Long,
    val ends: Int,
    private val sizes: List<Pair<Long, Int?>>,
    private val most: Long,
    val hasBar: Boolean,
    val belt: Boolean,
) : Source {
    /** All plates weigh a multiple of this, which keeps the tables below small. */
    private val grain = sizes.fold(0L) { a, (size, _) -> gcd(a, size) }.coerceAtLeast(1)

    override fun around(weight: Long): List<Long> {
        // Going up by any one plate passes [weight], so the next weight up is never further than the heaviest one.
        val limit = (maxOf(weight, empty) + ends * (sizes.firstOrNull()?.first ?: 0)).coerceAtMost(maxOf(most, empty))
        val loaded = plateCounts(limit).keys.toList()
        return if (belt && weight <= 0) loaded + HELP.around(weight).filter { it < 0 } else loaded
    }

    /** Every total up to [limit] that can be made, with how many plates that takes on one end at least. */
    fun plateCounts(limit: Long): Map<Long, Int> {
        if (limit < empty) return emptyMap()
        val fewest = table((limit - empty) / ends).first()
        return fewest.indices.filter { fewest[it] != NEVER }.associate { empty + ends * grain * it to fewest[it] }
    }

    /** The fewest plates that weigh [side] together, heavier ones first, or `null` when that can't be made. */
    fun fewest(side: Long): List<Pair<Long, Int>>? {
        if (side < 0 || side % grain != 0L) return null
        val table = table(side)
        var left = (side / grain).toInt()
        if (table.first()[left] == NEVER) return null
        return sizes.mapIndexedNotNull { i, (size, most) ->
            val step = (size / grain).toInt()
            val count = (minOf(left / step, most ?: Int.MAX_VALUE) downTo 0)
                .first { table[i + 1][left - it * step].let { rest -> rest != NEVER && rest + it == table[i][left] } }
            left -= count * step
            if (count == 0) null else size to count
        }
    }

    /** For each size on, the fewest plates of it and the lighter ones that make each weight up to [side]. */
    private fun table(side: Long): List<IntArray> {
        val length = (side / grain).toInt() + 1
        val tables = ArrayDeque<IntArray>()
        tables.addFirst(IntArray(length) { if (it == 0) 0 else NEVER })
        for ((size, most) in sizes.asReversed()) {
            val step = (size / grain).toInt()
            val lighter = tables.first()
            val table = lighter.copyOf()
            for (weight in step until length) {
                if (most == null) {
                    if (table[weight - step] != NEVER) table[weight] = minOf(table[weight], table[weight - step] + 1)
                } else {
                    for (count in 1..minOf(most, weight / step)) {
                        val rest = lighter[weight - count * step]
                        if (rest != NEVER) table[weight] = minOf(table[weight], rest + count)
                    }
                }
            }
            tables.addFirst(table)
        }
        return tables
    }

    private companion object {
        const val NEVER = Int.MAX_VALUE

        tailrec fun gcd(a: Long, b: Long): Long = if (b == 0L) a else gcd(b, a % b)
    }
}
