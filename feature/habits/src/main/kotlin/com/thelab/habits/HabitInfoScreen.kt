package com.thelab.habits

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.thelab.core.data.HabitNow
import com.thelab.core.data.WeekStart
import com.thelab.core.data.daysThrough
import com.thelab.core.data.habit
import com.thelab.core.data.habitReminders
import com.thelab.core.data.preferences
import com.thelab.core.data.saveHabit
import com.thelab.core.data.weekStart
import com.thelab.core.isShown
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale

private class Loaded(val now: HabitNow?, val weekStartsOn: WeekStart, val remindAt: LocalTime?)

@Composable
internal fun HabitInfoScreen(key: HabitInfo, navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(key, today) { Loaded(habit(key.habitId, today), preferences().weekStartsOn, habitReminders()[key.habitId]) }
    val saver = rememberSaver()
    val now = saved.value?.now
    LabScreen(title = now?.habit?.name ?: "Habit", onBack = navigator::back) {
        if (saved.unreadable) LabUnreadable()
        if (now == null) return@LabScreen
        val habit = now.habit
        SaveFailed(saver)
        LabCard(title = if (habit.paused) "Paused" else habit.scheduleText) {
            if (habit.timesAWeek != null && !habit.paused) LabHint("${now.doneThisWeek} of ${habit.timesAWeek} done this week")
            habit.auto?.let { LabHint(it.explanation) }
            saved.value!!.remindAt?.let {
                if (isShown(HabitsFeature.REMINDERS) && !habit.paused) LabHint("Reminds you at ${it.text(LocalContext.current)} if it isn't done yet.")
            }
            if (now.needsTarget) Text("You have no ${if (habit.auto == AutoTick.PROTEIN) "protein" else "calorie"} target yet. Set one in the Food tab.")
        }
        if (isShown(HabitsFeature.STRENGTH)) {
            LabCard(title = "Strength") {
                Text("${now.strength}%", style = MaterialTheme.typography.displaySmall)
                LabHint("Rises each time you do it, and falls a little when you miss a planned time. One miss never resets it.")
            }
        }
        HistoryCard(now, saved.value!!.weekStartsOn, saver)
        LabSecondaryButton("Change habit", onClick = { navigator.open(EditHabit(habit.habitId)) })
        LabSecondaryButton(
            if (habit.paused) "Resume habit" else "Pause habit",
            onClick = { saver.save { saveHabit(habit.copy(effectiveFrom = LocalDate.now(), paused = !habit.paused)) } },
        )
        if (!habit.paused) LabHint("A paused habit leaves your daily list and keeps its history and strength.")
    }
}

@Composable
private fun HistoryCard(now: HabitNow, weekStartsOn: WeekStart, saver: Saver) {
    var weeks by rememberSaveable { mutableIntStateOf(5) }
    val thisWeek = now.today.weekStart(weekStartsOn)
    LabCard(title = "History") {
        LabHint(if (now.habit.auto == null) "Tap a day to tick it or take the tick away." else "These days tick themselves from what you log.")
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).clearAndSetSemantics {}) {
            for (day in thisWeek.daysThrough(thisWeek.plusDays(6))) {
                Box(Modifier.weight(1f), Alignment.Center) { LabHint(day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.US)) }
            }
        }
        for (back in weeks - 1 downTo 0) {
            val first = thisWeek.minusWeeks(back.toLong())
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                for (day in first.daysThrough(first.plusDays(6))) {
                    DayCell(day, isFirst = back == weeks - 1 && day == first, now, Modifier.weight(1f)) { saver.setDone(now, day, it) }
                }
            }
        }
        if (now.missed.isNotEmpty()) LabHint("A ring is a planned day that was missed.", Modifier.padding(top = 4.dp))
        LabSecondaryButton("Show earlier weeks", onClick = { weeks += 8 }, Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun DayCell(day: LocalDate, isFirst: Boolean, now: HabitNow, modifier: Modifier, onChange: (Boolean) -> Unit) {
    if (day > now.today) return Box(modifier)
    val done = day in now.done
    val missed = day in now.missed
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .height(48.dp)
            .then(if (!now.canChange(day)) Modifier else Modifier.toggleable(value = done, role = Role.Checkbox, onValueChange = onChange))
            .semantics(mergeDescendants = true) {
                contentDescription = if (day == now.today) "Today" else day.text(now.today)
                stateDescription = if (done) "Done" else if (missed) "Missed" else "Not done"
            },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().height(40.dp),
            shape = CircleShape,
            color = if (done) colors.primary else Color.Transparent,
            contentColor = if (done) colors.onPrimary else colors.onSurface,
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
