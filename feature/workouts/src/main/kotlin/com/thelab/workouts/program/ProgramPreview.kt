package com.thelab.workouts.program

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.data.Exercise
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.Program
import com.thelab.core.data.ProposedChange
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.lighterWeeks
import com.thelab.core.data.preferences
import com.thelab.core.data.weekOn
import com.thelab.core.ui.LabHint
import com.thelab.workouts.advice.text
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.library.label
import com.thelab.workouts.library.muscleText
import java.time.LocalDate

/*
 * A program Claude suggests, next to how it is now. Whatever approving it would change must be readable here, because
 * this is all the owner sees before saying yes.
 */

/** [before] is `null` for something new, and the same as [after] for what stays. */
internal data class Difference(val label: String, val before: String?, val after: String) {
    val isChange get() = before != after
}

/** Only one of the two is `null`: [new] when it goes away, [old] when it is added. */
internal data class ExerciseDifference(val new: PlannedExercise?, val old: PlannedExercise?, val movedFrom: String?, val lines: List<Difference>) {
    val isChange get() = new == null || old == null || movedFrom != null || lines.any { it.isChange }
}

internal data class RoutineDifference(val new: Routine?, val old: Routine?, val lines: List<Difference>, val exercises: List<ExerciseDifference>)

/** @property program lines about the program as a whole. */
class ProgramPreview internal constructor(
    val name: String,
    internal val isNew: Boolean,
    internal val program: List<Difference>,
    internal val routines: List<RoutineDifference>,
    internal val follow: String?,
    internal val newExercises: List<Exercise>,
)

/** What [change] would do on [today]. Names come from the library, so that a renamed exercise has its new name. */
fun Reader.programPreview(library: ExerciseLibrary, change: ProposedChange.SetProgram, today: LocalDate): ProgramPreview {
    val new = withLibrary(library, change.program)
    val old = change.now?.let { withLibrary(library, it) }
    val (unit, weekStart) = preferences().let { it.weightUnit to it.weekStartsOn }
    val lighter = lighterWeeks()
    fun Program.week() = if (cycleWeeks > 1) "week ${weekOn(today, weekStart, lighter)} of $cycleWeeks" else "no cycle"
    val follow = when {
        !change.follow -> null
        change.following == null || change.following?.programId == new.programId -> "You start following it."
        else -> "You start following it instead of ${change.following?.name}."
    }
    return ProgramPreview(
        name = old?.name ?: new.name,
        isNew = old == null,
        program = listOf(
            Difference("Name", old?.name, new.name),
            Difference("Order", old?.orderText, new.orderText),
            Difference("Cycle", old?.week(), new.week()),
            Difference("Put away", old?.archived?.yesNo, new.archived.yesNo),
            Difference("Workouts", old?.names { it.id }, new.names { it.id }),
        ).filter { if (old == null) it.label == "Order" || it.label == "Cycle" && new.cycleWeeks > 1 else it.isChange },
        routines = differences(new, old, unit),
        follow = follow,
        newExercises = change.newExercises.values.toList(),
    )
}

private val Boolean.yesNo get() = if (this) "yes" else "no"

private val Program.orderText get() = if (order == Program.Order.NEXT_IN_LINE) "next in line, whenever you train" else "fixed days"

private fun Program.names(id: (Routine) -> String) = routines.distinctBy(id).joinToString { it.name }.ifEmpty { "none" }

internal fun differences(new: Program, old: Program?, unit: WeightUnit): List<RoutineDifference> {
    val oldRoutines = old?.routines.orEmpty()
    val oldPlaces = oldRoutines.flatMap { routine -> routine.exercises.map { it.id to (routine to it) } }.toMap()
    val kept = new.routines.flatMap { it.exercises }.map { it.id }.toSet()
    val fixedDays = new.order == Program.Order.WEEKDAYS
    val changed = new.routines.map { routine ->
        val before = oldRoutines.find { it.id == routine.id }
        val exercises = routine.exercises.map { exercise ->
            val (place, was) = oldPlaces[exercise.id] ?: (null to null)
            ExerciseDifference(exercise, was, place?.name?.takeIf { place.id != routine.id }, lines(routine, exercise, place, was, unit))
        }
        val gone = before?.exercises.orEmpty().filter { it.id !in kept }.map { ExerciseDifference(null, it, null, emptyList()) }
        val stayed = routine.exercises.filter { e -> before?.exercises.orEmpty().any { it.id == e.id } }
        val stayedBefore = before?.exercises.orEmpty().filter { e -> stayed.any { it.id == e.id } }
        // Where someone expects it: what stays keeps its order, and what is added comes last.
        val expected = stayedBefore.map { it.id } + routine.exercises.map { it.id }.filter { id -> stayed.none { it.id == id } }
        RoutineDifference(
            new = routine,
            old = before,
            lines = listOfNotNull(
                before?.let { Difference("Name", it.name, routine.name) },
                Difference("Days", before?.takeIf { old?.order == new.order }?.whenText(), routine.whenText()).takeIf { fixedDays },
                Difference("Order", before?.exercises.orEmpty().joinToString { it.exercise.name }, routine.exercises.joinToString { it.exercise.name })
                    .takeIf { before != null && routine.exercises.map { it.id } != expected },
            ).filter { it.isChange },
            exercises = exercises + gone,
        )
    }
    val gone = oldRoutines.filter { was -> new.routines.none { it.id == was.id } }.map { RoutineDifference(null, it, emptyList(), emptyList()) }
    return changed + gone
}

private fun lines(routine: Routine, new: PlannedExercise, oldRoutine: Routine?, old: PlannedExercise?, unit: WeightUnit): List<Difference> {
    fun PlannedExercise.sets() = setsText(unit).replace("\n", ", ")
    fun PlannedExercise.rest() = restS?.let(::timeText) ?: "as usual"
    fun PlannedExercise.rule() = progression?.text(unit) ?: "your usual rule"
    return listOf(
        Difference("Exercise", old?.exercise?.name, new.exercise.name),
        Difference("Sets", old?.sets(), new.sets()),
        Difference("Rest", old?.rest(), new.rest()),
        Difference("Superset", old?.let { oldRoutine?.supersetText(it).withoutLabel() }, routine.supersetText(new).withoutLabel()),
        Difference("Next weights", old?.rule(), new.rule()),
    )
}

private fun String?.withoutLabel() = this?.removePrefix("Superset ") ?: "none"

@Composable
fun ProgramPreviewText(preview: ProgramPreview) {
    Text(preview.name, style = MaterialTheme.typography.titleLarge)
    LabHint(if (preview.isNew) "A new program. Your other programs stay as they are." else "From today on. Workouts you did stay as they are.")
    preview.follow?.let { Text(it) }
    preview.program.forEach { Line(it) }
    if (preview.routines.isEmpty()) LabHint("Nothing in it yet")
    preview.routines.forEach { RoutineText(it, isNewProgram = preview.isNew) }
    NewExercisesText(preview.newExercises)
}

/** Exercises that a suggestion adds to the owner's list, with everything that is saved about them. */
@Composable
internal fun NewExercisesText(exercises: List<Exercise>) {
    if (exercises.isEmpty()) return
    Text("New in your list of exercises", Modifier.padding(top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    exercises.forEach {
        Column(Modifier.padding(top = 4.dp).semantics(mergeDescendants = true) {}) {
            Text(it.name, style = MaterialTheme.typography.bodyLarge)
            LabHint(listOf(it.muscleText(), it.equipment.label.lowercase(), it.tracking.label.lowercase()).joinToString(" · "))
        }
    }
}

@Composable
internal fun RoutineText(routine: RoutineDifference, isNewProgram: Boolean) {
    val status = when {
        routine.new == null -> "Removed: "
        routine.old == null && !isNewProgram -> "New: "
        else -> ""
    }
    Text(
        text = status + (routine.old ?: routine.new)?.name,
        modifier = Modifier.padding(top = 12.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
    routine.lines.forEach { Line(it) }
    val (changes, same) = routine.exercises.partition { it.isChange }
    changes.forEach { ExerciseText(it, isNewRoutine = routine.old == null) }
    if (same.isNotEmpty()) LabHint("Stays the same: ${same.joinToString { it.new?.exercise?.name.orEmpty() }}")
    if (routine.new != null && routine.exercises.isEmpty()) LabHint("No exercises yet")
}

@Composable
private fun ExerciseText(exercise: ExerciseDifference, isNewRoutine: Boolean) {
    val (new, old) = exercise.new to exercise.old
    Column(Modifier.padding(top = 4.dp).semantics(mergeDescendants = true) {}) {
        val status = when {
            new == null -> "Removed: "
            old == null && !isNewRoutine -> "Added: "
            else -> ""
        }
        Text(status + (old ?: new)?.exercise?.name, style = MaterialTheme.typography.bodyLarge)
        exercise.movedFrom?.let { LabHint("Moved from $it") }
        when {
            new == null -> Unit
            // Nothing to compare with, so only what is out of the ordinary.
            old == null -> {
                val usual = setOf("as usual", "none", "your usual rule")
                exercise.lines.filter { it.label != "Exercise" && it.after !in usual }.forEach { Line(it) }
            }
            else -> {
                exercise.lines.filter { it.isChange }.forEach { Line(it) }
                if (old.exerciseId != new.exerciseId) new.note?.let { LabHint("Your note stays: $it") }
            }
        }
    }
}

@Composable
internal fun Line(line: Difference) {
    val changes = line.before != null && line.isChange
    LabHint(
        "${line.label}: ${if (changes) "${line.before} → " else ""}${line.after}",
        Modifier.semantics { if (changes) contentDescription = "${line.label}: from ${line.before} to ${line.after}" },
    )
}
