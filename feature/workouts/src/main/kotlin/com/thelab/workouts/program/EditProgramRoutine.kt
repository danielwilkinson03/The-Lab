package com.thelab.workouts.program

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.thelab.core.Navigator
import com.thelab.core.data.Program
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.workouts.library.ExercisePicker

/** One workout of the program: its name, its days and its exercises. */
@Composable
internal fun RoutinePage(page: Page.OneRoutine, draft: Draft, onBack: () -> Unit) {
    val routine = draft.routine(page.routineId) ?: return
    val program = draft.program
    var reordered by rememberSaveable { mutableStateOf(false) }
    LabScreen(
        title = routine.name.ifBlank { "Workout" },
        onBack = onBack,
        bottom = { LabButton("Add exercises", onClick = { draft.page = Page.AddExercises(routine.id) }) },
    ) {
        PlanTextField("Name", routine.name, { draft.change(routine.copy(name = it)) })
        if (program.order == Program.Order.WEEKDAYS) {
            LabCard(title = "Days") {
                val days = List(7) { draft.opened.weekStart.day.plus(it.toLong()) }
                LabChips(days, routine.weekdays, { it.short }, { day ->
                    draft.change(routine.copy(weekdays = if (day in routine.weekdays) routine.weekdays - day else routine.weekdays + day))
                })
            }
            if (program.cycleWeeks > 1) {
                LabCard(title = "Week") {
                    LabChips(listOf(null) + (1..program.cycleWeeks), setOf(routine.week), { if (it == null) "Every week" else "Week $it" }, { draft.change(routine.copy(week = it)) })
                }
            }
        }
        LabCard(title = "Exercises") {
            if (routine.exercises.isEmpty()) LabHint("None yet")
            routine.exercises.forEachIndexed { i, exercise ->
                PlanRow(
                    title = exercise.exercise.name,
                    details = listOfNotNull(exercise.setsText(draft.opened.unit), routine.supersetText(exercise), exercise.note),
                    onOpen = { draft.page = Page.OneExercise(routine.id, exercise.id) },
                    isFirst = i == 0,
                    isLast = i == routine.exercises.lastIndex,
                    reordered = reordered,
                    onMove = { down -> draft.change(routine.withExerciseMoved(i, down)) },
                )
            }
            ReorderButton(routine.exercises.size, reordered) { reordered = it }
        }
        UndoButton(draft)
        PlanTextField("Note (optional)", routine.note.orEmpty(), { draft.change(routine.copy(note = it.ifEmpty { null })) }, oneLine = false)
        LabSecondaryButton("Copy this workout", onClick = {
            draft.change(program.withCopyOf(routine.id))
            onBack()
        })
        LabSecondaryButton("Remove this workout", onClick = {
            draft.takeOut(routine.name.ifBlank { "the workout" }, program.without(routine.id))
            onBack()
        })
    }
}

/** Stays open, so that a whole workout can be put together in one go. */
@Composable
internal fun AddExercisesPage(page: Page.AddExercises, draft: Draft, navigator: Navigator, onBack: () -> Unit) {
    var added by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    ExercisePicker(
        title = "Add exercises",
        navigator = navigator,
        onBack = onBack,
        onPick = {
            draft.change(draft.program.withExerciseAdded(page.routineId, it))
            added = ArrayList(added + it.exercise.name)
        },
        several = true,
        bottom = {
            if (added.isNotEmpty()) {
                LabHint("Added: ${added.takeLast(3).reversed().joinToString()}${if (added.size > 3) " and ${added.size - 3} more" else ""}")
                LabButton("Done", onClick = onBack)
            } else {
                LabHint("Tap each exercise you want, in order.")
            }
        },
    )
}
