package com.thelab.workouts.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.LifePause
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedWorkout
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.Routine
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.activeProgram
import com.thelab.core.data.doneSets
import com.thelab.core.data.hasLifting
import com.thelab.core.data.isLighter
import com.thelab.core.data.lifePause
import com.thelab.core.data.oneTimeWorkouts
import com.thelab.core.data.preferences
import com.thelab.core.data.routinesFor
import com.thelab.core.data.whileText
import com.thelab.core.data.workoutInProgress
import com.thelab.core.isShown
import com.thelab.core.ui.BuildWithClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.R
import com.thelab.workouts.WorkoutsHome
import com.thelab.workouts.adjust.rememberSetNews
import com.thelab.workouts.cardio.CARDIO_PART
import com.thelab.workouts.cardio.PickCardio
import com.thelab.workouts.easier.NOT_FEELING_IT_PART
import com.thelab.workouts.easier.NotFeelingItButton
import com.thelab.workouts.feeling.FEELING_PART
import com.thelab.workouts.feeling.FeelingAdvice
import com.thelab.workouts.feeling.FeelingQuestions
import com.thelab.workouts.feeling.FeelingScreen
import com.thelab.workouts.feeling.HowDoYouFeel
import com.thelab.workouts.feeling.WayToEase
import com.thelab.workouts.feeling.feelingAdvice
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.library.ExercisePicker
import com.thelab.workouts.library.FirstChoices
import com.thelab.workouts.library.LibraryExercise
import com.thelab.workouts.missed.rememberMissedNews
import com.thelab.workouts.missed.todayText
import com.thelab.workouts.timebox.ShortOnTimeButton
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** Sums up a workout and ends it. */
@Serializable
internal data class FinishWorkout(val workoutId: String) : NavKey

/** Adds an exercise to a workout, or puts one in the place of [swapId]. */
@Serializable
internal data class PickExercise(val workoutId: String, val swapId: String? = null) : NavKey

/** Every routine of the program, to do another one than today's. */
@Serializable
internal data object StartWorkout : NavKey

internal const val START_LINK = "the-lab:workouts/start"

/**
 * Goes straight into the workout that is going on, or starts today's. Offers the choices of [StartWorkout] instead when
 * there is no obvious one: nothing is planned, or a workout was already done today.
 *
 * @property opened tells one visit from another, so that a page left open doesn't come back instead of starting.
 */
@Serializable
internal data class StartNow(val opened: Long) : NavKey

/** L2: doing a workout. See docs/WORKOUTS.md. */
internal fun EntryProviderScope<NavKey>.sessionScreens(navigator: Navigator) {
    entry<DoWorkout> { WorkoutScreen(it, navigator) }
    entry<PropUp> { PropUpScreen(it, navigator) }
    entry<HowDoYouFeel> { FeelingScreen(it, navigator) }
    entry<FinishWorkout> { FinishScreen(it, navigator) }
    entry<PickExercise> { PickExerciseScreen(it, navigator) }
    entry<StartWorkout> { StartScreen(it, navigator) }
    entry<StartNow> { StartScreen(it, navigator) }
}

@Composable
private fun PickExerciseScreen(key: PickExercise, navigator: Navigator) {
    val log = rememberWorkoutLog()
    val library = ExerciseLibrary.of(LocalContext.current)
    val today = rememberToday()
    val taken = TakenToday(LocalContext.current)
    // The page still takes taps while it closes.
    var picked by remember { mutableStateOf(false) }
    ExercisePicker(if (key.swapId == null) "Add exercise" else "Swap exercise", navigator, onBack = navigator::back, first = { all -> insteadOf(key, all, today, taken) }, onPick = pick@{ choice ->
        if (picked) return@pick
        picked = true
        val name = choice.exercise.name
        log.change(key.workoutId, if (key.swapId == null) "Added $name" else "Swapped for $name") { workout ->
            // As it is now, in case it was just changed on another page.
            val exercise = library.find(this, choice.id)?.exercise ?: choice.exercise
            if (key.swapId == null) workout.addExercise(newExercise(choice.id, exercise, workout))
            else swappedFor(workout, key.swapId, choice.id, exercise)
        }
        navigator.close(key)
    })
}

/** The best swaps for the exercise that makes room, or `null` when one is added. */
private fun Reader.insteadOf(key: PickExercise, all: List<LibraryExercise>, today: LocalDate, taken: TakenToday): FirstChoices? {
    val workout = get(WORKOUT, key.workoutId)?.data ?: return null
    val old = workout.exercises.firstOrNull { it.id == key.swapId } ?: return null
    return FirstChoices("Instead of ${old.exercise.name}", swapsFor(old, workout, all, today, taken.of(key.workoutId)).take(6))
}

/**
 * What there is to do on a day, and what was done already. [oneTime] has every workout planned for one day that wasn't
 * started yet, also for other days.
 */
internal data class Day(
    val today: LocalDate, val goingOn: Record<Workout>?, val program: Program?, val toDo: List<Routine>, val done: List<Workout>, val oneTime: List<Record<PlannedWorkout>>,
    val lighter: Boolean, val pause: LifePause?,
) {
    /** Whether today's training is done. A run alone leaves the workout still to do. */
    val trained = done.any { it.hasLifting || it.routineId != null }

    /** These go before the program, unless the same routine was done today in another way. */
    val oneTimeToday = oneTime.filter { (_, _, planned) -> planned.day == today && (planned.routineId == null || done.none { it.routineId == planned.routineId }) }
}

private val Day.hasWorkout get() = (oneTimeToday.firstOrNull()?.data?.exercises ?: toDo.firstOrNull()?.exercises).orEmpty().isNotEmpty()

/** The workout that the start button would start, without the changes the app makes at the start. */
private fun Reader.firstWorkout(day: Day, library: ExerciseLibrary): Workout? {
    val oneTime = day.oneTimeToday.firstOrNull()
    return if (oneTime != null) newWorkout(oneTime.id, oneTime.data, now(), library) else day.toDo.firstOrNull()?.let { newWorkout(day.program?.programId, it, now(), library) }
}

internal fun Reader.dayOf(today: LocalDate): Day {
    val program = activeProgram(today)?.data
    val done = between(WORKOUT, today, today).map { it.data }.filter { it.endedAt != null && it.doneSets.isNotEmpty() }
    val planned = routinesFor(today)
    // On fixed weekdays a routine stays planned all day, so it is taken off once it was done.
    val toDo = if (program?.order == Program.Order.WEEKDAYS) planned.filter { routine -> done.none { it.routineId == routine.id } } else planned
    val oneTime = oneTimeWorkouts(today)
    val replaced = oneTime.filter { it.data.day == today }.map { it.data.routineId }
    return Day(today, workoutInProgress(), program, toDo.filter { it.id !in replaced }, done, oneTime, isLighter(today), lifePause())
}

private fun Workout.summary() = "$name done today: ${doneText()}" + lengthText()?.let { " in $it" }.orEmpty()

/** Continues the workout that is going on, or starts today's. */
@Composable
internal fun SessionCard(navigator: Navigator) {
    val log = rememberWorkoutLog()
    val today = rememberToday()
    val library = ExerciseLibrary.of(LocalContext.current)
    val asks = isShown(FEELING_PART)
    val estimates = isShown(ESTIMATED_MAX_PART)
    val saved = rememberSaved(today, asks, estimates) {
        val day = dayOf(today)
        // After training, the answers would say how it went instead of how the owner felt before.
        val advice = if (!asks || day.trained || day.goingOn != null || !day.hasWorkout) null else feelingAdvice(today, estimates) { firstWorkout(day, library) }
        Triple(day, advice, preferences().weightUnit)
    }
    val open = { id: String -> navigator.open(DoWorkout(id)) }
    DeletedLine()
    val (day, advice, unit) = saved.value ?: return LabCard(title = "Workout", icon = R.drawable.ic_workouts) {
        if (saved.unreadable) LabUnreadable()
        // Keeps the space while loading, so that the cards below don't move away from under a tap.
        else LabButton("Start a workout", onClick = {}, Modifier.padding(top = 8.dp).alpha(0f).clearAndSetSemantics {}, enabled = false)
    }

    val goingOn = day.goingOn
    if (goingOn != null) {
        val started = goingOn.data.day
        return LabCard(title = goingOn.data.name, icon = R.drawable.ic_workouts) {
            Text(goingOn.data.progressText())
            if (started != today) LabHint("Started ${started.shortText(today)} and never finished.")
            LabButton("Continue workout", onClick = { open(goingOn.id) }, Modifier.padding(top = 8.dp))
        }
    }
    val oneTime = day.oneTimeToday.firstOrNull()
    val next = day.toDo.firstOrNull()
    LabCard(title = oneTime?.data?.name ?: next?.name ?: "Workout", icon = R.drawable.ic_workouts) {
        day.done.forEach { LabHint(it.summary()) }
        if (oneTime != null) {
            LabHint(oneTime.data.exercises.contents())
            if (advice != null) BeforeTraining(today, advice, oneTime.data.name, unit, if (isShown(NOT_FEELING_IT_PART)) WayToEase.ONCE_STARTED else WayToEase.NONE)
            LabButton("Start ${oneTime.data.name}", onClick = { log.startPlanned(oneTime.id, open) }, Modifier.padding(top = 8.dp))
        } else if (next != null) {
            day.pause?.let { LabHint("On hold ${it.reason.whileText}. This is where you go on.") }
            LabHint(next.contents())
            if (advice != null) BeforeTraining(today, advice, next.name, unit, if (isShown(NOT_FEELING_IT_PART)) WayToEase.BUTTON_HERE else WayToEase.NONE)
            LabButton("Start ${next.name}", onClick = { log.start(day.program?.programId, next, then = open) }, Modifier.padding(top = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShortOnTimeButton(day.program?.programId, next, navigator, Modifier.weight(1f))
                NotFeelingItButton(day.program?.programId, next, onStart = open, Modifier.weight(1f))
            }
        } else if (day.program != null && day.done.isEmpty()) {
            LabHint(day.pause?.let { "Your program is on hold ${it.reason.whileText}. You can still train." } ?: "Nothing is planned for today.")
        }
        if (day.program != null || day.oneTime.isNotEmpty()) LabSecondaryButton("Do something else", onClick = { navigator.open(StartWorkout) }, icon = LabIcons.swap)
        else LabButton("Start a workout", onClick = { log.start(null, null, then = open) }, Modifier.padding(top = 8.dp))
    }
}

/** "How do you feel?" above the start button. */
@Composable
private fun BeforeTraining(today: LocalDate, advice: FeelingAdvice, name: String, unit: WeightUnit, ease: WayToEase) {
    Text("How do you feel?", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
    FeelingQuestions(today, advice, name, unit, ease)
}

@Composable
private fun StartScreen(key: NavKey, navigator: Navigator) {
    val log = rememberWorkoutLog()
    val today = rememberToday()
    val saved = rememberSaved(today) { dayOf(today) }
    val open = { id: String ->
        navigator.close(key)
        navigator.open(DoWorkout(id))
    }
    val day = saved.value
    // Decided once: a workout finished later must not start another one here.
    var choosing by rememberSaveable { mutableStateOf(key !is StartNow) }
    LaunchedEffect(day != null) {
        if (day == null || choosing) return@LaunchedEffect
        val oneTime = day.oneTimeToday.firstOrNull()
        val next = day.toDo.firstOrNull()
        when {
            // Starting any workout opens the one that is still going on instead.
            day.goingOn == null && day.trained -> choosing = true
            oneTime != null -> log.startPlanned(oneTime.id, open)
            day.goingOn != null || next != null || day.program == null -> log.start(day.program?.programId, next, then = open)
            else -> choosing = true
        }
    }
    LabScreen("Start a workout", onBack = navigator::back) {
        DeletedLine()
        if (saved.unreadable) LabUnreadable()
        // If starting it fails, the choices are the way to try again.
        if (!choosing && log.failure == null) return@LabScreen
        val program = saved.value?.program
        for ((id, _, planned) in saved.value?.oneTime.orEmpty()) {
            LabCard(title = planned.name, icon = LabIcons.plan) {
                LabHint("Planned for ${planned.day.asPlanned(today)}, just this once")
                LabHint(planned.exercises.contents())
                LabButton("Start ${planned.name}", onClick = { log.startPlanned(id, open) }, Modifier.padding(top = 8.dp))
                LabSecondaryButton("Remove it", onClick = { log.removePlanned(id) }, icon = LabIcons.delete)
            }
        }
        for (routine in program?.routines.orEmpty()) {
            LabCard(title = routine.name, icon = LabIcons.start, onClick = { log.start(program!!.programId, routine, then = open) }) { LabHint(routine.contents()) }
        }
        if (saved.value != null) LabSecondaryButton("Start without a plan", onClick = { log.start(null, null, then = open) }, icon = LabIcons.start)
        if (saved.value != null && isShown(CARDIO_PART)) LabSecondaryButton("Do cardio", onClick = { navigator.open(PickCardio) }, icon = LabIcons.cardio)
        BuildWithClaudeButton("Plan a workout with Claude", saved.value?.let { askForWorkout(it.program, it.toDo, today) })
    }
}

internal fun Routine.contents() = exercises.contents()

internal fun List<PlannedExercise>.contents() = joinToString { it.exercise.name }.ifEmpty { "No exercises yet" }

/** The workout of the day, on the Today screen. */
@Composable
internal fun WorkoutTodayCard(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { dayOf(today) }
    val day = saved.value
    val goingOn = day?.goingOn
    // With "Do it", this is what makes the week's change before a workout is started.
    rememberSetNews()
    val missed = rememberMissedNews().value
    LabCard(title = "Workouts", icon = R.drawable.ic_workouts, onClick = {
        navigator.open(WorkoutsHome)
        if (goingOn != null) navigator.openFresh(DoWorkout(goingOn.id))
    }) {
        if (day != null && goingOn == null) day.done.forEach { Text(it.summary()) }
        when {
            saved.unreadable -> LabUnreadable()
            // Keeps the space while loading, so that the cards below don't move away from under a tap.
            day == null -> Text("")
            goingOn != null -> Text("${goingOn.data.name} is going on: ${goingOn.data.progressText().replaceFirstChar(Char::lowercase)}")
            day.trained -> Unit
            day.program != null && day.pause != null && day.oneTimeToday.isEmpty() -> Text("Your program is on hold ${day.pause.reason.whileText}.")
            day.toDo.isNotEmpty() || day.oneTimeToday.isNotEmpty() -> Text("Next: ${(day.oneTimeToday.map { it.data.name } + day.toDo.map { it.name }).joinToString()}" + if (day.lighter && day.oneTimeToday.isEmpty()) ", with half the sets" else "")
            day.program != null -> Text("Nothing is planned for today.")
            day.done.isEmpty() -> Text("No workout yet today.")
        }
        if (day != null) missed?.todayText()?.let { LabHint(it) }
    }
}
