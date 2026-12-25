package com.thelab.habits

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.NextStep
import com.thelab.core.NextSteps
import com.thelab.core.data.HabitNow
import com.thelab.core.data.USUAL_DAYS
import com.thelab.core.data.UsualTime
import com.thelab.core.data.habitReminders
import com.thelab.core.data.habitTimes
import com.thelab.core.data.habits
import com.thelab.core.data.usualTime
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.usuallyAround
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** Where to begin with a habit that has no reminder, until there are ticks to learn from. */
private val FIRST_GUESS: LocalTime = LocalTime.of(20, 0)

/** A habit that is late can still be done. */
private const val STILL_TO_DO = 0.25

private class HabitTimes(val habits: List<HabitNow>, val times: Map<String, Map<LocalDate, LocalTime>>, val reminders: Map<String, LocalTime>)

private class Done(val text: String, val undo: () -> Unit)

/** Today's habits that the owner still has to tick. */
@Composable
internal fun habitNextSteps(now: ZonedDateTime): NextSteps {
    val today = now.toLocalDate()
    val saver = rememberSaver()
    var last by remember { mutableStateOf<Done?>(null) }
    val saved = rememberSaved(today, now.zone) {
        HabitTimes(habits(today), habitTimes(today.minusDays(USUAL_DAYS), today.minusDays(1), now.zone), habitReminders())
    }
    val done = last
    val justDone: (@Composable () -> Unit)? = when {
        saver.failed -> ({ SaveFailed(saver) })
        done != null -> ({ DoneLine(done) { last = null } })
        else -> null
    }
    val all = saved.value ?: return NextSteps(if (saved.unreadable) emptyList() else null, justDone)
    val steps = all.habits.filter { it.isForToday && !it.isDoneToday && it.habit.auto == null }.map { habit ->
        val id = habit.habit.habitId
        // A missed day doesn't count against a habit: the ones that are often missed need the suggestion most.
        val times = all.times[id].orEmpty().filterKeys { it in habit.done }
        val time = usualTime(times, emptyList(), now, all.reminders[id] ?: FIRST_GUESS, STILL_TO_DO)!!
        habit.step(time) {
            val goal = habit.goalOn(today)
            if (goal == null) {
                saver.setDone(habit, today, true)
                last = Done("Checked off ${habit.habit.name}") { saver.setDone(habit, today, false) }
            } else {
                saver.add(habit, goal.step)
                last = Done("Added ${goal.step} to ${habit.habit.name}") { saver.add(habit, -goal.step) }
            }
        }
    }
    return NextSteps(steps, justDone)
}

private fun HabitNow.step(time: UsualTime, act: () -> Unit) = NextStep(
    id = "habit-${habit.habitId}",
    title = habit.name,
    details = listOfNotNull(progressToday, if (time.learned) time.at.usuallyAround() else null),
    action = goalOn(today)?.let { "Add ${it.step}" } ?: "Check off",
    fit = time.fit,
    at = time.at,
    act = act,
)

@Composable
private fun DoneLine(done: Done, onGone: () -> Unit) {
    LaunchedEffect(done) {
        delay(30_000)
        onGone()
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(done.text, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge)
        TextButton(onClick = {
            onGone()
            done.undo()
        }) { Text("Undo") }
    }
}
