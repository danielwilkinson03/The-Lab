package com.thelab.food.log

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.FeaturePart
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Record
import com.thelab.core.isShown
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.rememberNewRows
import com.thelab.food.AddFood
import com.thelab.food.ChangeEntry
import com.thelab.food.R
import com.thelab.food.plan.PLAN_PART
import com.thelab.food.plan.PlannedMeal
import com.thelab.food.plan.PlannedMealCard
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/* The day as a line from morning to night: what was eaten and planned at its hour, and the empty hours between to add food at. */

val EMPTY_HOURS_PART = FeaturePart("food.empty_hours", "Empty hours", "Show every hour in the food timeline, to add food at with one tap")

/** One hour of the timeline. [start] is on the next date for food after midnight that counts toward this day. */
internal data class TimelineHour(val start: LocalDateTime, val eaten: List<Record<FoodEntry>>, val planned: List<PlannedMeal>) {
    val isEmpty get() = eaten.isEmpty() && planned.isEmpty()
}

/**
 * The hours to show for [day], in order. With [emptyHours] that is every hour from [FIRST_HOUR] to [LAST_HOUR], and further
 * when there is food or [now] falls outside those. After midnight, only hours with food are shown.
 */
internal fun timeline(day: LocalDate, eaten: List<Record<FoodEntry>>, planned: List<PlannedMeal>, now: LocalDateTime, emptyHours: Boolean): List<TimelineHour> {
    val eatenAt = eaten.sortedBy { it.data.at.toLocalDateTime() }.groupBy { it.data.hourStart }
    val plannedAt = planned.groupBy { it.foods.first().data.hourStart }
    val withFood = eatenAt.keys + plannedAt.keys
    val empty = if (!emptyHours) emptyList() else {
        val hours = (withFood + now).filter { it.toLocalDate() == day }.map { it.hour } + FIRST_HOUR + LAST_HOUR
        (hours.min()..hours.max()).map { day.atTime(it, 0) }
    }
    return (withFood + empty).sorted().map { TimelineHour(it, eatenAt[it].orEmpty(), plannedAt[it].orEmpty()) }
}

private val FoodEntry.hourStart: LocalDateTime get() = at.toLocalDateTime().truncatedTo(ChronoUnit.HOURS)

/** Foods picked in the timeline, to move, copy or delete together. */
internal class PickedFoods(val records: List<Record<FoodEntry>>, private val change: (List<String>) -> Unit) {
    private val ids = records.map { it.id }
    val isPicking get() = ids.isNotEmpty()

    operator fun contains(id: String) = id in ids

    fun toggle(id: String) = change(if (id in ids) ids - id else ids + id)

    /** Picks all of [others], or none of them when all are picked already. */
    fun toggleAll(others: List<String>) = change(if (ids.containsAll(others)) ids - others.toSet() else (ids + others).distinct())

    fun clear() = change(emptyList())
}

/** Starts again with nothing picked on another [day]. Food that is gone from the log is no longer picked. */
@Composable
internal fun rememberPickedFoods(day: LocalDate, entries: List<Record<FoodEntry>>): PickedFoods {
    var ids by rememberSaveable(day.toString()) { mutableStateOf(arrayListOf<String>()) }
    val picked = PickedFoods(entries.filter { it.id in ids }) { ids = ArrayList(it) }
    BackHandler(enabled = picked.isPicking, onBack = picked::clear)
    return picked
}

@Composable
internal fun Timeline(shown: DayLog, day: LocalDate, today: LocalDate, picked: PickedFoods, navigator: Navigator) {
    val now = rememberNow().toLocalDateTime()
    val visibility = LocalFeatureVisibility.current
    val emptyHours = isShown(EMPTY_HOURS_PART)
    val newRow = rememberNewRows(shown.entries.map { it.id })
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Timeline", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = { visibility.setShown(EMPTY_HOURS_PART.id, !emptyHours) }) { Text(if (emptyHours) "Hide empty hours" else "Show empty hours") }
        }
        for (hour in timeline(day, shown.entries, shown.planned, now, emptyHours)) key(hour.start.toString()) {
            HourRow(hour, day, today, isNow = hour.start == now.truncatedTo(ChronoUnit.HOURS), picked, newRow, navigator)
        }
        if (shown.entries.isNotEmpty() && !picked.isPicking) LabHint("Hold a food to pick it, then move, copy or delete several at once.", Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun HourRow(hour: TimelineHour, day: LocalDate, today: LocalDate, isNow: Boolean, picked: PickedFoods, newRow: @Composable (String) -> Modifier, navigator: Navigator) {
    val log = rememberFoodLog()
    val clock = LocalNow.current
    val name = hourName(hour.start.hour)
    val afterMidnight = hour.start.toLocalDate() > day
    // Later today hasn't been eaten yet, so it goes into the plan, as on the days ahead.
    val plans = isShown(PLAN_PART) && (day > today || (day == today && hour.start > rememberNow().toLocalDateTime()))
    fun add() = navigator.open(AddFood(Slot(day.takeIf { it != today }, hour.start.hour.takeUnless { isNow && day == today }, plan = plans)))
    fun moveHere() = log.move(picked.records, hour.start.hour, clock(), then = picked::clear)
    val action = if (picked.isPicking) "Move to $name" else "${if (plans) "Plan" else "Add"} food at $name"
    val icon = if (picked.isPicking) R.drawable.ic_move_here else R.drawable.ic_add
    val act = if (picked.isPicking) ::moveHere else ::add

    val line = MaterialTheme.colorScheme.outline
    val dot = MaterialTheme.colorScheme.primary
    val paper = MaterialTheme.colorScheme.background
    val labelWidth = LABEL_WIDTH * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    Row(
        Modifier.fillMaxWidth().drawBehind {
            val x = (labelWidth + RAIL_WIDTH / 2).toPx()
            val center = Offset(x, (ROW_HEIGHT / 2).toPx())
            drawLine(line, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            val half = (if (hour.isEmpty && !isNow) 3.dp else 6.dp).toPx()
            // Only what was eaten is solid, and the hour it is now. A plan is an open square.
            val corner = center - Offset(half, half)
            val square = Size(2 * half, 2 * half)
            drawRect(if (isNow || hour.eaten.isNotEmpty()) dot else paper, corner, square)
            drawRect(line, corner, square, style = Stroke(1.dp.toPx()))
        },
    ) {
        HourLabel(name, isNow, afterMidnight, Modifier.width(labelWidth), onPick = hour.eaten.takeIf { it.isNotEmpty() && picked.isPicking }?.let { { picked.toggleAll(it.map { it.id }) } })
        Box(Modifier.width(RAIL_WIDTH))
        if (hour.isEmpty) {
            Row(
                Modifier.weight(1f).heightIn(min = ROW_HEIGHT).clickable(role = Role.Button, onClick = act).padding(end = 12.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isNow) LabHint("Now", Modifier.weight(1f))
                Icon(painterResource(icon), contentDescription = action, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Column(Modifier.weight(1f).padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hour.eaten.isNotEmpty()) EatenCard(hour, name, day, today, picked, newRow, navigator) {
                    if (!afterMidnight) LabIconButton(icon, action, act)
                }
                hour.planned.forEach { PlannedMealCard(it, navigator) }
            }
        }
    }
}

/** The hour beside its food. While picking, a tap on it picks everything eaten then. */
@Composable
private fun HourLabel(name: String, isNow: Boolean, afterMidnight: Boolean, modifier: Modifier, onPick: (() -> Unit)?) {
    Column(
        modifier.heightIn(min = ROW_HEIGHT).then(if (onPick == null) Modifier else Modifier.clickable(onClickLabel = "Pick all food at $name", onClick = onPick)),
        verticalArrangement = Arrangement.Center,
    ) {
        val color = if (isNow) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        Text(name, color = color, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        if (afterMidnight) LabHint("next day")
    }
}

/** What was eaten in one hour. [add] is the button that adds to it, or moves the picked food here. */
@Composable
private fun EatenCard(
    hour: TimelineHour, name: String, day: LocalDate, today: LocalDate, picked: PickedFoods, newRow: @Composable (String) -> Modifier, navigator: Navigator,
    add: @Composable () -> Unit,
) {
    val log = rememberFoodLog()
    val now = LocalNow.current
    val entries = hour.eaten.map { it.data }
    val total = entries.map { it.nutrients }.total()
    LabCard(
        title = total.kcalText(),
        actions = {
            if (!picked.isPicking) {
                LabIconButton(R.drawable.ic_copy, if (day == today) "Log $name again now" else "Copy $name to today") { log.logAgain(entries, day, today, now()) }
            }
            add()
        },
    ) {
        if (entries.size > 1) LabHint(total.macroText())
        hour.eaten.forEach { record ->
            EntryRow(
                record.data,
                modifier = newRow(record.id),
                onClick = { if (picked.isPicking) picked.toggle(record.id) else navigator.open(ChangeEntry(record.id)) },
                onHold = { picked.toggle(record.id) },
                isPicked = if (picked.isPicking) record.id in picked else null,
            ) {
                // The total of an imported day wasn't eaten at any one time.
                if (record.data.name != WHOLE_DAY_NAME) LabHint(record.data.at.format(CLOCK))
            }
        }
    }
}

/** What to do with the picked foods. Takes the place of the page's main button. */
@Composable
internal fun PickedBar(picked: PickedFoods, day: LocalDate, today: LocalDate) {
    val log = rememberFoodLog()
    val now = LocalNow.current
    val count = picked.records.size
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$count ${if (count == 1) "food" else "foods"} picked", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = picked::clear) { Text("Cancel") }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Choice("Move the picked foods", "Move to", (0..23).map { hour -> hourName(hour) to { log.move(picked.records, hour, now(), then = picked::clear) } })
        PickedButton(if (day == today) "Log again now" else "Copy to today") { log.logAgain(picked.records.map { it.data }, day, today, now()) { picked.clear() } }
        PickedButton("Delete") { log.delete(picked.records) { picked.clear() } }
    }
}

@Composable
private fun PickedButton(text: String, onClick: () -> Unit) {
    FilledTonalButton(onClick, Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.small) { Text(text) }
}

private const val FIRST_HOUR = 6
private const val LAST_HOUR = 22

/** Wide enough for "12 PM". */
private val LABEL_WIDTH = 48.dp
private val RAIL_WIDTH = 24.dp
private val ROW_HEIGHT = 48.dp

/** The hour beside it already says AM or PM. */
private val CLOCK = DateTimeFormatter.ofPattern("h:mm", Locale.US)
