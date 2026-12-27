package com.thelab.habits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.AutoTick
import com.thelab.core.data.Habit
import com.thelab.core.data.HabitGoal
import com.thelab.core.data.LabStore
import com.thelab.core.data.WeekStart
import com.thelab.core.data.habitReminders
import com.thelab.core.data.habits
import com.thelab.core.data.newId
import com.thelab.core.data.preferences
import com.thelab.core.data.saveHabit
import com.thelab.core.data.setHabitReminder
import com.thelab.core.isShown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.confirmLeaving
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

private enum class Plan(val label: String) {
    EVERY_DAY("Every day"), CERTAIN_DAYS("Certain days"), TIMES_A_WEEK("Times a week")
}

private class Existing(val habits: List<Habit>, val weekStartsOn: WeekStart, val remindAt: LocalTime?)

@Composable
internal fun EditHabitScreen(key: EditHabit, navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(key) { Existing(habits(today).map { it.habit }, preferences().weekStartsOn, key.habitId?.let { habitReminders()[it] }) }
    val existing = saved.value
    if (existing == null) LabScreen("Habit", onBack = navigator::back) { if (saved.unreadable) LabUnreadable() }
    else EditForm(key, existing, navigator)
}

@Composable
private fun EditForm(key: EditHabit, existing: Existing, navigator: Navigator) {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    // Made once, so that saving again after a failure can't add it twice.
    val id = rememberSaveable { key.habitId ?: newId() }
    val old = existing.habits.firstOrNull { it.habitId == id }
    var name by rememberSaveable { mutableStateOf(old?.name.orEmpty()) }
    var auto by rememberSaveable { mutableStateOf(old?.auto) }
    var plan by rememberSaveable {
        mutableStateOf(if (old?.timesAWeek != null) Plan.TIMES_A_WEEK else if (old != null && old.perWeek < 7) Plan.CERTAIN_DAYS else Plan.EVERY_DAY)
    }
    var days by rememberSaveable { mutableStateOf(ArrayList(old?.weekdays?.takeIf { it.size < 7 }.orEmpty())) }
    var times by rememberSaveable { mutableIntStateOf(old?.timesAWeek ?: 3) }
    var counts by rememberSaveable { mutableStateOf(old?.goal != null) }
    var amount by rememberSaveable { mutableStateOf(old?.goal?.amount?.toString().orEmpty()) }
    var unit by rememberSaveable { mutableStateOf(old?.goal?.unit.orEmpty()) }
    var step by rememberSaveable { mutableStateOf("${old?.goal?.step ?: 1}") }
    var remindAt by rememberSaveable { mutableStateOf(existing.remindAt) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    fun save() {
        val typed = name.trim()
        val counting = counts && auto == null
        val number = amount.toIntOrNull() ?: 0
        val each = step.toIntOrNull() ?: 0
        message = when {
            typed.isEmpty() -> "Type a name first."
            existing.habits.any { it.habitId != id && it.name.equals(typed, ignoreCase = true) } -> "There is already a habit with that name."
            plan == Plan.CERTAIN_DAYS && days.isEmpty() -> "Pick at least one day."
            counting && number == 0 -> "Type the amount for a day."
            counting && each == 0 -> "Type how much each tap adds."
            else -> null
        }
        if (message != null || saving) return
        saving = true
        val weekdays = when (plan) {
            Plan.EVERY_DAY -> DayOfWeek.entries.toList()
            Plan.CERTAIN_DAYS -> days.sorted()
            Plan.TIMES_A_WEEK -> null
        }
        val goal = if (counting) HabitGoal(number, unit.trim().ifEmpty { null }, each) else null
        val habit = Habit(LocalDate.now(), id, typed, weekdays, times.takeIf { weekdays == null }, auto, old?.paused ?: false, goal)
        scope.launch {
            try {
                store.edit {
                    saveHabit(habit)
                    setHabitReminder(id, remindAt)
                }
                navigator.close(key)
            } catch (_: Exception) {
                message = "That didn't save. Nothing was changed. Try again."
                saving = false
            }
        }
    }

    val filledIn = listOf(name, "$auto", "$plan", "$days", "$times", "$remindAt", "$counts", amount, unit, step)
    val atStart = rememberSaveable { ArrayList(filledIn) }
    val leave = confirmLeaving(changed = filledIn != atStart, onLeave = navigator::back)
    LabScreen(
        title = if (key.habitId == null) "New habit" else "Change habit",
        onBack = leave,
        bottom = {
            message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
            LabButton("Save", onClick = { save() }, enabled = !saving)
        },
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it
                message = null
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Name") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            singleLine = true,
        )
        LabCard(title = "How often", icon = LabIcons.calendar) {
            LabChips(Plan.entries, setOf(plan), { it.label }, {
                plan = it
                message = null
            })
            when (plan) {
                Plan.EVERY_DAY -> Unit
                Plan.CERTAIN_DAYS -> LabChips(List(7) { existing.weekStartsOn.day.plus(it.toLong()) }, days, { it.shortName }, {
                    days = ArrayList(if (it in days) days - it else days + it)
                    message = null
                })
                Plan.TIMES_A_WEEK -> {
                    LabChips((1..6).toList(), setOf(times), { "$it" }, { times = it })
                    LabHint("On any days you like.")
                }
            }
        }
        LabCard(title = "Who ticks it", icon = LabIcons.check) {
            LabChips(listOf(null) + AutoTick.entries, setOf(auto), { it?.label ?: "I do" }, {
                // The suggested name follows the choice until the owner types one.
                if (name.isBlank() || AutoTick.entries.any { rule -> rule.habitName == name }) name = it?.habitName.orEmpty()
                auto = it
                message = null
            })
            LabHint(auto?.explanation ?: "You tick it with one tap, here or on the Today screen.")
        }
        if (auto == null && (isShown(HabitsFeature.AMOUNTS) || old?.goal != null)) {
            LabCard(title = "What makes a day done", icon = LabIcons.goal) {
                LabChips(listOf(false, true), setOf(counts), { if (it) "An amount" else "One tick" }, {
                    counts = it
                    message = null
                })
                if (counts) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberInput("Amount a day", amount, Modifier.weight(1f)) {
                            amount = it
                            message = null
                        }
                        OutlinedTextField(
                            value = unit,
                            onValueChange = { unit = it.take(MOST_UNIT) },
                            modifier = Modifier.weight(1f),
                            label = { Text("Unit") },
                            placeholder = { Text("glasses") },
                            singleLine = true,
                        )
                    }
                    NumberInput("Each tap adds", step, Modifier.fillMaxWidth()) {
                        step = it
                        message = null
                    }
                }
                LabHint(if (counts) "Such as 8 glasses with 1 for each tap, or 20 minutes with 5." else "For a habit that is either done or not.")
            }
        }
        ReminderCard(remindAt) { remindAt = it }
        if (old != null) LabHint("A change counts from today. Past days stay as they were.")
    }
}

private const val MOST_UNIT = 20

/** A whole number of up to five digits, which is as much as a goal can have. */
@Composable
private fun NumberInput(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) = OutlinedTextField(
    value = value,
    onValueChange = { typed -> onChange(typed.filter { it in '0'..'9' }.take(5)) },
    modifier = modifier,
    label = { Text(label) },
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    singleLine = true,
)
