package com.thelab.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.Locale

/*
 * Water: what was drunk, the daily goal, and the owner's cups and bottles. All of it stays on the phone: the relay
 * doesn't know these kinds. Volumes are in thousandths of a milliliter, so that ounces survive being saved.
 */

val WATER_ENTRY = EntryKind("water_entry", WaterEntry.serializer(), WaterEntry::check)

/** Versions, so that a new goal leaves past days with the one they had. Start one with [setWaterGoal]. */
val WATER_GOAL = VersionedKind("water_goal", WaterGoal.serializer(), WaterGoal::check)

/** Read it with [waterSettings]. */
val WATER_SETTINGS = SingleKind("water_settings", WaterSettings.serializer(), WaterSettings::check)

/** One drink. It carries its own copy of the cup's name and size, so changing a cup never changes what was logged. */
@Serializable
data class WaterEntry(
    val day: Day,
    val at: Moment,
    /** The cup or bottle, or `null` for an amount typed by hand. */
    val name: String?,
    @SerialName("volume_ul") val volumeUl: Long,
) {
    internal fun check() {
        checkDay(day)
        checkMoment(at)
        name?.let(::checkName)
        require(volumeUl in ONE_DRINK_UL) { "the amount of water is out of range" }
    }
}

@Serializable
data class WaterGoal(
    @SerialName("effective_from") val effectiveFrom: Day,
    /** For each day. `null` is no goal from then on. */
    @SerialName("volume_ul") val volumeUl: Long?,
) {
    internal fun check() {
        checkDay(effectiveFrom)
        require(volumeUl == null || volumeUl in WATER_GOAL_UL) { "the water goal is out of range" }
    }
}

@Serializable
data class WaterSettings(
    val unit: VolumeUnit,
    /** In the owner's order. `null` until they change one, and [cupsToShow] then has some to start with. */
    val cups: List<WaterCup>? = null,
) {
    val cupsToShow: List<WaterCup> get() = cups ?: unit.firstCups

    internal fun check() {
        val cups = cups ?: return
        require(cups.size <= MOST_CUPS) { "there are too many cups" }
        require(cups.distinctBy { it.id }.size == cups.size) { "two cups have the same id" }
        cups.forEach(WaterCup::check)
    }

    companion object {
        const val MOST_CUPS = 12
    }
}

/** A cup or bottle to log with one tap. */
@Serializable
data class WaterCup(val id: String, val name: String, @SerialName("volume_ul") val volumeUl: Long) {
    internal fun check() {
        checkId(id)
        checkName(name)
        require(volumeUl in ONE_DRINK_UL) { "the size of a cup is out of range" }
    }
}

@Serializable
enum class VolumeUnit {
    /** US fluid ounces. */
    @SerialName("fl_oz") FL_OZ,
    @SerialName("ml") ML;

    /** What everyone has, in round numbers of this unit. */
    internal val firstCups: List<WaterCup> get() = when (this) {
        FL_OZ -> listOf("8", "16.9", "32")
        ML -> listOf("250", "500", "1000")
    }.zip(listOf("glass" to "Glass", "bottle" to "Bottle", "large-bottle" to "Large bottle")) { size, (id, name) ->
        WaterCup("first-$id", name, toMicroliters(BigDecimal(size)))
    }
}

/** What one drink, or one cup, can be: up to 10 liters. */
val ONE_DRINK_UL = 1L..10_000_000L

/** What a daily goal can be: up to 20 liters. */
val WATER_GOAL_UL = 1L..20_000_000L

private val VolumeUnit.microlitersEach get() = when (this) {
    VolumeUnit.FL_OZ -> BigDecimal("29573.5295625")
    VolumeUnit.ML -> BigDecimal(1000)
}

/** Whole milliliters, or ounces with a decimal where they need one: 8, 16.9. */
fun VolumeUnit.shown(microliters: Long): BigDecimal =
    BigDecimal(microliters).divide(microlitersEach, if (this == VolumeUnit.FL_OZ) 1 else 0, RoundingMode.HALF_UP)
        .stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }

/** A typed volume as what to save. Showing it again gives the same number. */
fun VolumeUnit.toMicroliters(typed: BigDecimal): Long = (typed * microlitersEach).setScale(0, RoundingMode.HALF_UP).toLong()

/** @property goalUl the goal the day had, if any. */
data class WaterDay(val day: LocalDate, val drinks: Int, val totalUl: Long, val goalUl: Long?) {
    /** In [unit], as far as the owner can see: eight glasses of 8 oz are 64 oz, though each was rounded a little when saved. `null` without a goal. */
    fun leftIn(unit: VolumeUnit): BigDecimal? = goalUl?.let { (unit.shown(it) - unit.shown(totalUl)).max(BigDecimal.ZERO) }
}

/** Every day from [from] to [to], also those without water. */
fun Reader.waterDays(from: LocalDate, to: LocalDate): List<WaterDay> {
    val drinks = between(WATER_ENTRY, from, to).groupBy { it.data.day }
    val goals = all(WATER_GOAL).map { it.data }
    return from.daysThrough(to).map { day ->
        val onDay = drinks[day].orEmpty()
        WaterDay(day, onDay.size, onDay.sumOf { it.data.volumeUl }, goals.lastOrNull { it.effectiveFrom <= day }?.volumeUl)
    }
}

/** The saved unit and cups, or what is usual in the phone's region until the owner has chosen. */
fun Reader.waterSettings(region: Locale = Locale.getDefault()): WaterSettings =
    get(WATER_SETTINGS)?.data ?: WaterSettings(if (region.country in setOf("US", "LR", "MM")) VolumeUnit.FL_OZ else VolumeUnit.ML)

/** From [today] on. `null` stops having a goal. Saving the goal that is already there changes nothing. */
fun Editor.setWaterGoal(today: LocalDate, volumeUl: Long?) {
    if (inForce(WATER_GOAL, today)?.data?.volumeUl != volumeUl) addVersion(WATER_GOAL, WaterGoal(today, volumeUl))
}
