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
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.Goal
import com.thelab.core.data.LEAST_CAL
import com.thelab.core.data.Nutrient
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.data.changedTo
import com.thelab.core.data.differByDay
import com.thelab.core.data.energyFor
import com.thelab.core.data.lifePause
import com.thelab.core.data.nutrientsFor
import com.thelab.core.data.proteinAndFatCal
import com.thelab.core.data.shown
import com.thelab.core.data.startPhase
import com.thelab.core.data.trendWeight
import com.thelab.core.data.usualProteinAndFat
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import java.math.BigDecimal
import java.time.LocalDate

private data class Before(val targets: Targets?, val weightG: Long?, val onHold: Boolean)

/** What to eat: calories, protein and fat are typed, and carbs are the rest. Either for a new phase or by hand. */
@Composable
internal fun EditTargetsScreen(key: EditTargets, navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { 
        // Changing a planned phase starts from what was planned for it.
        val day = key.phase?.replaces?.let(LocalDate::parse)?.takeIf { it > today } ?: today
        Before(inForce(TARGETS, day)?.data, trendWeight(today), lifePause() != null)
    }
    val before = saved.value
    if (before == null) LabScreen("Daily targets", onBack = navigator::back) { if (saved.unreadable) LabUnreadable() }
    else EditTargetsForm(key.phase, before, today, navigator)
}

private enum class Part { ENERGY, PROTEIN, FAT }

@Composable
private fun EditTargetsForm(phase: NewPhase?, before: Before, today: LocalDate, navigator: Navigator) {
    // Read once: saving changes them, and the numbers being typed must not jump.
    val wanted = phase?.let { energyFor(it.burnedCal, it.weeklyChangeG) }
    val old = before.targets
    val startCal = wanted?.coerceAtLeast(LEAST_CAL) ?: old?.everyDay?.energyCal ?: 2_000_000L
    val (usualProtein, usualFat) = usualProteinAndFat(startCal, before.weightG)
    val energy = rememberNumberEntry(Nutrient.ENERGY.shown(startCal), maxDecimals = 0, maxDigits = 4)
    val protein = rememberNumberEntry(old?.everyDay?.proteinMg?.let(::wholeGrams) ?: BigDecimal(usualProtein), maxDecimals = 0, maxDigits = 3)
    val fat = rememberNumberEntry(old?.everyDay?.fatMg?.let(::wholeGrams) ?: BigDecimal(usualFat), maxDecimals = 0, maxDigits = 3)
    var part by rememberSaveable { mutableStateOf(Part.ENERGY) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    val save = rememberSave()

    val energyCal = energy.value?.let { it.toLong() * 1000 }
    val proteinG = protein.value?.toLong()
    val fatG = fat.value?.toLong()
    val fits = energyCal != null && proteinG != null && fatG != null && proteinAndFatCal(proteinG, fatG) <= energyCal
    val nutrients = if (fits) nutrientsFor(energyCal, proteinG, fatG, old?.everyDay?.fiberMg) else null
    val from = phase?.from?.let(LocalDate::parse)?.takeIf { it > today }

    val typing = when (part) {
        Part.ENERGY -> energy
        Part.PROTEIN -> protein
        Part.FAT -> fat
    }

    fun onSave() {
        message = null
        when {
            energyCal == null || energyCal < 500_000 -> message = "Type the calories for a day, at least 500."
            proteinG == null || fatG == null -> message = "Type protein and fat, or 0 for none."
            nutrients == null -> message = "Protein and fat alone come to ${kcal(proteinAndFatCal(proteinG, fatG))}. Lower one, or raise the calories."
            else -> save(onDone = { repeat(if (phase == null) 1 else 2) { navigator.back() } }) {
                // Asked again now, in case midnight has passed since the screen opened.
                val now = LocalDate.now()
                val day = maxOf(from ?: now, now)
                val new = old?.changedTo(nutrients, day) ?: Targets(day, nutrients, null, null)
                if (phase != null) startPhase(Goal(day, phase.phase, phase.weeklyChangeG, phase.goalWeightG), new, now, phase.programId, phase.replaces?.let(LocalDate::parse))
                else if (new.everyDay != old?.everyDay) addVersion(TARGETS, new)
            }
        }
        // Typing again replaces the number that was refused.
        if (message != null) typing.select()
    }

    LabScreen(
        title = "Daily targets",
        onBack = navigator::back,
        bottom = {
            LabNumberPad(
                entry = typing,
                action = if (phase == null) "Save" else if (from == null) "Start" else "Plan",
                onAction = { onSave() },
                step = BigDecimal(if (part == Part.ENERGY) 50 else 5),
            )
        },
    ) {
        (message ?: save.message)?.let { Message(it) }
        if (phase != null) {
            val whenText = if (from == null) "from today" else "from ${from.text(today)}"
            val low = wanted != null && wanted < LEAST_CAL
            LabHint("${phase.phase.label} $whenText. " + if (low) "Your pace would need only ${kcal(maxOf(0, wanted))}, which is less than the app suggests eating. Consider a slower cut." else "Past days keep the targets they had.")
        }
        if (before.onHold) LabHint(CALORIES_ON_HOLD)
        if (old?.differByDay == true) LabHint("These are for an average day. Your training and rest day targets change by the same amounts.")
        LabNumberField("Calories", energy, part == Part.ENERGY, { part = Part.ENERGY }, unit = "kcal")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LabNumberField("Protein", protein, part == Part.PROTEIN, { part = Part.PROTEIN }, Modifier.weight(1f), unit = "g")
            LabNumberField("Fat", fat, part == Part.FAT, { part = Part.FAT }, Modifier.weight(1f), unit = "g")
        }
        LabCard(title = "Carbs") {
            Text(nutrients?.carbsMg?.let { Nutrient.CARBS.grams(it) } ?: "–", style = MaterialTheme.typography.titleLarge)
            LabHint("Whatever calories are left. Weekly updates change carbs first and leave protein alone.")
        }
        if (old == null && before.weightG != null) LabHint("Protein starts at 2 g and fat at 1 g for each kg you weigh, a usual level for lifters.")
    }
}

internal fun wholeGrams(mg: Long) = BigDecimal(Math.round(mg / 1000.0))
