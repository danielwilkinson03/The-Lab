package com.thelab.workouts.program

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelab.core.data.Exercise
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.Program
import com.thelab.core.data.ProposedChange
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.preferences
import com.thelab.core.data.shownLoad
import com.thelab.core.ui.LabHint
import com.thelab.workouts.advice.text
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.session.asPlanned
import java.time.LocalDate

/*
 * What Claude suggests around the program, for the owner to read before saying yes: one workout, another program to
 * follow, and settings of exercises.
 */

/** A workout for one day, written out like a routine. */
class WorkoutPreview internal constructor(internal val about: List<String>, internal val workout: RoutineDifference, internal val newExercises: List<Exercise>)

fun Reader.workoutPreview(library: ExerciseLibrary, change: ProposedChange.PlanWorkout, today: LocalDate): WorkoutPreview {
    val planned = change.workout
    // A program of one routine, so that it reads the same as a suggested program.
    val routine = Routine("just-once", planned.name, planned.exercises)
    val program = withLibrary(library, Program(today, "just-once", planned.name, Program.Order.NEXT_IN_LINE, listOf(routine)))
    return WorkoutPreview(
        about = listOfNotNull(
            "For ${planned.day.asPlanned(today)}, just this once.",
            change.now?.let { "Replaces ${it.name}, which was planned for ${it.day.asPlanned(today)}." },
            change.insteadOf?.let { "Takes the place of ${it.name}. Your program goes on after it, and stays as it is." } ?: "Comes on top of your program, which stays as it is.",
        ),
        workout = differences(program, null, preferences().weightUnit).single(),
        newExercises = change.newExercises.values.toList(),
    )
}

@Composable
fun WorkoutPreviewText(preview: WorkoutPreview) {
    preview.about.forEach { LabHint(it) }
    RoutineText(preview.workout, isNewProgram = true)
    NewExercisesText(preview.newExercises)
}

@Composable
fun FollowPreviewText(change: ProposedChange.Follow) {
    val program = change.program
    Text(program?.name ?: "No program for now", style = MaterialTheme.typography.titleLarge)
    LabHint(change.following?.let { "Instead of ${it.name}, from today on. That one stays saved." } ?: "You're not following a program now.")
    program?.routines?.forEach { routine -> LabHint("${routine.name}: ${routine.exercises.joinToString { it.exercise.name }.ifEmpty { "No exercises yet" }}") }
}

/** Every value that changes, for every exercise. */
@Composable
fun SettingsPreviewText(change: ProposedChange.SetExercises, unit: WeightUnit) {
    LabHint("These hold wherever your program doesn't say something else.")
    for (exercise in change.exercises) {
        Text(exercise.name, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
        settingsLines(exercise.now, exercise.new, unit).forEach { Line(it) }
    }
}

internal fun settingsLines(now: ExerciseSettings, new: ExerciseSettings, unit: WeightUnit): List<Difference> {
    fun ExerciseSettings.max() = maxG?.let { "${unit.shownLoad(it).toPlainString()} ${unit.name.lowercase()}" } ?: "none"
    fun ExerciseSettings.goal() = goal?.let { "${unit.shownLoad(it.weightG).toPlainString()} ${unit.name.lowercase()}" } ?: "none"
    fun ExerciseSettings.rest() = restS?.let(::timeText) ?: "as usual"
    fun ExerciseSettings.suggests() = if (suggest) "on" else "off"
    fun ExerciseSettings.rule() = progression?.text(unit) ?: "the usual rule"
    return listOf(
        Difference("Max for percentages", now.max(), new.max()),
        Difference("Strength goal", now.goal(), new.goal()),
        Difference("Rest", now.rest(), new.rest()),
        Difference("Suggested weights", now.suggests(), new.suggests()),
        Difference("Next weights", now.rule(), new.rule()),
    ).filter { it.isChange }
}
