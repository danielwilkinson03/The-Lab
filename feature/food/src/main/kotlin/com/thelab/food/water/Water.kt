package com.thelab.food.water

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.Day
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.VolumeUnit
import com.thelab.core.data.WATER_ENTRY
import com.thelab.core.data.WaterCup
import com.thelab.core.data.WaterDay
import com.thelab.core.data.WaterEntry
import com.thelab.core.data.WaterSettings
import com.thelab.core.data.daysThrough
import com.thelab.core.data.newId
import com.thelab.core.data.shown
import com.thelab.core.data.waterDays
import com.thelab.core.data.waterSettings
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.food.log.FoodLog
import com.thelab.food.log.Slot
import com.thelab.food.log.at
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Locale

/*
 * Water has a page of its own, a card on Today that logs a cup with one tap, and a card in the food log that opens the
 * page. What is saved is in Water.kt in core/data. It never counts as food, and drinks in the food log don't count as water.
 */

val WATER_PART = FeaturePart("food.water", "Water", "Log water with one tap, with your own cups and a daily goal")

/** @property day `null` for today, also after midnight. */
@Serializable
data class Water(val day: Day? = null) : NavKey

/** Logs an amount that no cup has. */
@Serializable
data class OtherWater(val day: Day? = null) : NavKey

@Serializable
data class ChangeWater(val entryId: String) : NavKey

@Serializable
data object SetWaterGoal : NavKey

@Serializable
data object WaterCups : NavKey

/** @property cupId `null` for a new one. */
@Serializable
data class EditCup(val cupId: String? = null) : NavKey

internal fun EntryProviderScope<NavKey>.waterScreens(navigator: Navigator) {
    entry<Water> { WaterScreen(it, navigator) }
    entry<OtherWater> { OtherWaterScreen(it, navigator) }
    entry<ChangeWater> { ChangeWaterScreen(it, navigator) }
    entry<SetWaterGoal> { WaterGoalScreen(navigator) }
    entry<WaterCups> { WaterCupsScreen(navigator) }
    entry<EditCup> { EditCupScreen(it, navigator) }
}

/** How many days the chart has. */
internal const val WATER_DAYS = 30L

/** A day and the ones before it, read at the same moment. [days] ends with [today]. */
internal data class WaterLog(val today: WaterDay, val days: List<WaterDay>, val drinks: List<Record<WaterEntry>>, val settings: WaterSettings) {
    val unit get() = settings.unit
}

internal fun Reader.waterLog(day: LocalDate, daysBefore: Long = 0): WaterLog {
    val days = waterDays(day.minusDays(daysBefore), day)
    return WaterLog(days.last(), days, between(WATER_ENTRY, day, day), waterSettings())
}

internal val VolumeUnit.label get() = if (this == VolumeUnit.FL_OZ) "oz" else "ml"

internal fun BigDecimal.grouped(): String = "%,.${scale().coerceAtLeast(0)}f".format(Locale.US, this)

/** Only the number, such as "16.9". */
internal fun VolumeUnit.number(microliters: Long) = shown(microliters).grouped()

/** Such as "16.9 oz". */
internal fun VolumeUnit.text(microliters: Long) = "${number(microliters)} $label"

/** Such as "24 / 64 oz", or "24 oz" without a goal. */
internal fun WaterDay.amountText(unit: VolumeUnit) = goalUl?.let { "${unit.number(totalUl)} / ${unit.text(it)}" } ?: unit.text(totalUl)

/** Such as "40 oz to go". `null` without a goal. */
internal fun WaterDay.leftText(unit: VolumeUnit) = leftIn(unit)?.let { if (it.signum() == 0) "Goal reached" else "${it.grouped()} ${unit.label} to go" }

internal val WaterDay.share: Float get() = goalUl?.let { totalUl.toFloat() / it } ?: 0f

internal fun WaterEntry.describe(unit: VolumeUnit) = listOfNotNull(name, unit.text(volumeUl)).joinToString(", ")

/** Logs [cup] on [day], or now when that is `null`. */
internal fun FoodLog.addCup(cup: WaterCup, day: LocalDate?, now: ZonedDateTime, unit: VolumeUnit) = addDrink(cup.name, cup.volumeUl, day, now, unit, newId())

internal fun FoodLog.addDrink(name: String?, volumeUl: Long, day: LocalDate?, now: ZonedDateTime, unit: VolumeUnit, page: String) {
    val time = Slot(day).at(now)
    val entry = WaterEntry(time.day, time.at, name, volumeUl)
    addWater(entry, "Added ${entry.describe(unit)}", page)
}

/** Over the days before today that have any: a day without is one that wasn't logged. */
internal fun average(days: List<WaterDay>, today: LocalDate, unit: VolumeUnit): String? {
    val logged = days.filter { it.day < today && it.drinks > 0 }
    if (logged.isEmpty()) return null
    val each = BigDecimal(logged.sumOf { it.totalUl }).divide(BigDecimal(logged.size), 0, RoundingMode.HALF_UP).toLong()
    return "${unit.text(each)} a day on average, over ${if (logged.size == 1) "1 day" else "${logged.size} days"} with water logged."
}

/** The page for Claude, or `null` while nothing was logged. */
internal fun askAbout(log: WaterLog, now: LocalDate): String? {
    val first = log.days.firstOrNull { it.drinks > 0 }?.day ?: return null
    val byDay = log.days.associateBy { it.day }
    return askClaudeText(
        "The water I drank, up to ${log.today.day.inFull()}",
        "Drinks in my food log, such as coffee or milk, are not in it.",
        average(log.days, now, log.unit),
        "",
        "Each day, newest first, with the goal it had:",
        *first.daysThrough(log.today.day).asReversed().map { day ->
            val water = byDay.getValue(day)
            "- ${day.inFull()}: ${if (water.drinks == 0) "nothing logged" else log.unit.text(water.totalUl)}" +
                water.goalUl?.let { ", goal ${log.unit.text(it)}" }.orEmpty() + if (day == now) ", not over yet" else ""
        }.toTypedArray(),
    )
}
