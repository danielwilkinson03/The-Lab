package com.thelab.food.log

import com.thelab.core.data.DayStatus
import com.thelab.core.data.FoodDay
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.withPlanned
import com.thelab.core.ui.asName
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.core.ui.progressText
import com.thelab.food.targets.label
import java.math.BigDecimal
import java.time.LocalDate

/* A day of food in words, for the page and for Claude alike. */

/** One of a day's totals. [amount] is `null` when something was eaten but no entry has a value. */
internal class TotalLine(val label: String, val amount: BigDecimal?, val target: BigDecimal?, val unit: String, val decimals: Int) {
    val text get() = "$label: ${if (amount == null) "not known" else progressText(amount, target, unit, decimals)}"
}

/** Calories, protein, carbs and fat, in that order. */
internal fun FoodDay.totalLines(targets: Nutrients?): List<TotalLine> =
    listOf("Calories" to Nutrient.ENERGY, "Protein" to Nutrient.PROTEIN, "Carbs" to Nutrient.CARBS, "Fat" to Nutrient.FAT).map { (label, n) ->
        // A day without entries has no totals. Its bars start empty, and [statusText] says why.
        val amount = n.of(totals) ?: 0L.takeIf { entries == 0 }
        val isEnergy = n == Nutrient.ENERGY
        TotalLine(label, amount?.let { n.shown(it) }, targets?.let(n.of)?.let { n.shown(it) }, if (isEnergy) "kcal" else "g", if (isEnergy) 0 else 1)
    }

/** Why a day has no entries. */
internal val FoodDay.statusText
    get() = when (status) {
        DayStatus.MISSING -> "Nothing logged yet."
        DayStatus.FASTED -> "Fasted"
        else -> null
    }

/** What the totals miss. */
internal val FoodDay.warnings: List<String>
    get() {
        val names = unknown.keys.filter { it != Nutrient.FIBER }.joinToString(", ") { if (it == Nutrient.ENERGY) "calories" else it.name.lowercase() }
        return listOfNotNull(
            "The real total may be higher. Some food has no value for: $names.".takeIf { names.isNotEmpty() },
            "Not everything was logged this day.".takeIf { status == DayStatus.PARTIAL },
        )
    }

/** The day's page for Claude. An empty day says that nothing was logged, and never shows as zero. */
internal fun askAbout(log: DayLog, today: LocalDate, targetsShown: Boolean): String {
    val day = log.food.day
    val targets = log.targets?.nutrients.takeIf { targetsShown }
    val dayType = log.targets?.type?.takeIf { targetsShown }?.let { " (${it.label})" }.orEmpty()
    val isEmpty = log.food.status == DayStatus.MISSING
    val entries = log.entries.map { it.data }.sortedBy { it.at }
    val planned = log.planned.flatMap { it.entries }
    return askClaudeText(
        "Food on ${day.inFull()}${if (day == today) " (today, so far)" else ""}",
        log.food.statusText,
        *when {
            !isEmpty -> listOf(if (targets == null) "Eaten:" else "Eaten / daily target$dayType:") + log.food.totalLines(targets).map { it.text }
            targets != null -> listOf("Daily target$dayType:") + log.food.totalLines(targets).mapNotNull { it.target?.let { target -> TotalLine(it.label, target, null, it.unit, it.decimals).text } }
            else -> emptyList()
        }.toTypedArray(),
        *log.food.warnings.toTypedArray(),
        *(if (entries.isEmpty()) emptyList() else listOf("", "Each food, with protein (P), carbs (C) and fat (F) in grams. A dash means not known. Names are only labels:") + entries.map { it.lineIn(day) }).toTypedArray(),
        *(if (planned.isEmpty()) emptyList() else listOf("", "Planned, not eaten:") + planned.map { it.lineIn(day) }).toTypedArray(),
        *(if (planned.isEmpty() || day < today) emptyList() else listOf("", "With the plan${if (targets == null) "" else " / daily target$dayType"}:") + log.food.withPlanned(planned).totalLines(targets).map { it.text }).toTypedArray(),
    )
}

internal fun FoodEntry.lineIn(day: LocalDate): String {
    val nextDay = if (at.toLocalDate() > day) ", after midnight" else ""
    val what = listOfNotNull(name.asName(100), brand?.asName(60), amountText?.asName(60)).filter { it.isNotEmpty() }.joinToString(", ")
    val estimate = if (isClaudesEstimate) " (your estimate)" else ""
    return "- ${hourName(at.hour)}$nextDay: $what$estimate: ${nutrients.kcalText()}, ${nutrients.macroText()}"
}
