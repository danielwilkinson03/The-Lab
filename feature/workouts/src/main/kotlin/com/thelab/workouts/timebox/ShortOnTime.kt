package com.thelab.workouts.timebox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.Routine
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.nextSet
import com.thelab.core.data.programs
import com.thelab.core.isShown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabSwitchRow
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.session.GymSwapMemory
import com.thelab.workouts.session.ProblemLine
import com.thelab.workouts.session.WorkoutLog
import com.thelab.workouts.session.fittedAtStart
import com.thelab.workouts.session.newWorkout
import com.thelab.workouts.session.now
import com.thelab.workouts.session.programChanges
import com.thelab.workouts.session.rememberWorkoutLog
import com.thelab.workouts.timer.LocalRestClock
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

val SHORT_ON_TIME_PART = FeaturePart("workouts.short_on_time", "Short on time", "Fits a workout in the time you have, and helps you catch up.")

/** Fits a workout in the time there is: the one with [workoutId] that is going on, or else a routine before its start. */
@Serializable
internal data class ShortOnTime(val programId: String? = null, val routineId: String? = null, val workoutId: String? = null) : NavKey

internal fun EntryProviderScope<NavKey>.timeboxScreens(navigator: Navigator) {
    entry<ShortOnTime> { ShortOnTimeScreen(it, navigator) }
}

private val LENGTHS = listOf(10, 15, 20, 30, 40, 45, 50, 60, 75, 90, 120)

/** Being this much too late is within what an estimate can say. */
private const val BEHIND_MIN = 3

/** @property routine `null` for a workout that is going on. */
private class ToShorten(val routine: Routine?, val workout: Workout, val pace: Pace)

/** Empty when the routine or the workout is gone. */
private fun Reader.toShorten(key: ShortOnTime, today: LocalDate, library: ExerciseLibrary): List<ToShorten> {
    val routine = programs(today).firstOrNull { it.data.programId == key.programId }?.data?.routines?.firstOrNull { it.id == key.routineId }
    val workout = if (key.workoutId != null) get(WORKOUT, key.workoutId)?.data?.takeIf { it.endedAt == null } else routine?.let { newWorkout(key.programId, it, now(), library) }?.let { fittedAtStart(it, library, today)?.workout ?: it }
    return listOfNotNull(workout?.let { ToShorten(routine, it, paceFor(it)) })
}

/** What [short] does differently from the program that [long] didn't. The finish page doesn't ask to keep it. */
private fun Reader.differences(long: Workout, short: Workout, gymSwaps: GymSwapMemory): Set<String> {
    val today = LocalDate.now()
    val swaps = gymSwaps.now.value.swaps
    return programChanges(short, today, swaps).map { it.text }.toSet() - programChanges(long, today, swaps).map { it.text }.toSet()
}

/** Shortens a workout that is going on so that it ends in [seconds]. Works from what is saved by then, as every change does. */
private fun shorten(log: WorkoutLog, limits: TimeLimits, gymSwaps: GymSwapMemory, workoutId: String, text: String, seconds: Long, endsAt: Instant, refused: Set<String>) {
    val before = limits.of(workoutId)
    limits.set(TimeLimit(workoutId, endsAt, refused, before?.differences.orEmpty()))
    log.change(workoutId, text) { workout ->
        val short = workout.shortened(seconds, paceFor(workout), refused).workout
        limits.set(TimeLimit(workoutId, endsAt, refused, before?.differences.orEmpty() + differences(workout, short, gymSwaps)))
        short
    }
}

@Composable
private fun ShortOnTimeScreen(key: ShortOnTime, navigator: Navigator) {
    val context = LocalContext.current
    val log = rememberWorkoutLog()
    val limits = TimeLimits.of(context)
    val gymSwaps = GymSwapMemory.of(context)
    val library = ExerciseLibrary.of(context)
    val clock = LocalRestClock.current
    val today = rememberToday()
    val saved = rememberSaved(key, today) { toShorten(key, today, library) }
    val found = saved.value?.firstOrNull()
    if (found == null) {
        return LabScreen("Short on time", onBack = navigator::back) {
            if (saved.unreadable) LabUnreadable()
            if (saved.value != null) LabHint("This workout isn't there any more.")
        }
    }
    val full = found.pace.minutesLeft(found.workout)
    val old = remember { key.workoutId?.let(limits::of) }
    var picked by rememberSaveable {
        mutableStateOf(limits.usualMinutes?.takeIf { it < full } ?: LENGTHS.lastOrNull { it <= full * 3 / 4 } ?: LENGTHS.first())
    }
    var refused by rememberSaveable { mutableStateOf(old?.refused.orEmpty().toList()) }
    // The page still takes taps while it closes.
    var isLeaving by remember { mutableStateOf(false) }
    val short = remember(found, picked, refused) { found.workout.shortened(picked * 60L, found.pace, refused.toSet()) }
    val minutes = found.pace.minutesLeft(short.workout)

    fun start(routine: Routine) {
        var differences: Set<String>? = null
        log.start(key.programId, routine, shape = { workout ->
            workout.shortened(picked * 60L, paceFor(workout), refused.toSet()).workout.also { differences = differences(workout, it, gymSwaps) }
        }) { id ->
            // Without them, another workout was still going on and is opened instead.
            differences?.let { limits.set(TimeLimit(id, clock().plusSeconds(picked * 60L), refused.toSet(), it)) }
            navigator.close(key)
            navigator.open(DoWorkout(id))
        }
    }

    LabScreen("Short on time", onBack = navigator::back, bottom = {
        ProblemLine()
        val action = if (found.routine != null) "Start ${found.workout.name}" else if (short.isShorter) "Shorten this workout" else "Keep an eye on the time"
        LabButton(action, onClick = {
            if (isLeaving && log.failure == null) return@LabButton
            isLeaving = true
            limits.usualMinutes = picked
            if (found.routine != null) return@LabButton start(found.routine)
            shorten(log, limits, gymSwaps, key.workoutId!!, "Shortened to $minutes min", picked * 60L, clock().plusSeconds(picked * 60L), refused.toSet())
            navigator.close(key)
        })
    }) {
        LabCard(title = "How long do you have?", icon = LabIcons.timer) {
            val longer = LENGTHS.firstOrNull { it >= full }
            LabChips((LENGTHS.filter { it < full } + listOfNotNull(longer, picked)).distinct().sorted(), listOf(picked), { "$it min" }, { picked = it })
            val learned = if (found.pace.learnedFrom > 0) "going by your last ${found.pace.learnedFrom} workouts" else "a rough guess until you've finished $ENOUGH_WORKOUTS workouts"
            LabHint("${if (found.routine != null) "The whole workout" else "What's left"} takes about $full min, $learned.")
        }
        LabCard(title = "${found.workout.name} in about $minutes min") {
            if (minutes > picked) LabHint("This is as short as it gets, about ${minutes - picked} min over.")
            else if (!short.isShorter) Text("Everything fits, so nothing changes.")
            val keeps = found.workout.exercises.filter { exercise -> short.workout.exercises.any { it.id == exercise.id && it.copy(superset = exercise.superset) == exercise && it.superset == exercise.superset } }
            if (short.isShorter && keeps.isNotEmpty()) LabHint("Stays as planned: ${keeps.joinToString { it.exercise.name }}")
            for (shortcut in short.shortcuts) {
                LabSwitchRow(shortcut.text, shortcut.isOn, { on -> refused = if (on) refused - shortcut.key else refused + shortcut.key })
            }
            if (short.shortcuts.isNotEmpty()) LabHint("Turn one off to keep that part as planned, and the app looks for the time elsewhere. This is just for today. Your program stays as written.")
        }
    }
}

/** On the Workouts tab, below the button that starts the whole of [routine]. */
@Composable
internal fun ShortOnTimeButton(programId: String?, routine: Routine, navigator: Navigator, modifier: Modifier = Modifier) {
    if (!isShown(SHORT_ON_TIME_PART) || programId == null || routine.exercises.isEmpty()) return
    LabSecondaryButton("Short on time", onClick = { navigator.open(ShortOnTime(programId, routine.id)) }, modifier, icon = LabIcons.timer)
}

/** Where a workout stands against its limit. Minutes are whole. */
private class Standing(val minutesToGo: Int, val minutesThere: Int?) {
    val behind get() = if (minutesThere == null) 0 else minutesToGo - minutesThere
}

@Composable
private fun standing(record: Record<Workout>): Pair<Standing, Pace>? {
    val limits = TimeLimits.of(LocalContext.current)
    val limit by limits.limit.collectAsStateWithLifecycle()
    val pace = rememberSaved(record) { paceFor(record.data) }.value ?: return null
    val clock = LocalRestClock.current
    var now by remember { mutableStateOf(clock()) }
    LaunchedEffect(record, limit) {
        while (true) {
            now = clock()
            delay(5_000)
        }
    }
    val endsAt = limit?.takeIf { it.workoutId == record.id }?.endsAt
    return Standing(pace.minutesLeft(record.data), endsAt?.let { Math.floorDiv(Duration.between(now, it).seconds, 60L).toInt() }) to pace
}

/** How long the workout still takes, at the top of its screen, and the way to shorten it. */
@Composable
internal fun TimeLine(record: Record<Workout>, navigator: Navigator, onOpen: () -> Unit) {
    if (!isShown(SHORT_ON_TIME_PART) || record.data.endedAt != null || record.data.nextSet == null) return
    val standing = standing(record)?.first
    val there = standing?.minutesThere
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        val text = when {
            standing == null -> ""
            there == null -> "About ${standing.minutesToGo} min to go"
            there <= 0 -> "Your time is up, with about ${standing.minutesToGo} min to go"
            else -> "About ${standing.minutesToGo} min to go, and you have $there min"
        }
        LabHint(text, Modifier.weight(1f))
        TextButton({
            onOpen()
            navigator.open(ShortOnTime(workoutId = record.id))
        }) { Text(if (there == null) "Short on time" else "Change") }
    }
}

/** Offers to shorten what is left once the workout runs behind. Takes no room before that. */
@Composable
internal fun CatchUpLine(record: Record<Workout>) {
    if (!isShown(SHORT_ON_TIME_PART)) return
    val log = rememberWorkoutLog()
    val limits = TimeLimits.of(LocalContext.current)
    val gymSwaps = GymSwapMemory.of(LocalContext.current)
    val clock = LocalRestClock.current
    val (standing, pace) = standing(record) ?: return
    val limit = limits.of(record.id) ?: return
    val there = standing.minutesThere ?: return
    if (standing.behind < BEHIND_MIN || there <= 0) return
    val short = remember(record, pace, there, limit) { record.data.shortened(there * 60L, pace, limit.refused) }
    if (!short.isShorter) return
    Column(Modifier.fillMaxWidth()) {
        Text("${standing.behind} min behind")
        LabHint(short.shortcuts.filter { it.isOn }.joinToString(". ") { it.text })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({
                shorten(log, limits, gymSwaps, record.id, "Shortened to ${pace.minutesLeft(short.workout)} min", there * 60L, limit.endsAt ?: clock(), limit.refused)
            }, Modifier.weight(1f).heightIn(min = 52.dp), shape = MaterialTheme.shapes.small) { Text("Catch up") }
            TextButton({ limits.set(limit.copy(endsAt = null)) }, Modifier.heightIn(min = 52.dp)) { Text("Keep everything") }
        }
    }
}
