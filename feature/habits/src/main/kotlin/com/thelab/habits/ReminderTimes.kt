package com.thelab.habits

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.thelab.core.FeatureVisibility
import com.thelab.core.OnePerApp
import com.thelab.core.data.AutoMode
import com.thelab.core.data.AutoTick
import com.thelab.core.data.Editor
import com.thelab.core.data.LabStore
import com.thelab.core.data.PastChange
import com.thelab.core.data.REMINDER_TIMES
import com.thelab.core.data.Reader
import com.thelab.core.data.ReminderMove
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.doItself
import com.thelab.core.data.doWhenAsked
import com.thelab.core.data.modeOf
import com.thelab.core.data.reminderMoves
import com.thelab.core.data.setHabitReminder
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Moves reminders toward the time a habit is really done, or offers to. `HabitTimes.kt` in core works out the times. */
internal class ReminderTimes private constructor(private val app: Context) {
    /** Only what this phone needs to remember: its time zone, and the suggestions the owner turned down. */
    private val saved = app.getSharedPreferences("reminder_times", Context.MODE_PRIVATE)

    /** What to offer. Empty unless the owner wants to be asked. */
    fun Reader.suggestedMoves(today: LocalDate): List<ReminderMove> =
        if (modeOf(REMINDER_TIMES) == AutoMode.ASK) moves(today, ZoneId.systemDefault()) else emptyList()

    /** Saves [move] after a yes, unless something changed since it was offered. */
    fun Editor.accept(move: ReminderMove, now: OffsetDateTime) {
        val still = moves(now.toLocalDate(), ZoneId.systemDefault()).firstOrNull { it.habitId == move.habitId && it.from == move.from && it.to == move.to } ?: return
        doWhenAsked(REMINDER_TIMES, still.title(app), still.why(app), now) { setHabitReminder(still.habitId, still.to) }
    }

    /** Leaves this habit's reminder alone for a while. */
    fun refuse(move: ReminderMove, today: LocalDate) = saved.edit().putLong(move.habitId, today.toEpochDay()).apply()

    /**
     * Makes the changes that are due, if the owner lets the app do that. Returns whether it changed anything. Run it
     * after the reminders were brought up to date, or one that is due right now would move away before it is shown.
     */
    suspend fun moveByItself(now: ZonedDateTime): Boolean {
        noteZone(now)
        if (!FeatureVisibility.load(app).run { isShown(HabitsFeature.id) && isShown(HabitsFeature.REMINDERS.id) }) return false
        val store = LabStore.of(app)
        return try {
            // An edit counts as a save even if it changes nothing, and each save leads back here.
            store.read { due(now).isNotEmpty() } && store.edit {
                due(now).map { move -> doItself(REMINDER_TIMES, move.title(app), move.why(app), now.toOffsetDateTime()) { setHabitReminder(move.habitId, move.to) } }.any { it }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { // Nothing was changed. The next save or alarm tries again.
            false
        }
    }

    private fun Reader.due(now: ZonedDateTime): List<ReminderMove> =
        if (modeOf(REMINDER_TIMES) != AutoMode.DO_IT) emptyList()
        else moves(now.toLocalDate(), now.zone).filter { it.leavesTodayAlone(now.toLocalTime()) }

    private fun Reader.moves(today: LocalDate, zone: ZoneId): List<ReminderMove> =
        reminderMoves(today, zone, zoneSince(today, zone)).filter { today.toEpochDay() - saved.getLong(it.habitId, Long.MIN_VALUE / 2) >= REFUSED_DAYS }

    /** The day the phone came to [zone], or `null` when it was never known to be anywhere else. */
    private fun zoneSince(today: LocalDate, zone: ZoneId): LocalDate? = when (saved.getString(ZONE, null)) {
        null, zone.id -> saved.getString(SINCE, null)?.let(LocalDate::parse)
        else -> today
    }

    private fun noteZone(now: ZonedDateTime) {
        val before = saved.getString(ZONE, null)
        if (before == now.zone.id) return
        saved.edit().putString(ZONE, now.zone.id).apply { if (before != null) putString(SINCE, now.toLocalDate().toString()) }.apply()
    }

    companion object {
        private const val REFUSED_DAYS = 28

        // Too short to be the id of a habit, which the days of a no are saved under.
        private const val ZONE = "zone"
        private const val SINCE = "since"

        private val one = OnePerApp { ReminderTimes(it) }

        fun of(context: Context): ReminderTimes = one.of(context)
    }
}

internal val ReminderMove.habitId get() = now.habit.habitId

internal fun ReminderMove.title(context: Context) = "${now.habit.name} reminder from ${from.text(context)} to ${to.text(context)}"

internal fun ReminderMove.why(context: Context): String {
    val what = when (now.habit.auto) {
        AutoTick.WORKOUT -> "start your workout"
        AutoTick.WEIGH_IN -> "log your weight"
        AutoTick.FOOD_LOGGED -> "log your first food"
        else -> "do it"
    }
    return "You usually $what around ${to.text(context)}: $near of the last $of times."
}

/** The last move of this habit's reminder, while it still holds. */
internal fun Reader.movedReminder(habitId: String, today: LocalDate): PastChange? =
    automaticChanges(today, 200, REMINDER_TIMES).firstOrNull { change -> change.data.touched.any { it.id == habitId } }?.takeIf { it.canUndo }

/** Offers each of [moves]. [onRefused] runs after a no, which isn't saved with the owner's data. */
@Composable
internal fun ReminderMovesCard(moves: List<ReminderMove>, saver: Saver, onRefused: () -> Unit) {
    if (moves.isEmpty()) return
    val context = LocalContext.current
    val times = ReminderTimes.of(context)
    LabCard(title = if (moves.size == 1) "A better time to remind you" else "Better times to remind you", icon = LabIcons.reminder) {
        for ((n, move) in moves.withIndex()) {
            Text("${move.now.habit.name}: ${move.to.text(context)} instead of ${move.from.text(context)}", Modifier.padding(top = if (n == 0) 0.dp else 16.dp), style = MaterialTheme.typography.bodyLarge)
            LabHint(move.why(context))
            LabSecondaryButton("Change to ${move.to.text(context)}", onClick = { saver.save { with(times) { accept(move, OffsetDateTime.now()) } } }, Modifier.padding(top = 8.dp))
            LabSecondaryButton("Keep ${move.from.text(context)}", onClick = {
                times.refuse(move, LocalDate.now())
                onRefused()
            })
        }
    }
}
