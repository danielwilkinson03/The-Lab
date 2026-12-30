package com.thelab.food.log

import androidx.annotation.DrawableRes
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.PLANNED_FOOD
import com.thelab.core.isShown
import com.thelab.core.ui.LabChangingIcon
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.comesIn
import com.thelab.food.R
import com.thelab.food.plan.PLAN_DAYS
import com.thelab.food.plan.PLAN_PART
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

@Composable
fun rememberFoodLog(): FoodLog {
    val app = LocalContext.current.applicationContext
    return remember(app) { FoodLog.of(app) }
}

/**
 * One food: its name, how much and its numbers. Tapping it opens it, and [end] can hold a button of its own.
 *
 * @param onHold picks it, on a page where several foods can be picked.
 * @param isPicked shows a box with or without a tick. `null` while nothing is being picked.
 */
@Composable
fun EntryRow(
    entry: FoodEntry,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onHold: (() -> Unit)? = null,
    isPicked: Boolean? = null,
    end: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onHold, onLongClickLabel = "Pick".takeIf { onHold != null })
            .semantics { if (isPicked != null) selected = isPicked }
            .heightIn(min = 60.dp).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The row itself says whether it is picked.
        if (isPicked != null) Checkbox(checked = isPicked, onCheckedChange = null, modifier = Modifier.clearAndSetSemantics {})
        Column(modifier = Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            listOfNotNull(entry.brand, entry.amountText, "Estimate".takeIf { entry.isClaudesEstimate }).joinToString(" · ").ifEmpty { null }?.let { LabHint(it) }
            LabHint("${entry.nutrients.kcalText()}  ·  ${entry.nutrients.macroText()}")
        }
        end()
    }
}

/** Logs with one tap. Once [done], it shows a tick and another tap takes it back. */
@Composable
fun AddButton(name: String, done: Boolean, onClick: () -> Unit) {
    IconAction(if (done) R.drawable.ic_check else R.drawable.ic_add, if (done) "Take back $name" else "Add $name", onClick)
}

@Composable
fun IconAction(@DrawableRes icon: Int, description: String, onClick: () -> Unit) {
    FilledTonalIconButton(onClick, Modifier.semantics { contentDescription = description }, shape = MaterialTheme.shapes.small) { LabChangingIcon(icon) }
}

/** What was logged with one tap on a page, to show a tick and allow taking it back. */
class OneTapLog internal constructor(private val added: Map<String, List<String>>, private val saved: Set<String>, val toggle: (key: String, entries: List<FoodEntry>) -> Unit) {
    /** Still logged. [key] is whatever the page passed to [toggle]. */
    fun isAdded(key: String) = added[key].orEmpty().any { it in saved }
}

/** For a page with [AddButton]s. Starts again without ticks when another [slot] is chosen. */
@Composable
fun rememberOneTapLog(slot: Slot): OneTapLog {
    val now = LocalNow.current
    val log = rememberFoodLog()
    var added by rememberSaveable(slot) { mutableStateOf(hashMapOf<String, ArrayList<String>>()) }
    val day = slot.at(rememberNow()).day
    val plan = slot.isPlan()
    val saved = watch("ids-$day-$plan", { between(if (plan) PLANNED_FOOD else FOOD_ENTRY, day, day).map { it.id }.toSet() }).value.orEmpty()
    return OneTapLog(added, saved) { key, entries ->
        val ids = added[key].orEmpty()
        if (ids.any { it in saved }) log.takeBack(ids, entries, plan)
        else log.addNow(entries, slot.at(now()), plan) { added = HashMap(added).apply { put(key, ArrayList(it)) } }
    }
}

/** What was just saved, with Undo. Goes in the `bottom` of every screen that can follow a save. [ofWater] on the pages about water. */
@Composable
fun UndoLine(ofWater: Boolean = false) {
    val log = rememberFoodLog()
    ProblemLine(null)
    val change = (if (ofWater) log.lastWaterChange else log.lastChange) ?: return
    LaunchedEffect(change) {
        delay(30_000)
        log.forget(change)
    }
    Row(modifier = Modifier.comesIn(change).fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            change.text,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        TextButton(onClick = { log.undo(change) }) { Text("Undo") }
    }
}

/** Why nothing was saved: [problem], or else a save that failed. Goes on every page with a save button. */
@Composable
fun ProblemLine(problem: String?) {
    val log = rememberFoodLog()
    val text = problem ?: log.failure ?: return
    LaunchedEffect(log.failure) {
        delay(30_000)
        log.forgetFailure()
    }
    Text(text, Modifier.comesIn(text).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
}

/**
 * The day and time that food is logged at or planned for, each with a menu to change it.
 *
 * @param plans offers the days ahead instead of the ones before.
 * @param isSaved for food already in the log: what was eaten can't move to a day that hasn't come yet.
 */
@Composable
fun SlotPicker(slot: Slot, plans: Boolean = slot.isPlan(), isSaved: Boolean = false, onChange: (Slot) -> Unit) {
    val now = rememberNow()
    val today = now.toLocalDate()
    val day = slot.day ?: today
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        LabHint(if (plans) "Plan for" else "Log to", Modifier.weight(1f))
        val near = when {
            plans -> 0L..PLAN_DAYS
            isSaved && isShown(PLAN_PART) -> -7L..0L
            else -> -7L..1L
        }
        val days = (near.map(today::plusDays) + day).distinct().let { if (plans) it.sorted() else it.sortedDescending() }
        Choice("Day", day.shortName(today), days.map { it.shortName(today) to { onChange(slot.copy(day = it.takeIf { it != today })) } })
        val canBeNow = !plans && slot.canBeNow(now)
        val nowOption = if (canBeNow) listOf("Now" to { onChange(slot.copy(hour = null)) }) else emptyList()
        Choice(
            "Time",
            if (canBeNow && slot.hour == null) "Now" else hourName(slot.at(now).at.hour),
            nowOption + (0..23).map { hourName(it) to { onChange(slot.copy(hour = it)) } },
        )
    }
}

@Composable
internal fun Choice(label: String, chosen: String, options: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilledTonalButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "$label: $chosen" }, shape = MaterialTheme.shapes.small) { Text(chosen) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (name, choose) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        open = false
                        choose()
                    },
                )
            }
        }
    }
}

/** Such as "8 AM". */
fun hourName(hour: Int): String = LocalTime.of(hour, 0).format(HOUR)

/** Such as "Today", "Yesterday" or "Mon, Dec 22". */
fun LocalDate.shortName(today: LocalDate): String = when (ChronoUnit.DAYS.between(today, this)) {
    0L -> "Today"
    -1L -> "Yesterday"
    1L -> "Tomorrow"
    else -> format(if (year == today.year) DAY else DAY_AND_YEAR)
}

/** A [shortName] in the middle of a sentence. */
internal fun String.inSentence() = if (this == "Today" || this == "Yesterday" || this == "Tomorrow") lowercase() else this

private val HOUR = DateTimeFormatter.ofPattern("h a", Locale.US)
private val DAY = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
private val DAY_AND_YEAR = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)
