package com.thelab.workouts.session

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thelab.core.LocalUnsavedWork
import com.thelab.core.Navigator
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Feeling
import com.thelab.core.data.LabStore
import com.thelab.core.data.Record
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.doneSets
import com.thelab.core.data.feeling
import com.thelab.core.data.isCardio
import com.thelab.core.data.isReady
import com.thelab.core.data.nextSet
import com.thelab.core.data.preferences
import com.thelab.core.data.workoutInProgress
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.comesIn
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.adjust.AdjustLine
import com.thelab.workouts.easeback.EaseBackLine
import com.thelab.workouts.easeback.EaseBackNews
import com.thelab.workouts.easeback.easeBackNews
import com.thelab.workouts.easier.EasierLine
import com.thelab.workouts.feeling.FEELING_PART
import com.thelab.workouts.feeling.HowDoYouFeel
import com.thelab.workouts.gym.GymLine
import com.thelab.workouts.gym.PlatesLine
import com.thelab.workouts.share.ShareWorkout
import com.thelab.workouts.timebox.CatchUpLine
import com.thelab.workouts.timebox.TimeLine
import com.thelab.workouts.timer.RestLine
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** What the screen shows. [workout] is `null` once it was deleted. */
private data class Shown(
    val workout: Record<Workout>?,
    val unit: WeightUnit,
    /** The owner's own note for each exercise, such as the seat height. */
    val notes: Map<String, String>,
    val otherGoingOn: Boolean,
    /** Only until the first set is done. */
    val easeBack: EaseBackNews?,
    val records: RecordNews,
    val feeling: Feeling?,
)

/** Every set of a workout. The next one takes a single tap on the button at the bottom. See [DoWorkout]. */
@Composable
internal fun WorkoutScreen(key: DoWorkout, navigator: Navigator) {
    val log = rememberWorkoutLog()
    val id = key.workoutId
    val today = rememberToday()
    val bests = rememberPastBests(id)
    val saved = rememberSaved(id, today, bests) {
        val workout = get(WORKOUT, id)
        val ids = workout?.data?.exercises.orEmpty().map { it.exerciseId }.distinct()
        Shown(
            workout, preferences().weightUnit,
            ids.mapNotNull { exercise -> get(EXERCISE_SETTINGS, exercise)?.data?.note?.let { exercise to it } }.toMap(),
            workoutInProgress() != null,
            workout?.data?.takeIf { it.endedAt == null && it.doneSets.isEmpty() }?.let { easeBackNews(today) },
            with(bests) { news(workout?.data) },
            workout?.let { feeling(it.data.day) },
        )
    }
    val shown = saved.value
    val record = shown?.workout
    if (record == null) {
        return LabScreen("Workout", onBack = navigator::back, bottom = { UndoLine(id) }) {
            if (saved.unreadable) LabUnreadable()
            if (shown != null) LabHint("This workout was deleted.")
        }
    }
    val workout = record.data
    val lastTimes = rememberLastTimes(workout)
    val goingOn = workout.endedAt == null

    // The set whose numbers are being typed, and which number.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var field by rememberSaveable { mutableStateOf(SetField.WEIGHT) }
    val edited = editing?.let { setId -> workout.exerciseOf(setId)?.let { exercise -> exercise to exercise.sets.first { it.id == setId } } }
    val typing = edited?.let { (exercise, set) -> rememberSetTyping(exercise, set, shown.unit) }
    // The functions below are passed on as lambdas, never as ::references. Those count as unchanged when what they use
    // changes, so a card would go on calling an old one that knows nothing of what was typed since.

    /** Keeps what was typed, unless a set that was done would end up without its numbers. */
    fun keepTyped() {
        if (typing == null || typing.numbers == typing.set.numbers) return
        if (typing.set.doneAt != null && typing.missing != null) return
        val numbers = typing.numbers
        log.change(id, "Changed ${typing.exercise.nameOf(typing.set)} of ${typing.exercise.exercise.name}") { it.withNumbers(typing.set.id, numbers) }
    }

    fun edit(set: WorkoutSet, at: SetField) {
        if (editing != set.id) keepTyped()
        editing = set.id
        field = at
        typing?.takeIf { it.set.id == set.id }?.entries?.getValue(at)?.select()
    }

    fun closeEditor() {
        keepTyped()
        editing = null
    }

    /** Logs the set being typed, or goes to the number that is still missing. */
    fun logTyped(typing: SetTyping) {
        typing.missing?.let { missing ->
            field = missing
            return
        }
        val numbers = typing.numbers
        val setId = typing.set.id
        editing = null
        log.change(id, "Logged ${typing.set.with(numbers).text(typing.exercise.exercise.tracking, shown.unit)}") {
            it.withNumbers(setId, numbers).logged(setId, now())
        }
    }

    fun check(exercise: WorkoutExercise, set: WorkoutSet) {
        val here = typing?.takeIf { it.set.id == set.id }
        when {
            set.doneAt != null -> {
                if (here != null) closeEditor()
                log.change(id, "Took back ${exercise.nameOf(set)} of ${exercise.exercise.name}") { it.untick(set.id) }
            }
            // What is on the number pad counts, not what was there before.
            here != null -> logTyped(here)
            exercise.isReady(set) -> log.change(id, "Logged ${set.text(exercise.exercise.tracking, shown.unit)}") { it.tick(set.id, now()) }
            else -> edit(set, exercise.firstMissing(set))
        }
    }
    // Tapping the tab closes the number pad first, which saves what was typed.
    if (typing != null) InsteadOfLeaving { closeEditor() }
    BackHandler(enabled = typing != null, onBack = { closeEditor() })

    LabScreen(
        title = workout.name,
        onBack = {
            keepTyped()
            navigator.back()
        },
        actions = { AskClaudeButton(askAbout(workout, lastTimes, shown.unit, rememberToday(), shown.feeling.takeIf { isShown(FEELING_PART) })) },
        bottom = {
            if (typing != null) {
                SetEditor(
                    typing, field, workout.gymId,
                    onField = { field = it },
                    onDone = { if (typing.set.doneAt == null) logTyped(typing) else closeEditor() },
                    onType = { type -> log.change(id, "Changed the type of set") { it.withType(typing.set.id, type) } },
                    onRemove = {
                        editing = null
                        log.change(id, "Removed ${typing.exercise.nameOf(typing.set)} of ${typing.exercise.exercise.name}") { it.removeSet(typing.set.id) }
                    },
                )
            } else {
                if (!goingOn) UndoLine(id)
                else NextUp(record, shown.unit, shown.records, onEdit = { set, at -> edit(set, at) }, onFinish = { navigator.open(FinishWorkout(id)) }, onSwap = { navigator.open(PickExercise(id, it)) }, onShare = { navigator.open(ShareWorkout(id, it.record.now.set.id)) })
            }
        },
    ) {
        // On the same line, because every line here pushes the sets down, and the number pad leaves little room for them.
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            LabHint(if (workout.endedAt == null) workout.progressText() else listOfNotNull(workout.day.shortText(rememberToday()).replaceFirstChar(Char::uppercase), workout.lengthText(), workout.doneText()).joinToString(" · "), Modifier.weight(1f))
            if (goingOn && workout.nextSet != null && isShown(PROP_UP_PART)) {
                TextButton(onClick = {
                    closeEditor()
                    navigator.open(PropUp(id))
                }, Modifier.heightIn(min = 48.dp)) {
                    Icon(painterResource(LabIcons.propUp), contentDescription = null, Modifier.padding(end = 8.dp).size(20.dp), tint = LabTheme.hue)
                    Text("Prop up the phone")
                }
            }
        }
        workout.note?.let { Text(it) }
        // A run alone needs no gym and is as long as the owner runs. Only lifts have sets and weights to take off.
        val lifting = workout.exercises.isEmpty() || workout.exercises.any { !it.isCardio }
        if (lifting || workout.gymId != null) GymLine(record, navigator, onMenu = { closeEditor() })
        GymSwapLine(record)
        if (lifting) TimeLine(record, navigator, onOpen = { closeEditor() })
        shown.easeBack?.let { EaseBackLine(it) }
        // Only before the first set, because later answers would say how the workout went.
        val mayAsk = isShown(FEELING_PART) && workout.doneSets.isEmpty()
        if (lifting || workout.easier) EasierLine(record, shown.feeling, onAsk = if (!mayAsk) null else ({
            closeEditor()
            navigator.open(HowDoYouFeel(id))
        }), onTap = { closeEditor() })
        val next = if (goingOn) workout.nextSet?.second?.id else null
        for (exercise in workout.exercises) {
            ExerciseCard(
                exercise, record, shown.unit, lastTimes[exercise.id], shown.notes[exercise.exerciseId],
                next = next, editing = editing.takeIf { typing != null }, editedField = field, navigator = navigator, onEdit = { set, at -> edit(set, at) },
                onCheck = { check(exercise, it) }, onMenu = { closeEditor() },
            )
        }
        LabSecondaryButton("Add exercise", onClick = {
            closeEditor()
            navigator.open(PickExercise(id))
        })
        if (goingOn) {
            // The large button takes over once every set is done.
            if (next != null) LabSecondaryButton("Finish workout", onClick = {
                closeEditor()
                navigator.open(FinishWorkout(id))
            })
        } else {
            if (!shown.otherGoingOn) LabSecondaryButton("Go on with this workout", onClick = { log.goOn(id) })
            LabSecondaryButton("Delete this workout", onClick = { log.delete(id) {} })
        }
    }
}

/** While this is on screen, a tap on the tab that is already open does [action] instead of closing everything in it. */
@Composable
internal fun InsteadOfLeaving(action: () -> Unit) {
    val unsaved = LocalUnsavedWork.current
    val latest by rememberUpdatedState(action)
    DisposableEffect(unsaved) {
        val ask = { latest() }
        unsaved.add(ask)
        onDispose { unsaved.remove(ask) }
    }
}

/** Logs the next set with one tap, or opens the number pad when its numbers aren't known yet. */
@Composable
private fun NextUp(record: Record<Workout>, unit: WeightUnit, records: RecordNews, onEdit: (WorkoutSet, SetField) -> Unit, onFinish: () -> Unit, onSwap: (String) -> Unit, onShare: (RecordSet) -> Unit) {
    val log = rememberWorkoutLog()
    val workout = record.data
    val next = workout.nextSet
    // One set can bring up all of this at once. It scrolls before it can push the button below it off the screen, so what
    // matters most comes first, and anything new is seen from the top.
    val scroll = rememberScrollState()
    LaunchedEffect(records.set?.record?.now?.set?.id, log.lastChange, log.failure) { scroll.scrollTo(0) }
    Column(Modifier.atMost(MOST_FOR_NEWS).verticalScroll(scroll), Arrangement.spacedBy(8.dp)) {
        UndoLine(record.id)
        RecordStamp(records.set, unit, onShare)
        RestLine(record)
        next?.let { (exercise, _) -> AdjustLine(record, exercise) }
        LastSetRir(record)
        CatchUpLine(record)
    }
    if (next == null) {
        if (workout.exercises.isNotEmpty()) LabButton("Finish workout", onFinish)
        return
    }
    val (exercise, set) = next
    // A double tap must not log the set after this one too, or go around two exercises.
    var justLogged by remember { mutableStateOf(false) }
    var goingAround by remember { mutableStateOf(false) }
    if (goingAround) {
        LaunchedEffect(Unit) {
            delay(DOUBLE_TAP)
            goingAround = false
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        // Both lines share the button's height, because during a rest there is little room left to scroll in.
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            PlatesLine(exercise, set.weightG, workout.gymId)
            LabHint("${exercise.exercise.name}, ${exercise.nameOf(set)}", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            WouldBeRecord(records.ahead, unit, brief = records.set != null)
        }
        if (isShown(TAKEN_PART)) {
            TextButton(
                onClick = {
                    if (goingAround) return@TextButton
                    goingAround = true
                    log.goAround(record.id, exercise.id, orElse = { onSwap(exercise.id) })
                },
                Modifier.heightIn(min = 48.dp).semantics { contentDescription = "${exercise.exercise.name} is taken" },
            ) { Text("Taken?") }
        }
    }
    if (justLogged) {
        LaunchedEffect(set.id) {
            delay(DOUBLE_TAP)
            justLogged = false
        }
    }
    if (exercise.isReady(set)) {
        val numbers = set.text(exercise.exercise.tracking, unit)
        LabButton("Log $numbers", onClick = {
            if (justLogged) return@LabButton
            justLogged = true
            log.change(record.id, "Logged $numbers") { it.tick(set.id, now()) }
        })
    } else {
        LabButton("Type the numbers", onClick = { if (!justLogged) onEdit(set, exercise.firstMissing(set)) })
    }
}

internal const val DOUBLE_TAP = 600L

/** How much of the page the news about the last set may take. The rest is for the next set, its button and the sets above. */
private const val MOST_FOR_NEWS = 0.55f

/** Never higher than this [share] of the room there is. */
private fun Modifier.atMost(share: Float) = layout { measurable, constraints ->
    val most = if (constraints.hasBoundedHeight) (constraints.maxHeight * share).roundToInt() else constraints.maxHeight
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = most))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** Asks about the set that was just done, if the program works with reps in reserve. It can be ignored. */
@Composable
internal fun LastSetRir(record: Record<Workout>) {
    if (!isShown(REPS_IN_RESERVE)) return
    val log = rememberWorkoutLog()
    val (exercise, set) = record.data.doneSets.maxByOrNull { (_, set) -> set.doneAt!!.toInstant() } ?: return
    if (set.plan?.rirTenths == null || set.rirTenths != null || set.reps == null) return
    RirChips(null) { chosen ->
        log.change(record.id, "${rirText(chosen!!)} in reserve on ${exercise.nameOf(set)}") { it.withRir(set.id, chosen) }
    }
}

/** Read once for each exercise, because the past doesn't change while the owner trains. */
@Composable
private fun rememberLastTimes(workout: Workout): Map<String, LastTime> {
    val app = LocalContext.current.applicationContext
    val exercises = workout.exercises.map { Triple(it.id, it.exerciseId, it.planId) }
    val times by produceState(emptyMap<String, LastTime>(), app, exercises) {
        // Without them the workout still works, so damaged history only leaves them out.
        value = runCatching {
            LabStore.of(app).read { workout.exercises.mapNotNull { exercise -> lastTime(exercise, workout)?.let { exercise.id to it } }.toMap() }
        }.getOrDefault(emptyMap())
    }
    return times
}

@Composable
internal fun rememberWorkoutLog(): WorkoutLog {
    val app = LocalContext.current.applicationContext
    return remember(app) { WorkoutLog.of(app) }
}

/** What was just changed in this workout, with Undo, or why it wasn't saved. It goes after a while, unless it [stays]. */
@Composable
internal fun UndoLine(workoutId: String, stays: Boolean = false) {
    ProblemLine()
    val log = rememberWorkoutLog()
    log.lastChange?.takeIf { it.workoutId == workoutId }?.let { UndoRow(it, stays) }
}

/** The workout that was just deleted, for the screens where it is missing. */
@Composable
internal fun DeletedLine() {
    ProblemLine()
    val log = rememberWorkoutLog()
    log.lastChange?.takeIf { it.deleted }?.let { UndoRow(it) }
}

@Composable
private fun UndoRow(change: WorkoutChange, stays: Boolean = false) {
    val log = rememberWorkoutLog()
    if (!stays) LaunchedEffect(change) {
        delay(30_000)
        log.forget(change)
    }
    UndoRow(change.text, change, log::undo)
}

/** Says what a tap did, with the way back. [key] tells one tap from the next. */
@Composable
internal fun UndoRow(text: String, key: Any, onUndo: () -> Unit) {
    Row(Modifier.comesIn(key).fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(
            text, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        TextButton(onClick = onUndo) { Text("Undo") }
    }
}

@Composable
internal fun ProblemLine() {
    val log = rememberWorkoutLog()
    val failure = log.failure ?: return
    LaunchedEffect(failure) {
        delay(30_000)
        log.forgetFailure()
    }
    Text(failure, Modifier.comesIn(failure).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
}
