package com.thelab.workouts.session

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.thelab.core.Navigator
import com.thelab.core.data.AutoMode
import com.thelab.core.data.Best
import com.thelab.core.data.Record
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.doneSets
import com.thelab.core.data.goesOn
import com.thelab.core.data.modeOf
import com.thelab.core.data.newRecords
import com.thelab.core.data.preferences
import com.thelab.core.isShown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabSwitchRow
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.SEND_TO_FRIENDS
import com.thelab.core.ui.SHARE_CARDS_PART
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.clubs.CLUBS_PART
import com.thelab.workouts.clubs.NewClubsCard
import com.thelab.workouts.clubs.Standing
import com.thelab.workouts.clubs.newClubs
import com.thelab.workouts.easier.EASIER_HINT
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import com.thelab.workouts.history.Line
import com.thelab.workouts.history.recordText
import com.thelab.workouts.share.ShareWorkout
import com.thelab.workouts.timebox.TimeLimits
import com.thelab.workouts.timer.REST_TIMER_PART
import com.thelab.workouts.timer.REST_TIMES
import com.thelab.workouts.timer.RefusedRests
import com.thelab.workouts.timer.RestSuggestion
import com.thelab.workouts.timer.restSuggestions

private class Ending(val workout: Record<Workout>?, val changes: List<ProgramChange>, val records: Map<String, List<Best>>, val unit: WeightUnit, val rests: List<RestSuggestion>, val changesRests: Boolean, val clubs: List<Standing>)

/** Sums up a workout, asks what to keep in the program, and ends it. */
@Composable
internal fun FinishScreen(key: FinishWorkout, navigator: Navigator) {
    val log = rememberWorkoutLog()
    val today = rememberToday()
    val id = key.workoutId
    // What was left out only to save time says nothing about the program.
    val onlyForTime = TimeLimits.of(LocalContext.current).of(id)?.differences.orEmpty()
    val gymSwaps = GymSwapMemory.of(LocalContext.current)
    val refused = RefusedRests.of(LocalContext.current)
    val clubsShown = isShown(CLUBS_PART)
    val maxShown = isShown(ESTIMATED_MAX_PART)
    val saved = rememberSaved(id, today, clubsShown, maxShown) {
        val workout = get(WORKOUT, id)
        Ending(
            workout, workout?.let { programChanges(it.data, today, gymSwaps.now.value.swaps) }.orEmpty().filter { it.text !in onlyForTime }, workout?.let { newRecords(id, it.data) }.orEmpty(), preferences().weightUnit,
            workout?.let { restSuggestions(id, it.data, today) { title -> refused.has(title, today) } }.orEmpty(), modeOf(REST_TIMES) == AutoMode.DO_IT,
            workout?.takeIf { clubsShown }?.let { newClubs(it, maxShown) }.orEmpty(),
        )
    }

    fun leave() {
        navigator.close(key)
        navigator.close(DoWorkout(id))
    }

    val workout = saved.value?.workout?.data
    if (workout == null) {
        return LabScreen("Finish workout", onBack = navigator::back) {
            if (saved.unreadable) LabUnreadable()
            if (saved.value != null) LabHint("This workout was deleted.")
        }
    }
    val changes = saved.value!!.changes
    var name by rememberSaveable { mutableStateOf(workout.name) }
    var note by rememberSaveable { mutableStateOf(workout.note.orEmpty()) }
    // By text, because that is what the owner agreed to. A change that isn't there any more is simply not kept.
    var keep by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // Those that differ from how they start: on when the app may change it by itself, and otherwise off.
    var flipped by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val rests = if (isShown(REST_TIMER_PART)) saved.value!!.rests else emptyList()
    fun startsOn(rest: RestSuggestion) = saved.value!!.changesRests && rest.planId == null
    fun isOn(rest: RestSuggestion) = startsOn(rest) != (rest.title in flipped)
    val done = workout.doneSets.isNotEmpty()
    val newName = name.trim().ifEmpty { UNPLANNED_NAME }
    val newNote = note.trim().ifEmpty { null }

    /** Before leaving this page, so that what was typed isn't lost. */
    fun keepTyped() {
        if (newName != workout.name || newNote != workout.note) log.change(id, "Changed the name or note") { it.copy(name = newName, note = newNote) }
    }

    fun goBack() {
        keepTyped()
        navigator.close(key)
    }
    InsteadOfLeaving { goBack() }
    BackHandler { goBack() }

    LabScreen(
        title = "Finish workout",
        onBack = { goBack() },
        bottom = {
            ProblemLine()
            if (done) {
                LabButton("Finish", onClick = {
                    val (wanted, left) = rests.partition(::isOn)
                    log.finish(id, newName, newNote, changes.filter { it.text in keep }, wanted.map { it.title }.toSet()) {
                        refused.add(left.map { it.title }, today)
                        leave()
                    }
                })
            }
        },
    ) {
        LabCard(title = workout.name) {
            Text("${workout.doneText()} in ${lengthText(workout.at, endOf(workout, now()))}")
            if (workout.easier) LabHint(EASIER_HINT)
            val skipped = workout.exercises.sumOf { exercise -> exercise.sets.count { it.doneAt == null && !it.type.goesOn } }
            if (!done) LabHint("No set is ticked off yet, so there is nothing to finish. Go back to log one, or delete this workout.")
            else if (skipped > 0) LabHint(if (skipped == 1) "1 set wasn't done and won't count." else "$skipped sets weren't done and won't count.")
        }
        val records = saved.value!!.records.mapValues { (_, bests) -> bests.filter { it != Best.ESTIMATED_MAX || maxShown } }
        if (records.values.any { it.isNotEmpty() }) {
            LabCard(title = "New records") {
                for ((exercise, set) in workout.doneSets) for (best in records[set.id].orEmpty()) {
                    val tracking = exercise.exercise.tracking
                    Line(exercise.exercise.name, set.text(tracking, saved.value!!.unit), hint = best.recordText(tracking, set).replaceFirstChar(Char::uppercase))
                }
            }
        }
        if (saved.value!!.clubs.isNotEmpty()) NewClubsCard(saved.value!!.clubs)
        if (done && isShown(SHARE_CARDS_PART)) LabSecondaryButton(SEND_TO_FRIENDS, {
            keepTyped()
            navigator.open(ShareWorkout(id))
        }, icon = LabIcons.share)
        if (done && changes.isNotEmpty()) {
            LabCard(title = "Keep for next time?") {
                LabHint("You did this differently from your program. What you turn on changes the program from now on. The rest was just for today.")
                for (change in changes) {
                    LabSwitchRow(change.text, change.text in keep, { on -> keep = if (on) keep + change.text else keep - change.text })
                }
            }
        }
        if (rests.isNotEmpty()) {
            LabCard(title = "Rest times") {
                LabHint(if (rests.any(::startsOn)) "What is on changes when you finish. Turn it off to keep your rest as it is." else "Turn on what you want to change from now on.")
                for (rest in rests) {
                    LabSwitchRow(
                        "${rest.name}: ${timeText(rest.to)} instead of ${timeText(rest.from)}", isOn(rest),
                        { flipped = if (rest.title in flipped) flipped - rest.title else flipped + rest.title },
                        description = if (rest.planId != null) "${rest.why} Your program sets this one, so it changes there." else rest.why,
                    )
                }
            }
        }
        if (done) {
            val sentences = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
            if (workout.routineId == null) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, keyboardOptions = sentences)
            }
            OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Note (optional)") }, keyboardOptions = sentences)
        }
        LabSecondaryButton("Delete this workout", onClick = { log.delete(id) { leave() } })
    }
}
