package com.thelab.habits

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.AutoTick
import com.thelab.core.data.HabitGoal
import com.thelab.core.data.HabitNow
import com.thelab.core.data.PastChange
import com.thelab.core.data.ReminderMove
import com.thelab.core.data.WeekStart
import com.thelab.core.data.habit
import com.thelab.core.data.habitReminders
import com.thelab.core.data.preferences
import com.thelab.core.data.saveHabit
import com.thelab.core.data.undoAutomatic
import com.thelab.core.isShown
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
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
        LabCard(title = if (habit.paused) "Paused" else habit.scheduleText, icon = LabIcons.calendar) {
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
            LabCard(title = "Strength", icon = LabIcons.strength) {
                Text("${now.strength}%", style = MaterialTheme.typography.displaySmall)
                LabHint("Rises each time you do it, and falls a little when you miss a planned time. One miss never resets it.")
            }
        }
        HabitCalendarCard("History", now, saved.value!!.weekStartsOn, saver, onType = { typingFor = it })
        LabSecondaryButton("Change habit", onClick = { navigator.open(EditHabit(habit.habitId)) }, icon = LabIcons.edit)
        LabSecondaryButton(
            if (habit.paused) "Resume habit" else "Pause habit",
            onClick = { saver.save { saveHabit(habit.copy(effectiveFrom = LocalDate.now(), paused = !habit.paused)) } },
            icon = LabIcons.hold,
        )
        if (!habit.paused) LabHint("A paused habit leaves your daily list and keeps its history and strength.")
    }
}

/** Says that the reminder was moved and why, for as long as it can be put back. */
@Composable
private fun MovedReminderCard(change: PastChange, saver: Saver) {
    LabCard(title = "Your reminder moved", icon = LabIcons.reminder) {
        Text(change.data.title)
        LabHint(change.data.why)
        LabSecondaryButton("Put it back", onClick = { saver.save { undoAutomatic(change.id, OffsetDateTime.now()) } }, Modifier.padding(top = 8.dp))
    }
}

/** Today's amount, with the same steps as in the list and a way to type it. */
@Composable
private fun AmountCard(now: HabitNow, goal: HabitGoal, saver: Saver, onType: () -> Unit) {
    val amount = now.amountOn(now.today)
    LabCard(title = "Today", icon = LabIcons.checklist, actions = { if (now.hasSomethingToday) TakeOffButton(now, goal, saver) }) {
        Text(goal.progress(amount), style = MaterialTheme.typography.headlineSmall)
        LabBar(amount.toFloat() / goal.amount)
        LabSecondaryButton("Add ${goal.step}", onClick = { saver.add(now, goal.step) }, Modifier.padding(top = 8.dp))
        LabSecondaryButton("Type the amount", onType)
    }
}

/** For any day, so that one that was forgotten can still be filled in. */
@Composable
internal fun TypeAmount(now: HabitNow, day: LocalDate, goal: HabitGoal, saver: Saver, onClose: () -> Unit) {
    val entry = rememberNumberEntry(now.amountOn(day).toBigDecimal(), maxDecimals = 0, maxDigits = 6, key = day)
    LabNumberField(if (day == now.today) "Today" else day.text(now.today), entry, selected = true, onSelect = {}, Modifier.fillMaxWidth(), goal.unit)
    // Nothing typed isn't zero, so it changes nothing.
    LabNumberPad(entry, "Save", step = goal.step.toBigDecimal(), onAction = {
        entry.value?.let { saver.setAmount(now, day, it.toInt()) }
        onClose()
    })
}
