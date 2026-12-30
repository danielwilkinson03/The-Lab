package com.thelab.workouts.session

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.thelab.core.OnePerApp
import com.thelab.core.data.AutoMode
import com.thelab.core.data.EASE_BACK_IN
import com.thelab.core.data.Editor
import com.thelab.core.data.Feeling
import com.thelab.core.data.GYM
import com.thelab.core.data.LabStore
import com.thelab.core.data.PLANNED_WORKOUT
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.Routine
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.doItself
import com.thelab.core.data.doWhenAsked
import com.thelab.core.data.easeBackByItself
import com.thelab.core.data.keepUsualWeights
import com.thelab.core.data.modeOf
import com.thelab.core.data.programs
import com.thelab.core.data.saveProgram
import com.thelab.core.data.setFeeling
import com.thelab.core.data.startEasingBack
import com.thelab.core.data.stopEasingBack
import com.thelab.core.data.timeOff
import com.thelab.core.data.undoAutomatic
import com.thelab.core.data.workoutInProgress
import com.thelab.workouts.adjust.Adjusted
import com.thelab.workouts.adjust.Adjustment
import com.thelab.workouts.adjust.Adjustments
import com.thelab.workouts.adjust.SETS_LEFT
import com.thelab.workouts.adjust.adjustment
import com.thelab.workouts.adjust.isRefused
import com.thelab.workouts.adjust.lastDone
import com.thelab.workouts.adjust.load
import com.thelab.workouts.easeback.describe
import com.thelab.workouts.easeback.refilled
import com.thelab.workouts.gym.movedTo
import com.thelab.workouts.gym.withAgain
import com.thelab.workouts.gym.without
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.missed.MISSED_WORKOUTS
import com.thelab.workouts.missed.Rearranged
import com.thelab.workouts.missed.rearranged
import com.thelab.workouts.missed.reason
import com.thelab.workouts.missed.save
import com.thelab.workouts.missed.title
import com.thelab.workouts.timer.changeRests
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

/** The last thing that was changed in a workout, and how to take it back. */
class WorkoutChange(val workoutId: String, val text: String, val deleted: Boolean = false, internal val revert: Editor.() -> Unit)

/**
 * Every change to a workout goes through here, also from the timer's notification. Each one is saved right away, in
 * the order of the taps, and can be undone. It belongs to the app instead of a screen, because a save must not stop
 * when its screen closes.
 */
class WorkoutLog internal constructor(
    private val store: LabStore, private val library: ExerciseLibrary, private val takenToday: TakenToday, private val adjustments: Adjustments,
    private val gymSwaps: GymSwapMemory,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val oneAtATime = Mutex()

    var lastChange by mutableStateOf<WorkoutChange?>(null)
        private set

    /** Set when the last save failed. */
    var failure by mutableStateOf<String?>(null)
        private set

    /**
     * Starts [routine], or a workout without a plan. If one is still going on, [then] gets that one instead.
     *
     * @param shape changes the workout before it is saved, such as to make it shorter.
     */
    fun start(programId: String?, routine: Routine?, shape: Reader.(Workout) -> Workout = { it }, then: (String) -> Unit) {
        save(then) { undo -> workoutInProgress()?.id ?: startNew(shape, undo) { newWorkout(programId, routine, now(), library) } }
    }

    /** After time off, the weights may start lighter by themselves. Also swaps what the gym can't do, if that happens by itself. */
    private fun Editor.startNew(shape: Reader.(Workout) -> Workout, undo: Undo, make: Reader.() -> Workout): String {
        // Before the workout is made, because its weights go by it.
        easeBackByItself(now()) { it.describe() }
        val planned = make()
        val before = shape(planned)
        val id = add(WORKOUT, before)
        val fit = fittedAtStart(planned, library, planned.day) ?: return id
        // The shape compares with the program, so it has to know what only the gym changed.
        gymSwaps.set(GymSwapMemory.State(fit.swaps))
        doItself(GYM_SWAPS, fit.title, fit.why, now()) { change(WORKOUT, id, shape(fit.workout)) }
        undoSwapsTo(id, before, fit.title, GymSwapMemory.State(), undo)
        return id
    }

    /**
     * Goes on at another gym. What it can't do is swapped, and what was swapped before comes back, if the owner has
     * that on. For a finished workout, or without that, only the weights change.
     */
    internal fun moveTo(workoutId: String, gymId: String) = save<Unit>({}) { undo ->
        val before = get(WORKOUT, workoutId)?.data ?: return@save
        val moved = movedTo(before, gymId)
        saveChange(workoutId, before, moved, "Moved to ${get(GYM, gymId)?.data?.name}", undo)
        // What the owner wanted to keep was about the gym before this one.
        val known = gymSwaps.now.value
        gymSwaps.set(known.copy(leave = emptySet()))
        if (modeOf(GYM_SWAPS) != AutoMode.DO_IT) return@save
        val fit = fitToGym(moved, known.swaps, library, now().toLocalDate())?.takeIf { it.texts.isNotEmpty() } ?: return@save
        doItself(GYM_SWAPS, fit.title, fit.why, now()) { change(WORKOUT, workoutId, fit.workout) }
        gymSwaps.set(GymSwapMemory.State(fit.swaps))
        // One Undo for both, back to the gym before.
        undoSwapsTo(workoutId, before, fit.title, known, undo)
    }

    /** Swaps everything the gym can't do, after the owner said yes. */
    internal fun swapForGym(workoutId: String) = save<Unit>({}) { undo ->
        val before = get(WORKOUT, workoutId)?.data ?: return@save
        val known = gymSwaps.now.value
        val fit = fitToGym(before, known.swaps, library, now().toLocalDate(), known.leave)?.takeIf { it.texts.isNotEmpty() } ?: return@save
        doWhenAsked(GYM_SWAPS, fit.title, fit.why, now()) { change(WORKOUT, workoutId, fit.workout) }
        gymSwaps.set(known.copy(swaps = fit.swaps))
        undoSwapsTo(workoutId, before, fit.title, known, undo)
    }

    /**
     * Remembers that the gym doesn't have an exercise, and swaps it for the best one that is there. [orElse] is called
     * when there is none. The same Undo takes back both.
     */
    internal fun notAtThisGym(workoutId: String, exerciseId: String, orElse: () -> Unit) = save<Boolean>({ swapped -> if (!swapped) orElse() }) { undo ->
        val before = get(WORKOUT, workoutId)?.data ?: return@save true
        val exercise = before.exercises.firstOrNull { it.id == exerciseId } ?: return@save true
        val gym = before.gymId?.let { get(GYM, it) } ?: return@save true
        val without = gym.data.without(exercise.exerciseId)
        change(GYM, gym.id, without)
        val today = now().toLocalDate()
        val known = gymSwaps.now.value
        val best = swapsFor(exercise, before, library.all(this, today), today, takenToday.of(workoutId), certain = true).firstOrNull()
        val after = if (best == null) before else swappedFor(before, exerciseId, best.id, best.exercise)
        change(WORKOUT, workoutId, after)
        if (best != null) gymSwaps.set(known.copy(swaps = known.swaps + swapOf(before, after, exerciseId, known.swaps), leave = known.leave - exerciseId))
        val text = if (best == null) "${gym.data.name} has no ${exercise.exercise.name}" else "${best.exercise.name} instead of ${exercise.exercise.name}"
        undo.set(WorkoutChange(workoutId, text) {
            if (get(WORKOUT, workoutId)?.data == after) {
                change(WORKOUT, workoutId, before)
                gymSwaps.set(known)
            }
            get(GYM, gym.id)?.data?.let { change(GYM, gym.id, if (exercise.exerciseId in gym.data.missingExercises) it else it.withAgain(exercise.exerciseId)) }
        })
        best != null
    }

    /** Leaves the exercises as they are, although the gym says that it can't do them. */
    internal fun keepAtThisGym(workout: Workout) = gymSwaps.now.value.let { known -> gymSwaps.set(known.copy(leave = known.leave + workout.exercises.map { it.id })) }


    /** Starts the workout that was planned for one day under [plannedId]. */
    internal fun startPlanned(plannedId: String, then: (String) -> Unit) = save<String?>({ if (it != null) then(it) }) { undo ->
        workoutInProgress()?.id ?: get(PLANNED_WORKOUT, plannedId)?.let { startNew({ workout -> workout }, undo) { newWorkout(it.id, it.data, now(), library) } }
    }

    /**
     * Starts a workout with only this cardio in it, or adds it to the one that is going on. It has no gym, and nothing
     * about lifting changes for it.
     */
    internal fun startCardio(exerciseId: String, then: (String) -> Unit) = save<String?>({ if (it != null) then(it) }) { undo ->
        val exercise = library.find(this, exerciseId)?.exercise ?: return@save null
        val goingOn = workoutInProgress()
        if (goingOn != null) {
            saveChange(goingOn.id, goingOn.data, goingOn.data.addExercise(newExercise(exerciseId, exercise, goingOn.data)), "Added ${exercise.name}", undo)
            return@save goingOn.id
        }
        val workout = newWorkout(null, null, now(), library).copy(name = exercise.name, gymId = null)
        undo.set(null)
        add(WORKOUT, workout.addExercise(newExercise(exerciseId, exercise, workout)))
    }

    /** A yes to starting lighter after time off, also for a workout that was started but has no set done yet. */
    internal fun easeBackIn() = save<Unit>({}) {
        val now = now()
        val off = timeOff(now.toLocalDate()) ?: return@save
        val (title, why) = off.describe()
        refillGoingOn { doWhenAsked(EASE_BACK_IN, title, why, now) { startEasingBack(off, now.toLocalDate()) } }
        // The way back is the button for the usual weights, which takes the place of this one.
        it.set(null)
    }

    /** No lighter weights after time off, or no more of them. */
    internal fun useUsualWeights() = save<Unit>({}) {
        val today = now().toLocalDate()
        val off = timeOff(today)
        refillGoingOn { if (off != null) keepUsualWeights(off, today) else stopEasingBack(today) }
        it.set(null)
    }

    private fun Editor.refillGoingOn(change: Editor.() -> Unit) {
        val goingOn = workoutInProgress() ?: return change()
        val new = refilled(goingOn.data, change)
        if (new != goingOn.data) change(WORKOUT, goingOn.id, new)
    }

    /** Saves an answer to "How do you feel?", or takes it back with `null`. */
    internal fun feel(day: LocalDate, question: Feeling.Question, answer: Int?) = save<Unit>({}) { setFeeling(day, question, answer) }

    /** Takes away a workout that was planned for one day. */
    internal fun removePlanned(plannedId: String) = save<Unit>({}) { undo ->
        val planned = get(PLANNED_WORKOUT, plannedId) ?: return@save
        delete(PLANNED_WORKOUT, plannedId)
        undo.set(WorkoutChange(plannedId, "Removed ${planned.data.name}", deleted = true) {
            if (get(PLANNED_WORKOUT, plannedId) == null) undoDelete(PLANNED_WORKOUT, planned)
        })
    }

    /**
     * Makes the week into [week], unless something changed since it was worked out. The page for everything automatic
     * lists it, and can undo it.
     *
     * @param declinedOn what [week] was worked out with.
     */
    internal fun rearrange(week: Rearranged, today: LocalDate, declinedOn: LocalDate?, byItself: Boolean) = save<Unit>({}) {
        if (rearranged(today, declinedOn) != week) return@save
        val remember = if (byItself) Editor::doItself else Editor::doWhenAsked
        remember(this, MISSED_WORKOUTS, week.title(), week.reason(), now()) { save(week, today) }
    }

    internal fun undoRearranged(changeId: String) = save<Unit>({}) { undoAutomatic(changeId, now()) }

    /** Saves what [change] makes of the workout as it is now. [text] says what was done, such as "Removed Squat". */
    fun change(workoutId: String, text: String, change: Reader.(Workout) -> Workout) = save<Unit>({}) { undo ->
        val before = get(WORKOUT, workoutId)?.data ?: return@save
        saveChange(workoutId, before, change(before), text, undo)
    }

    /**
     * Goes around an exercise whose equipment is taken, in the way [wayAround] finds best. When there is none, [orElse]
     * is called and nothing changes. A second call for the same exercise finds another way.
     */
    internal fun goAround(workoutId: String, exerciseId: String, orElse: () -> Unit) = save<String?>({ taken ->
        if (taken == null) orElse() else takenToday.add(workoutId, taken)
    }) { undo ->
        val before = get(WORKOUT, workoutId)?.data ?: return@save null
        val way = wayAround(before, exerciseId, takenToday.of(workoutId), library, now().toLocalDate()) ?: return@save null
        saveChange(workoutId, before, way.workout, way.text, undo)
        before.exercises.first { it.id == exerciseId }.exerciseId
    }

    private fun Editor.saveChange(workoutId: String, before: Workout, after: Workout, text: String, undo: Undo) {
        if (after == before) return
        val known = adjustments.of(workoutId)
        val fit = setsLeft(after, before, known)
        // While the workout is still as those changes left it, the page that lists them can say that they were undone.
        val undone = fit.outdated.mapNotNull { it.changeId }.filter { undoAutomatic(it, now()) }
        change(WORKOUT, workoutId, fit.workout)
        adjustments.set(known.copy(made = known.made - fit.outdated.toSet()))
        val made = fit.new.mapNotNull { new -> make(workoutId, new) { doItself(SETS_LEFT, new.title, new.why, now(), it) } }
        val saved = get(WORKOUT, workoutId)?.data
        // Every later change replaces this one, so there is nothing newer that going back could lose.
        undo.set(WorkoutChange(workoutId, text) {
            if (get(WORKOUT, workoutId)?.data != saved) return@WorkoutChange
            made.asReversed().forEach { undoAutomatic(it, now()) }
            change(WORKOUT, workoutId, before)
            adjustments.set(known.copy(made = known.made.map { if (it.changeId in undone) it.copy(changeId = null) else it }))
        })
    }

    /** [workout] without what is [outdated], and what is [new] to change by itself. */
    private class SetsLeft(val workout: Workout, val outdated: List<Adjustment>, val new: List<Adjustment>)

    /**
     * What to do about the sets left of each exercise whose last set is another one than [before], or was corrected.
     * What that set, or one that was taken back, had changed is outdated.
     */
    private fun Reader.setsLeft(after: Workout, before: Workout, known: Adjusted): SetsLeft {
        val mode = modeOf(SETS_LEFT)
        var workout = after
        val allOutdated = mutableListOf<Adjustment>()
        val allNew = mutableListOf<Adjustment>()
        if (mode != AutoMode.OFF && after.endedAt == null) for (exercise in after.exercises) {
            val last = exercise.lastDone
            val lastBefore = before.exercises.firstOrNull { it.id == exercise.id }?.lastDone
            if (last?.id == lastBefore?.id && last?.load == lastBefore?.load && last?.rirTenths == lastBefore?.rirTenths) continue
            val done = exercise.sets.filter { it.doneAt != null }.map { it.id }
            val changes = known.made.filter { it.exerciseId == exercise.id }.asReversed()
            val (gone, still) = changes.partition { it.because !in done }
            workout = gone.fold(workout) { now, change -> change.takenBackFrom(now) }
            allOutdated += gone
            val corrected = still.filter { it.because == last?.id }
            // It is the last one again because a later one was taken back, so what it changed still holds.
            val was = before.exercises.firstOrNull { it.id == exercise.id }?.sets?.firstOrNull { it.id == last?.id }
            if (corrected.isNotEmpty() && was?.load == last?.load && was?.rirTenths == last?.rirTenths) continue
            val plain = corrected.fold(workout) { now, change -> change.takenBackFrom(now) }
            val new = if (isRefused(known, exercise.id)) null else adjustment(plain, exercise.id)
            // The same answer again, such as when the reps in reserve turn out to be as planned.
            if (new != null && corrected.isNotEmpty() && new.applyTo(plain) == workout) continue
            workout = plain
            allOutdated += corrected
            if (new != null && mode == AutoMode.DO_IT) allNew += new
        }
        return SetsLeft(workout, allOutdated, allNew)
    }

    /** Makes a change to the sets left through [save], which also puts it on the page that lists what the app changed. Gives its id there. */
    private fun Editor.make(workoutId: String, new: Adjustment, save: Editor.(Editor.() -> Unit) -> Boolean): String? {
        val isMade = save { get(WORKOUT, workoutId)?.data?.let { change(WORKOUT, workoutId, new.applyTo(it)) } }
        if (!isMade) return null
        val known = adjustments.of(workoutId)
        val changeId = automaticChanges(now().toLocalDate(), 1, SETS_LEFT).firstOrNull()?.id
        adjustments.set(known.copy(made = known.made + new.copy(changeId = changeId), refused = known.refused - new.exerciseId))
        return changeId
    }

    /** Changes the sets left of an exercise, after the owner said yes. */
    internal fun adjust(workoutId: String, exerciseId: String) = save<Unit>({}) { undo ->
        val before = get(WORKOUT, workoutId)?.data ?: return@save
        val new = adjustment(before, exerciseId) ?: return@save
        val known = adjustments.of(workoutId)
        val changeId = make(workoutId, new) { doWhenAsked(SETS_LEFT, new.title, new.why, now(), it) }
        val saved = get(WORKOUT, workoutId)?.data
        undo.set(WorkoutChange(workoutId, "Now ${new.to} instead of ${new.from}") {
            if (get(WORKOUT, workoutId)?.data != saved) return@WorkoutChange
            changeId?.let { undoAutomatic(it, now()) }
            change(WORKOUT, workoutId, before)
            adjustments.set(known)
        })
    }

    /** Leaves an exercise at the weight it had, also after its next sets. Takes back what was changed after the last one. */
    internal fun keepWeight(workoutId: String, exerciseId: String) = save<Unit>({}) { undo ->
        val before = get(WORKOUT, workoutId)?.data ?: return@save
        val known = adjustments.of(workoutId)
        val made = before.exercises.firstOrNull { it.id == exerciseId }?.let(known::of)
        made?.changeId?.let { undoAutomatic(it, now()) }
        if (made != null) change(WORKOUT, workoutId, made.takenBackFrom(before))
        adjustments.set(Adjusted(workoutId, known.made - setOfNotNull(made), known.refused + exerciseId))
        val saved = get(WORKOUT, workoutId)?.data
        undo.set(WorkoutChange(workoutId, "Kept ${(made ?: adjustment(before, exerciseId))?.from ?: "the weight"}") {
            if (get(WORKOUT, workoutId)?.data != saved) return@WorkoutChange
            adjustments.set(known.copy(made = known.made - setOfNotNull(made)))
            if (made != null) make(workoutId, made) { doWhenAsked(SETS_LEFT, made.title, made.why, now(), it) }
        })
    }

    /** Like the Undo of [saveChange], right after swaps for a gym. It also marks those as undone on the page that lists what the app changed. */
    private fun Reader.undoSwapsTo(workoutId: String, before: Workout, text: String, known: GymSwapMemory.State, undo: Undo) {
        val saved = get(WORKOUT, workoutId)?.data
        val swaps = automaticChanges(now().toLocalDate(), 1, GYM_SWAPS).firstOrNull()?.id
        undo.set(WorkoutChange(workoutId, text) {
            if (get(WORKOUT, workoutId)?.data != saved) return@WorkoutChange
            swaps?.let { undoAutomatic(it, now()) }
            change(WORKOUT, workoutId, before)
            gymSwaps.set(known)
        })
    }

    /** Marks a set as done with the numbers it has. Does nothing when it is done already or has none. */
    fun tick(workoutId: String, setId: String) = change(workoutId, "Set logged") { it.tick(setId, now()) }

    /**
     * Ends a workout. One that was left open ends at its last set.
     *
     * @param keep what to change in the program from now on.
     * @param rests the titles of the changed rest times the owner agreed to.
     */
    internal fun finish(workoutId: String, name: String, note: String?, keep: List<ProgramChange>, rests: Set<String> = emptySet(), then: () -> Unit) = save<Unit>({ then() }) { undo ->
        // A double tap must not keep the same changes twice.
        val workout = get(WORKOUT, workoutId)?.data?.takeIf { it.endedAt == null } ?: return@save
        val now = now()
        change(WORKOUT, workoutId, workout.copy(name = name, note = note, endedAt = endOf(workout, now)).startedInTime())
        val program = programs(now.toLocalDate()).firstOrNull { it.data.programId == workout.programId }?.data
        if (keep.isNotEmpty() && program != null) saveProgram(program.with(keep, workout.routineId), now.toLocalDate())
        changeRests(workoutId, workout, rests, now)
        undo.set(null)
    }

    /** Takes back the end of a workout. Not while another one is going on. */
    internal fun goOn(workoutId: String) = save<Unit>({}) { undo ->
        val workout = get(WORKOUT, workoutId)?.data ?: return@save
        if (workoutInProgress() == null) change(WORKOUT, workoutId, workout.copy(endedAt = null))
        undo.set(null)
    }

    internal fun delete(workoutId: String, then: () -> Unit) = save<Unit>({ then() }) { undo ->
        val workout = get(WORKOUT, workoutId) ?: return@save
        delete(WORKOUT, workoutId)
        undo.set(WorkoutChange(workoutId, "Deleted ${workout.data.name}", deleted = true) {
            if (get(WORKOUT, workoutId) == null) undoDelete(WORKOUT, workout)
        })
    }

    fun undo() {
        val change = lastChange ?: return
        save<Unit>({}) { undo ->
            change.revert(this)
            undo.set(null)
        }
    }

    fun forget(change: WorkoutChange) {
        if (lastChange === change) lastChange = null
    }

    fun forgetFailure() {
        failure = null
    }

    /** What the owner can take back after a save. Without a call to [set], that stays what it was. */
    private class Undo {
        var isSet = false
            private set
        var change: WorkoutChange? = null
            private set

        fun set(change: WorkoutChange?) {
            this.change = change
            isSet = true
        }
    }

    /** Wait for the job when nothing else keeps the app awake. [then] isn't called when the save failed. The last change then stays undoable. */
    private fun <T> save(then: (T) -> Unit, block: Editor.(Undo) -> T): Job = scope.launch {
        oneAtATime.withLock {
            failure = null
            val undo = Undo()
            runCatching { store.edit { block(undo) } }.onSuccess {
                if (undo.isSet) lastChange = undo.change
                then(it)
            }.onFailure { failure = "That didn't save. Nothing was changed." }
        }
    }

    companion object {
        private val one = OnePerApp { app -> WorkoutLog(LabStore.of(app), ExerciseLibrary.of(app), TakenToday(app), Adjustments.of(app), GymSwapMemory.of(app)) }

        /** The app's one workout log. */
        fun of(context: Context): WorkoutLog = one.of(context)
    }
}
