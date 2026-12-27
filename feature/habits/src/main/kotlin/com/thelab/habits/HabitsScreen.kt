package com.thelab.habits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.thelab.core.data.HabitNow
import com.thelab.core.data.ReminderMove
import com.thelab.core.data.habitReminders
import com.thelab.core.data.habits
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.comesIn
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday

private class Listed(val habits: List<HabitNow>, val withReminder: Set<String>, val moves: List<ReminderMove>)

@Composable
internal fun HabitsScreen(navigator: Navigator) {
    val today = rememberToday()
    val times = ReminderTimes.of(LocalContext.current)
    var refused by remember { mutableIntStateOf(0) }
    val saved = rememberSaved(today, refused) { Listed(habits(today), habitReminders().keys, with(times) { suggestedMoves(today) }) }
    val saver = rememberSaver()
    val habits = saved.value?.habits
    val withStrength = isShown(HabitsFeature.STRENGTH)
    val new = { navigator.open(EditHabit()) }
    LabScreen(
        title = HabitsFeature.label,
        actions = {
            AskClaudeButton(habits?.let { askAbout(it, today, withStrength) })
            if (!habits.isNullOrEmpty()) LabIconButton(R.drawable.ic_add, "New habit", new)
        },
        bottom = if (habits?.isEmpty() == true) ({ LabButton("Add a habit", new, icon = LabIcons.add) }) else null,
    ) {
        if (saved.unreadable) LabUnreadable()
        if (habits == null) return@LabScreen
        if (habits.isEmpty()) {
            LabCard(title = "No habits yet", icon = LabIcons.checklist) {
                LabHint("A habit can be for every day, certain days or a number of times a week. Some tick themselves, such as hitting your protein target.")
            }
            if (isShown(HabitsFeature.CALENDARS)) CalendarsCard(navigator)
            return@LabScreen
        }
        SaveFailed(saver)
        val (paused, active) = habits.partition { it.habit.paused }
        if (isShown(HabitsFeature.REMINDERS) && active.any { it.habit.habitId in saved.value!!.withReminder }) RemindersBlockedCard()
        val (forToday, others) = active.partition { it.isForToday }
        LabCard(title = "Today", icon = LabIcons.checklist) {
            if (forToday.isEmpty()) LabHint(if (active.isEmpty()) "All your habits are paused." else active.nothingToday)
            Rows(forToday, saver, navigator)
        }
        if (isShown(HabitsFeature.REMINDERS)) ReminderMovesCard(saved.value!!.moves, saver, onRefused = { refused++ })
        if (others.isNotEmpty()) {
            LabCard(title = "Not needed today", icon = LabIcons.later) { Rows(others, saver, navigator) }
        }
        if (isShown(HabitsFeature.CALENDARS)) CalendarsCard(navigator)
        if (paused.isNotEmpty()) {
            var open by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { open = !open }) { Text(if (open) "Hide paused habits" else "Show paused habits (${paused.size})") }
            if (open) {
                Column(Modifier.comesIn(), Arrangement.spacedBy(12.dp)) {
                    for (habit in paused) {
                        LabCard(title = habit.habit.name, onClick = { navigator.open(HabitInfo(habit.habit.habitId)) }) { LabHint(habit.summary(withStrength = false)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Rows(habits: List<HabitNow>, saver: Saver, navigator: Navigator) {
    val withStrength = isShown(HabitsFeature.STRENGTH)
    for (habit in habits) HabitRow(habit, habit.summary(withStrength), saver) { navigator.open(HabitInfo(habit.habit.habitId)) }
}

/** Today's habits, each with its tick, so that checking one off takes one tap from opening the app. */
@Composable
internal fun HabitsTodayCard(navigator: Navigator) {
    val today = rememberToday()
    val times = ReminderTimes.of(LocalContext.current)
    val saved = rememberSaved(today) { habits(today) to with(times) { suggestedMoves(today) }.size }
    val saver = rememberSaver()
    LabCard(title = HabitsFeature.label, icon = R.drawable.ic_habits, onClick = { navigator.open(HabitsHome) }, wide = true) {
        if (saved.unreadable) LabUnreadable()
        val (habits, moves) = saved.value ?: return@LabCard
        val forToday = habits.filter { it.isForToday }
        when {
            habits.isEmpty() -> LabHint("No habits yet. Tap to add one.")
            forToday.isEmpty() -> LabHint(habits.nothingToday)
            else -> Text(forToday.doneText(), style = MaterialTheme.typography.titleLarge)
        }
        SaveFailed(saver)
        for (habit in forToday) HabitRow(habit, habit.summary(withStrength = false), saver) { navigator.open(HabitInfo(habit.habit.habitId)) }
        if (moves > 0 && isShown(HabitsFeature.REMINDERS)) LabHint(if (moves == 1) "A reminder could come at a better time. Tap to see." else "$moves reminders could come at better times. Tap to see.")
    }
}
