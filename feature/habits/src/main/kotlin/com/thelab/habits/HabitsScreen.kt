package com.thelab.habits

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.thelab.core.Navigator
import com.thelab.core.data.HabitNow
import com.thelab.core.data.habitReminders
import com.thelab.core.data.habits
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday

private class Listed(val habits: List<HabitNow>, val withReminder: Set<String>)

@Composable
internal fun HabitsScreen(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { Listed(habits(today), habitReminders().keys) }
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
        bottom = if (habits?.isEmpty() == true) ({ LabButton("Add a habit", new) }) else null,
    ) {
        if (saved.unreadable) LabUnreadable()
        if (habits == null) return@LabScreen
        if (habits.isEmpty()) {
            LabCard(title = "No habits yet") {
                LabHint("A habit can be for every day, certain days or a number of times a week. Some tick themselves, such as hitting your protein target.")
            }
            return@LabScreen
        }
        SaveFailed(saver)
        val (paused, active) = habits.partition { it.habit.paused }
        if (isShown(HabitsFeature.REMINDERS) && active.any { it.habit.habitId in saved.value!!.withReminder }) RemindersBlockedCard()
        val (forToday, others) = active.partition { it.isForToday }
        LabCard(title = "Today") {
            if (forToday.isEmpty()) LabHint(if (active.isEmpty()) "All your habits are paused." else "Nothing is planned for today.")
            Rows(forToday, saver, navigator)
        }
        if (others.isNotEmpty()) {
            LabCard(title = "Not needed today") { Rows(others, saver, navigator) }
        }
        if (paused.isNotEmpty()) {
            var open by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { open = !open }) { Text(if (open) "Hide paused habits" else "Show paused habits (${paused.size})") }
            if (open) {
                for (habit in paused) {
                    LabCard(title = habit.habit.name, onClick = { navigator.open(HabitInfo(habit.habit.habitId)) }) { LabHint(habit.summary(withStrength = false)) }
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
    val saved = rememberSaved(today) { habits(today) }
    val saver = rememberSaver()
    LabCard(title = HabitsFeature.label, icon = R.drawable.ic_habits, onClick = { navigator.open(HabitsHome) }) {
        if (saved.unreadable) LabUnreadable()
        val habits = saved.value ?: return@LabCard
        val forToday = habits.filter { it.isForToday }
        when {
            habits.isEmpty() -> LabHint("No habits yet. Tap to add one.")
            forToday.isEmpty() -> LabHint("Nothing is planned for today.")
            else -> Text(forToday.doneText(), style = MaterialTheme.typography.titleLarge)
        }
        SaveFailed(saver)
        for (habit in forToday) HabitRow(habit, habit.summary(withStrength = false), saver) { navigator.open(HabitInfo(habit.habit.habitId)) }
    }
}
