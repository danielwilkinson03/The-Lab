package com.thelab.food.water

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.ONE_DRINK_UL
import com.thelab.core.data.VolumeUnit
import com.thelab.core.data.WATER_ENTRY
import com.thelab.core.data.WATER_GOAL
import com.thelab.core.data.WATER_GOAL_UL
import com.thelab.core.data.WaterCup
import com.thelab.core.data.WaterSettings
import com.thelab.core.data.newId
import com.thelab.core.data.shown
import com.thelab.core.data.toMicroliters
import com.thelab.core.data.waterSettings
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.confirmLeaving
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.core.ui.rememberSaved
import com.thelab.food.log.LocalNow
import com.thelab.food.log.ProblemLine
import com.thelab.food.log.UndoLine
import com.thelab.food.log.rememberFoodLog
import com.thelab.food.log.rememberNow
import java.math.BigDecimal

private val VolumeUnit.decimals get() = if (this == VolumeUnit.FL_OZ) 1 else 0
private val VolumeUnit.digits get() = if (this == VolumeUnit.FL_OZ) 3 else 5
private val VolumeUnit.step get() = BigDecimal(if (this == VolumeUnit.FL_OZ) 1 else 50)

/** What was typed, or why it can't be used. An amount that still reads as it did [before] keeps it exactly. */
private fun VolumeUnit.read(typed: BigDecimal?, range: LongRange, before: Long?): Pair<Long?, String?> {
    val volume = typed?.let { if (before != null && shown(before).compareTo(it) == 0) before else toMicroliters(it) }
    return when {
        volume == null || volume == 0L -> null to "Type an amount first."
        volume !in range -> null to "That's more than ${text(range.last)}. Type a smaller amount."
        else -> volume to null
    }
}

/** A page with one volume on a number pad. What was typed is dropped when the unit was changed from another tab: 24 oz must not become 24 ml. */
@Composable
private fun VolumePage(
    title: String,
    label: String,
    unit: VolumeUnit,
    start: Long?,
    range: LongRange,
    action: String,
    onBack: () -> Unit,
    onSave: (Long) -> Unit,
    below: @Composable ColumnScope.() -> Unit = {},
) = key(unit.name) {
    val entry = rememberNumberEntry(start?.let(unit::shown), unit.decimals, unit.digits)
    // Gone as soon as another number is typed.
    var problem by rememberSaveable(entry.text) { mutableStateOf<String?>(null) }
    LabScreen(
        title = title,
        onBack = onBack,
        bottom = {
            ProblemLine(problem)
            LabNumberPad(entry, action, step = unit.step, onAction = {
                val (volume, why) = unit.read(entry.value, range, start)
                problem = why
                if (volume != null) onSave(volume)
            })
        },
    ) {
        LabNumberField(label, entry, selected = true, onSelect = {}, Modifier.fillMaxWidth(), unit = unit.label)
        below()
    }
}

@Composable
internal fun OtherWaterScreen(key: OtherWater, navigator: Navigator) {
    val saved = rememberSaved { waterSettings() }
    val unit = saved.value?.unit ?: return LabScreen("Add water", onBack = navigator::back) { if (saved.unreadable) LabUnreadable() }
    val log = rememberFoodLog()
    val now = LocalNow.current
    val page = rememberSaveable { newId() }
    // The save goes on after this page closes, and the page below says what was added.
    VolumePage("Add water", "Amount", unit, null, ONE_DRINK_UL, "Add", navigator::back, onSave = {
        log.addDrink(null, it, key.day, now(), unit, page)
        navigator.close(key)
    })
}

@Composable
internal fun ChangeWaterScreen(key: ChangeWater, navigator: Navigator) {
    val saved = rememberSaved(key) { get(WATER_ENTRY, key.entryId) to waterSettings().unit }
    val log = rememberFoodLog()
    // Held still, so that a deleted drink doesn't empty the page just before it closes.
    val first = rememberFirst(saved.value) { it.first != null }
    val drink = first?.first
    if (drink == null) {
        return LabScreen("Change water", onBack = navigator::back) {
            if (saved.unreadable) LabUnreadable() else if (saved.value != null) LabHint("This drink is no longer in your log.")
        }
    }
    val unit = first.second
    VolumePage("Change water", drink.data.name ?: "Amount", unit, drink.data.volumeUl, ONE_DRINK_UL, "Save", navigator::back, onSave = {
        val changed = drink.data.copy(volumeUl = it)
        log.changeWater(drink, it, "Changed to ${changed.describe(unit)}") { navigator.close(key) }
    }) {
        LabSecondaryButton("Delete this drink", { log.deleteWater(drink, "Deleted ${drink.data.describe(unit)}") { navigator.close(key) } }, icon = LabIcons.delete)
    }
}

/** The first value that is [good], also after it changes. */
@Composable
private fun <T : Any> rememberFirst(value: T?, good: (T) -> Boolean): T? {
    val held = remember { arrayOfNulls<Any>(1) }
    if (held[0] == null && value != null && good(value)) held[0] = value
    @Suppress("UNCHECKED_CAST") // Only what was put in above.
    return held[0] as T?
}

@Composable
internal fun WaterGoalScreen(navigator: Navigator) {
    val today = rememberNow().toLocalDate()
    val saved = rememberSaved(today) { (inForce(WATER_GOAL, today)?.data?.volumeUl ?: 0L) to waterSettings().unit }
    val (goal, unit) = rememberFirst(saved.value) { true }
        ?: return LabScreen("Water goal", onBack = navigator::back) { if (saved.unreadable) LabUnreadable() }
    val log = rememberFoodLog()
    fun save(volume: Long?) = log.setWaterGoal(today, volume) { navigator.close(SetWaterGoal) }
    val usual = unit.toMicroliters(BigDecimal(if (unit == VolumeUnit.FL_OZ) 64 else 2000))
    VolumePage("Water goal", "Each day", unit, if (goal == 0L) usual else goal, WATER_GOAL_UL, "Save", navigator::back, onSave = ::save) {
        if (goal == 0L) LabHint("${unit.text(usual)} is only a common place to start. Change it to what suits you.")
        else {
            LabHint("A change counts from today. Past days keep the goal they had.")
            LabSecondaryButton("Remove the goal", { save(null) }, icon = LabIcons.delete)
        }
    }
}

@Composable
internal fun WaterCupsScreen(navigator: Navigator) {
    val saved = rememberSaved { waterSettings() }
    val log = rememberFoodLog()
    val cups = saved.value?.cupsToShow.orEmpty()
    LabScreen(
        title = "Cups and bottles",
        onBack = navigator::back,
        bottom = {
            UndoLine(ofWater = true)
            if (saved.value != null && cups.size < WaterSettings.MOST_CUPS) LabButton("Add a cup or bottle", { navigator.open(EditCup()) }, icon = LabIcons.add)
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        val unit = saved.value?.unit ?: return@LabScreen
        LabCard(title = "Yours", icon = LabIcons.cup) {
            LabHint(if (cups.isEmpty()) "None yet. Add the ones you drink from." else "The first $CUPS_IN_A_ROW are on Today. Tap one to change it, or its arrow to move it up.")
            cups.forEachIndexed { index, cup ->
                key(cup.id) {
                    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Change") { navigator.open(EditCup(cup.id)) }.heightIn(min = 56.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Text(cup.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Text(unit.text(cup.volumeUl), style = MaterialTheme.typography.titleMedium)
                        if (index == 0) Spacer(Modifier.size(48.dp))
                        else LabIconButton(LabIcons.up, "Move ${cup.name} up") { log.changeWaterSettings("Moved ${cup.name} up") { it.movedUp(cup.id) } }
                    }
                }
            }
        }
        LabCard(title = "Unit", icon = LabIcons.units) {
            LabChoice(VolumeUnit.entries, unit, { if (it == VolumeUnit.FL_OZ) "Ounces" else "Milliliters" }, { new ->
                if (new != unit) log.changeWaterSettings("Changed to ${new.label}") { it.copy(unit = new) }
            })
        }
    }
}

internal fun WaterSettings.movedUp(cupId: String): WaterSettings {
    val index = cupsToShow.indexOfFirst { it.id == cupId }
    if (index <= 0) return this
    return copy(cups = cupsToShow.toMutableList().apply { add(index - 1, removeAt(index)) })
}

/** Changes [cup], or adds it at the end when it is new. */
internal fun WaterSettings.with(cup: WaterCup): WaterSettings =
    copy(cups = if (cupsToShow.any { it.id == cup.id }) cupsToShow.map { if (it.id == cup.id) cup else it } else cupsToShow + cup)

@Composable
internal fun EditCupScreen(key: EditCup, navigator: Navigator) {
    val saved = rememberSaved(key) { waterSettings() }
    val settings = rememberFirst(saved.value) { true }
        ?: return LabScreen("Cup or bottle", onBack = navigator::back) { if (saved.unreadable) LabUnreadable() }
    // As in VolumePage: a size typed in ounces must not be saved as milliliters.
    key(settings.unit.name) { CupForm(key, settings, navigator) }
}

@Composable
private fun CupForm(key: EditCup, settings: WaterSettings, navigator: Navigator) {
    val unit = settings.unit
    val log = rememberFoodLog()
    // Made once, so that saving again after a failure can't add it twice.
    val id = rememberSaveable { key.cupId ?: newId() }
    val old = settings.cupsToShow.firstOrNull { it.id == id }
    val oldSize = old?.let { unit.shown(it.volumeUl).toPlainString() }.orEmpty()
    var name by rememberSaveable { mutableStateOf(old?.name.orEmpty()) }
    var size by rememberSaveable { mutableStateOf(oldSize) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }

    fun save() {
        val typed = name.trim()
        val (volume, why) = unit.read(size.toBigDecimalOrNull(), ONE_DRINK_UL, old?.volumeUl)
        problem = if (typed.isEmpty()) "Type a name first." else why
        if (problem != null || volume == null) return
        val cup = WaterCup(id, typed, volume)
        log.changeWaterSettings(if (old == null) "Added $typed to your cups" else "Changed $typed", { navigator.close(key) }) { it.with(cup) }
    }

    val leave = confirmLeaving(changed = name != old?.name.orEmpty() || size != oldSize, onLeave = navigator::back)
    LabScreen(
        title = if (key.cupId == null) "New cup or bottle" else "Change cup or bottle",
        onBack = leave,
        bottom = {
            ProblemLine(problem)
            LabButton("Save", ::save)
        },
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it.take(LONGEST_NAME)
                problem = null
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Name") },
            placeholder = { Text("Gym bottle") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            singleLine = true,
        )
        OutlinedTextField(
            value = size,
            onValueChange = {
                size = it.asSize(unit)
                problem = null
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Size in ${unit.label}") },
            keyboardOptions = KeyboardOptions(keyboardType = if (unit.decimals > 0) KeyboardType.Decimal else KeyboardType.Number),
            singleLine = true,
        )
        if (old != null) {
            LabHint("What you already logged keeps its size.")
            LabSecondaryButton("Remove ${old.name}", {
                log.changeWaterSettings("Removed ${old.name}", { navigator.close(key) }) { now -> now.copy(cups = now.cupsToShow.filter { it.id != id }) }
            }, icon = LabIcons.delete)
        }
    }
}

/** Fits on a button that takes a third of the page. */
private const val LONGEST_NAME = 20

/** Only what is a number in this unit. Some keyboards have a comma for the decimal point. */
internal fun String.asSize(unit: VolumeUnit): String {
    val clean = replace(',', '.').filter { it in '0'..'9' || it == '.' }
    val whole = clean.substringBefore('.').take(unit.digits)
    return if (unit.decimals == 0 || '.' !in clean) whole else "$whole.${clean.substringAfter('.').replace(".", "").take(unit.decimals)}"
}
