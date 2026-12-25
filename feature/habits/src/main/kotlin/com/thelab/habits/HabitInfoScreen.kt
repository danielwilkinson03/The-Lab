package com.thelab.habits

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thelab.core.Navigator
import com.thelab.core.data.AutoTick
import com.thelab.core.data.HabitGoal
import com.thelab.core.data.HabitNow
import com.thelab.core.data.PastChange
import com.thelab.core.data.ReminderMove
import com.thelab.core.data.WeekStart
import com.thelab.core.data.daysThrough
import com.thelab.core.data.habit
import com.thelab.core.data.habitReminders
import com.thelab.core.data.preferences
import com.thelab.core.data.saveHabit
import com.thelab.core.data.undoAutomatic
import com.thelab.core.data.weekStart
import com.thelab.core.isShown
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.format.TextStyle
import java.util.Locale

private class Loaded(val now: HabitNow?, val weekStartsOn: WeekStart, val remindAt: LocalTime?, val moves: List<ReminderMove>, val moved: PastChange?)

@Composable
internal fun HabitInfoScreen(key: HabitInfo, navigator: Navigator) {
    val today = rememberToday()
    val times = ReminderTimes.of(LocalContext.current)
    var refused by remember { mutableIntStateOf(0) }
    val saved = rememberSaved(key, today, refused) {
        Loaded(
            habit(key.habitId, today), preferences().weekStartsOn, habitReminders()[key.habitId],
            with(times) { suggestedMoves(today) }.filter { it.habitId == key.habitId }, movedReminder(key.habitId, today),
        )
    }
    val saver = rememberSaver()
    val now = saved.value?.now
    // The day whose amount is being typed.
    var typingFor by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    BackHandler(enabled = typingFor != null) { typingFor = null }
    LabScreen(
        title = now?.habit?.name ?: "Habit",
        onBack = { if (typingFor != null) typingFor = null else navigator.back() },
        bottom = typingFor?.let { day -> now?.goalOn(day)?.let { goal -> { TypeAmount(now, day, goal, saver, onClose = { typingFor = null }) } } },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (now == null) return@LabScreen
        val habit = now.habit
        SaveFailed(saver)
        LabCard(title = if (habit.paused) "Paused" else habit.scheduleText) {
            if (habit.timesAWeek != null && !habit.paused) LabHint("${now.doneThisWeek} of ${habit.timesAWeek} done this week")
            if (now.isOnHold && !habit.paused) LabHint("On hold until you're back. Nothing is missed until then.")
            habit.auto?.let { LabHint(it.explanation) }
            habit.goal?.let { LabHint("A day is done at ${it.withUnit(it.amount)}.") }
            saved.value!!.remindAt?.let {
                if (isShown(HabitsFeature.REMINDERS) && !habit.paused && !now.isOnHold) LabHint("Reminds you at ${it.text(LocalContext.current)} if it isn't done yet.")
            }
            if (now.needsTarget) Text("You have no ${if (habit.auto == AutoTick.PROTEIN) "protein" else "calorie"} target yet. Set one in the Food tab.")
        }
        if (isShown(HabitsFeature.REMINDERS) && !habit.paused) {
            ReminderMovesCard(saved.value!!.moves, saver, onRefused = { refused++ })
            saved.value!!.moved?.let { MovedReminderCard(it, saver) }
        }
        now.goalOn(today)?.let { if (!habit.paused) AmountCard(now, it, saver, onType = { typingFor = today }) }
        if (isShown(HabitsFeature.STRENGTH)) {
            LabCard(title = "Strength") {
                Text("${now.strength}%", style = MaterialTheme.typography.displaySmall)
                LabHint("Rises each time you do it, and falls a little when you miss a planned time. One miss never resets it.")
            }
        }
        HistoryCard(now, saved.value!!.weekStartsOn, saver, onType = { typingFor = it })
        LabSecondaryButton("Change habit", onClick = { navigator.open(EditHabit(habit.habitId)) })
        LabSecondaryButton(
            if (habit.paused) "Resume habit" else "Pause habit",
            onClick = { saver.save { saveHabit(habit.copy(effectiveFrom = LocalDate.now(), paused = !habit.paused)) } },
        )
        if (!habit.paused) LabHint("A paused habit leaves your daily list and keeps its history and strength.")
    }
}

/** Says that the reminder was moved and why, for as long as it can be put back. */
@Composable
private fun MovedReminderCard(change: PastChange, saver: Saver) {
    LabCard(title = "Your reminder moved") {
        Text(change.data.title)
        LabHint(change.data.why)
        LabSecondaryButton("Put it back", onClick = { saver.save { undoAutomatic(change.id, OffsetDateTime.now()) } }, Modifier.padding(top = 8.dp))
    }
}

/** Today's amount, with the same steps as in the list and a way to type it. */
@Composable
private fun AmountCard(now: HabitNow, goal: HabitGoal, saver: Saver, onType: () -> Unit) {
    val amount = now.amountOn(now.today)
    LabCard(title = "Today", actions = { if (now.hasSomethingToday) TakeOffButton(now, goal, saver) }) {
        Text(goal.progress(amount), style = MaterialTheme.typography.headlineSmall)
        LabBar(amount.toFloat() / goal.amount)
        LabSecondaryButton("Add ${goal.step}", onClick = { saver.add(now, goal.step) }, Modifier.padding(top = 8.dp))
        LabSecondaryButton("Type the amount", onType)
    }
}

/** For any day, so that one that was forgotten can still be filled in. */
@Composable
private fun TypeAmount(now: HabitNow, day: LocalDate, goal: HabitGoal, saver: Saver, onClose: () -> Unit) {
    val entry = rememberNumberEntry(now.amountOn(day).toBigDecimal(), maxDecimals = 0, maxDigits = 6, key = day)
    LabNumberField(if (day == now.today) "Today" else day.text(now.today), entry, selected = true, onSelect = {}, Modifier.fillMaxWidth(), goal.unit)
    // Nothing typed isn't zero, so it changes nothing.
    LabNumberPad(entry, "Save", step = goal.step.toBigDecimal(), onAction = {
        entry.value?.let { saver.setAmount(now, day, it.toInt()) }
        onClose()
    })
}

@Composable
private fun HistoryCard(now: HabitNow, weekStartsOn: WeekStart, saver: Saver, onType: (LocalDate) -> Unit) {
    var weeks by rememberSaveable { mutableIntStateOf(5) }
    val thisWeek = now.today.weekStart(weekStartsOn)
    LabCard(title = "History") {
        LabHint(
            when {
                now.habit.goal != null -> "Tap a day to type how much you did."
                now.habit.auto == null -> "Tap a day to tick it or take the tick away."
                else -> "These days tick themselves from what you log."
            },
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).clearAndSetSemantics {}) {
            for (day in thisWeek.daysThrough(thisWeek.plusDays(6))) {
                Box(Modifier.weight(1f), Alignment.Center) { LabHint(day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.US)) }
            }
        }
        for (back in weeks - 1 downTo 0) {
            val first = thisWeek.minusWeeks(back.toLong())
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                for (day in first.daysThrough(first.plusDays(6))) {
                    DayCell(day, isFirst = back == weeks - 1 && day == first, now, Modifier.weight(1f), onType = { onType(day) }) { saver.setDone(now, day, it) }
                }
            }
        }
        if (now.habit.goal != null) LabHint("A faded day has a part of its amount.", Modifier.padding(top = 4.dp))
        if (now.missed.isNotEmpty()) LabHint("An empty box is a planned day that was missed.", Modifier.padding(top = 4.dp))
        LabSecondaryButton("Show earlier weeks", onClick = { weeks += 8 }, Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun DayCell(day: LocalDate, isFirst: Boolean, now: HabitNow, modifier: Modifier, onType: () -> Unit, onChange: (Boolean) -> Unit) {
    if (day > now.today) return Box(modifier)
    val done = day in now.done
    val missed = day in now.missed
    val goal = now.goalOn(day)
    val partly = goal != null && !done && now.amountOn(day) > 0
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .height(48.dp)
            .then(if (!now.canChange(day)) Modifier else if (goal != null) Modifier.clickable(role = Role.Button, onClick = onType) else Modifier.toggleable(value = done, role = Role.Checkbox, onValueChange = onChange))
            .semantics(mergeDescendants = true) {
                contentDescription = if (day == now.today) "Today" else day.text(now.today)
                stateDescription = listOfNotNull(if (done) "Done" else if (missed) "Missed" else "Not done", goal?.progress(now.amountOn(day))).joinToString()
            },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().height(40.dp),
            shape = MaterialTheme.shapes.small,
            color = if (done) colors.primary else if (partly) colors.secondaryContainer else Color.Transparent,
            contentColor = if (done) colors.onPrimary else if (partly) colors.onSecondaryContainer else colors.onSurface,
            border = if (missed) BorderStroke(2.dp, colors.outlineVariant) else null,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    // The month shows where it changes, because the numbers start over there.
                    text = if (isFirst || day.dayOfMonth == 1) "${day.month.getDisplayName(TextStyle.SHORT, Locale.US)} ${day.dayOfMonth}" else "${day.dayOfMonth}",
                    modifier = Modifier.clearAndSetSemantics {},
                    style = if (day == now.today) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                    // Shrinks a month to fit at large text sizes.
                    autoSize = TextAutoSize.StepBased(8.sp, MaterialTheme.typography.bodyMedium.fontSize),
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
