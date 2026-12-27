package com.thelab.habits

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.thelab.core.data.Editor
import com.thelab.core.data.HabitGoal
import com.thelab.core.data.HabitNow
import com.thelab.core.data.LabStore
import com.thelab.core.data.addToHabit
import com.thelab.core.data.setHabitAmount
import com.thelab.core.data.setHabitDone
import com.thelab.core.ui.LabChangingIcon
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabMotion
import com.thelab.core.ui.changing
import com.thelab.core.ui.popsWhen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Saves small changes for a screen, and remembers when one failed. */
@Stable
internal class Saver(private val store: LabStore, private val scope: CoroutineScope) {
    var failed by mutableStateOf(false)
        private set

    /** Starts at once, so that a tap is saved even if the screen closes right after it. */
    fun save(change: Editor.() -> Unit) {
        failed = false
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                store.edit(change)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            }
        }
    }

    fun setDone(habit: HabitNow, day: LocalDate, done: Boolean) = save { setHabitDone(habit.habit.habitId, day, done) }

    fun add(habit: HabitNow, by: Int) = save { addToHabit(habit.habit.habitId, habit.today, by) }

    fun setAmount(habit: HabitNow, day: LocalDate, amount: Int) = save { setHabitAmount(habit.habit.habitId, day, amount) }
}

@Composable
internal fun rememberSaver(): Saver {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    return remember(store, scope) { Saver(store, scope) }
}

@Composable
internal fun SaveFailed(saver: Saver) {
    if (saver.failed) {
        Text(
            "That didn't save. Nothing was changed. Try again.",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/**
 * A habit with today's tick in front. Tapping the tick checks it off, or adds to a habit with a goal. Tapping the name
 * opens it.
 */
@Composable
internal fun HabitRow(now: HabitNow, summary: String, saver: Saver, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val goal = now.goalOn(now.today)
        if (goal == null) TickButton(now, onChange = { saver.setDone(now, now.today, it) })
        else CountButton(now, goal, onAdd = { saver.add(now, goal.step) })
        Column(Modifier.weight(1f).heightIn(min = 56.dp).clickable(onClick = onOpen).padding(start = 8.dp, top = 6.dp, bottom = 6.dp), verticalArrangement = Arrangement.Center) {
            Text(now.habit.name, style = MaterialTheme.typography.bodyLarge)
            LabHint(summary)
        }
        if (goal != null && now.hasSomethingToday) TakeOffButton(now, goal, saver)
    }
}

/** Also after a tick from before the habit had a goal, so that it can be taken away. */
internal val HabitNow.hasSomethingToday: Boolean get() = isDoneToday || amountOn(today) > 0

@Composable
internal fun TakeOffButton(now: HabitNow, goal: HabitGoal, saver: Saver) =
    LabIconButton(R.drawable.ic_minus, "Take ${goal.step} off ${now.habit.name}") { saver.add(now, -goal.step) }

/** Each tap adds one step, also past the goal. The ring fills up on the way there. */
@Composable
private fun CountButton(now: HabitNow, goal: HabitGoal, onAdd: () -> Unit) {
    val done = now.isDoneToday
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onAdd)
            .semantics {
                contentDescription = "Add ${goal.step} to ${now.habit.name}"
                stateDescription = listOfNotNull(now.progressToday, if (done) "done" else null).joinToString()
            },
        contentAlignment = Alignment.Center,
    ) {
        val colors = MaterialTheme.colorScheme
        Surface(
            modifier = Modifier.popsWhen(done).size(40.dp),
            shape = CircleShape,
            color = changing(if (done) colors.primary else colors.surfaceContainerLow),
            contentColor = if (done) colors.onPrimary else colors.primary,
        ) {
            LabChangingIcon(if (done) R.drawable.ic_check else R.drawable.ic_add, Modifier.padding(8.dp))
        }
        val progress = animateFloatAsState(now.amountOn(now.today).toFloat() / goal.amount, tween(LabMotion.MOVE_MILLIS), label = "progress")
        if (!done) {
            CircularProgressIndicator(
                progress = { progress.value },
                modifier = Modifier.size(40.dp).clearAndSetSemantics {},
                strokeWidth = 3.dp,
                trackColor = colors.outlineVariant,
                gapSize = 0.dp,
            )
        }
    }
}

@Composable
private fun TickButton(now: HabitNow, onChange: (Boolean) -> Unit) {
    val done = now.isDoneToday
    val byItself = now.habit.auto != null
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(MaterialTheme.shapes.small)
            .then(if (byItself) Modifier else Modifier.toggleable(value = done, role = Role.Checkbox, onValueChange = onChange))
            .semantics {
                contentDescription = now.habit.name
                if (byItself) stateDescription = if (done) "Done" else "Not done yet, ticks itself"
            },
        contentAlignment = Alignment.Center,
    ) {
        val colors = MaterialTheme.colorScheme
        Surface(
            modifier = Modifier.popsWhen(done).size(if (byItself) 28.dp else 40.dp),
            shape = MaterialTheme.shapes.small,
            color = changing(if (done) colors.primary else colors.surfaceContainerLow),
            contentColor = colors.onPrimary,
            // Stays while the color changes, or the box would be gone for a moment.
            border = BorderStroke(2.dp, changing(if (done) colors.primary else if (byItself) colors.outlineVariant else colors.outline)),
        ) {
            if (done) Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.padding(if (byItself) 4.dp else 8.dp))
        }
    }
}
