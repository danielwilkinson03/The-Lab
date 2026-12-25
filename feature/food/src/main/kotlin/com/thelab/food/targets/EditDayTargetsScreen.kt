package com.thelab.food.targets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.DayType
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.data.lifePause
import com.thelab.core.data.nutrientsFor
import com.thelab.core.data.plannedTrainingDaysAWeek
import com.thelab.core.data.proteinAndFatCal
import com.thelab.core.data.recentTrainingDaysAWeek
import com.thelab.core.data.shown
import com.thelab.core.data.trainingDaysAWeek
import com.thelab.core.data.trendWeight
import com.thelab.core.data.usualProteinAndFat
import com.thelab.core.data.withDays
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.NumberEntry
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import java.math.BigDecimal
import java.time.LocalDate

private data class DaysBefore(
    val targets: Targets?,
    val weightG: Long?,
    /** Training days a week that the program has, when its days are fixed. */
    val planned: Int?,
    val recent: Int?,
    /** When a planned phase brings targets of its own. */
    val nextTargets: LocalDate?,
    val onHold: Boolean,
)

/** Separate targets for training and rest days. The average day that the weekly update works with follows from them. */
@Composable
internal fun EditDayTargetsScreen(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) {
        DaysBefore(
            targets = inForce(TARGETS, today)?.data,
            weightG = trendWeight(today),
            planned = plannedTrainingDaysAWeek(today),
            recent = recentTrainingDaysAWeek(today),
            nextTargets = all(TARGETS).map { it.data.effectiveFrom }.filter { it > today }.minOrNull(),
            onHold = lifePause() != null,
        )
    }
    val before = saved.value
    val targets = before?.targets
    if (targets != null) {
        EditDayTargetsForm(targets, before, today, navigator)
        return
    }
    LabScreen(TITLE, onBack = navigator::back) {
        if (saved.unreadable) LabUnreadable() else if (before != null) LabHint("Choose a phase first, to get daily targets.")
    }
}

private const val TITLE = "Training and rest days"

/** The numbers typed for one kind of day. */
private class DayEntries(val type: DayType, val energy: NumberEntry, val protein: NumberEntry, val fat: NumberEntry, private val fiberMg: Long?) {
    val energyCal get() = energy.value?.let { it.toLong() * 1000 }
    val proteinG get() = protein.value?.toLong()
    val fatG get() = fat.value?.toLong()

    /** `null` until the numbers are complete and fit together. */
    val nutrients: Nutrients?
        get() = if (problem() == null) nutrientsFor(energyCal!!, proteinG!!, fatG!!, fiberMg) else null

    /** What is wrong, with the number to type again. */
    fun problem(): Pair<NumberEntry, String>? {
        val cal = energyCal
        val protein = proteinG
        val fat = fatG
        return when {
            cal == null || cal < 500_000 -> energy to "Type the calories for a ${type.label}, at least 500."
            protein == null || fat == null -> (if (protein == null) this.protein else this.fat) to "Type protein and fat for a ${type.label}, or 0 for none."
            proteinAndFatCal(protein, fat) > cal -> energy to "On a ${type.label}, protein and fat alone come to ${kcal(proteinAndFatCal(protein, fat))}. Lower one, or raise the calories."
            else -> null
        }
    }
}

@Composable
private fun rememberDayEntries(type: DayType, before: DaysBefore, targets: Targets): DayEntries {
    val old = (if (type == DayType.TRAINING) targets.trainingDay else targets.restDay) ?: targets.everyDay
    val startCal = old.energyCal ?: 2_000_000L
    val (usualProtein, usualFat) = usualProteinAndFat(startCal, before.weightG)
    return DayEntries(
        type = type,
        energy = rememberNumberEntry(Nutrient.ENERGY.shown(startCal), maxDecimals = 0, maxDigits = 4),
        protein = rememberNumberEntry(old.proteinMg?.let(::wholeGrams) ?: BigDecimal(usualProtein), maxDecimals = 0, maxDigits = 3),
        fat = rememberNumberEntry(old.fatMg?.let(::wholeGrams) ?: BigDecimal(usualFat), maxDecimals = 0, maxDigits = 3),
        fiberMg = old.fiberMg,
    )
}

@Composable
private fun EditDayTargetsForm(old: Targets, before: DaysBefore, today: LocalDate, navigator: Navigator) {
    val training = rememberDayEntries(DayType.TRAINING, before, old)
    val rest = rememberDayEntries(DayType.REST, before, old)
    // What the owner typed last time comes before what the program or the last weeks say.
    val daysAWeek = rememberNumberEntry((old.trainingDaysAWeek() ?: before.planned ?: before.recent)?.let { BigDecimal(it) }, maxDecimals = 0, maxDigits = 1)
    val entries = listOf(training.energy, training.protein, training.fat, rest.energy, rest.protein, rest.fat, daysAWeek)
    var picked by rememberSaveable { mutableStateOf(0) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    val save = rememberSave()

    val typing = entries[picked]
    val days = daysAWeek.value?.toInt()?.takeIf { it in 1..7 }
    val trainingDay = training.nutrients
    val restDay = rest.nutrients
    val new = if (trainingDay != null && restDay != null && days != null) old.withDays(trainingDay, restDay, days, today) else null

    val problem = training.problem() ?: rest.problem() ?: if (days == null) daysAWeek to "Type how many days a week you train, from 1 to 7." else null

    fun onSave() {
        message = problem?.second
        if (problem != null) {
            picked = entries.indexOf(problem.first)
            // Typing again replaces the number that was refused.
            problem.first.select()
        } else if (new != null) {
            save(onDone = navigator::back) {
                // Asked again now, in case midnight has passed since the screen opened.
                if (new != old.copy(effectiveFrom = new.effectiveFrom)) addVersion(TARGETS, new.copy(effectiveFrom = LocalDate.now()))
            }
        }
    }

    @Composable
    fun Field(label: String, entry: NumberEntry, unit: String?, modifier: Modifier = Modifier) =
        LabNumberField(label, entry, entry === typing, { picked = entries.indexOf(entry) }, modifier, unit)

    @Composable
    fun Day(title: String, day: DayEntries) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Field("Calories", day.energy, "kcal")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field("Protein", day.protein, "g", Modifier.weight(1f))
            Field("Fat", day.fat, "g", Modifier.weight(1f))
        }
        LabHint("Carbs are the rest: ${day.nutrients?.carbsMg?.let { Nutrient.CARBS.grams(it) } ?: "–"}")
    }

    LabScreen(
        title = TITLE,
        onBack = navigator::back,
        bottom = {
            // Not at the top as on shorter pages: this one is usually scrolled down when Save is tapped.
            (message?.takeIf { it == problem?.second } ?: save.message)?.let { Message(it) }
            LabNumberPad(
                entry = typing,
                action = "Save",
                onAction = { onSave() },
                step = BigDecimal(if (typing === daysAWeek) 1 else if (typing === training.energy || typing === rest.energy) 50 else 5),
            )
        },
    ) {
        if (before.onHold) LabHint(CALORIES_ON_HOLD)
        Day("Training day", training)
        Day("Rest day", rest)
        Field("Training days a week", daysAWeek, null)
        if (before.planned != null && days != null && before.planned != days) LabHint("Your program has ${before.planned} a week.")
        LabCard(title = "Average day") {
            Text(new?.everyDay?.energyCal?.let(::kcal) ?: "–", style = MaterialTheme.typography.titleLarge)
            val change = new?.everyDay?.energyCal?.let { it - (old.everyDay.energyCal ?: it) }
            if (change != null && change != 0L) LabHint("${kcal(kotlin.math.abs(change))} ${if (change > 0) "more" else "less"} than now")
            LabHint("The weekly update checks this against what you burn, and moves both kinds of day by the same amount.")
        }
        LabHint("A day counts as a training day when your program has a workout on that weekday, or once you log a set. Past days keep the targets they had.")
        before.nextTargets?.let { LabHint("The phase planned from ${it.text(today)} has its own targets, which stay as they are.") }
    }
}
