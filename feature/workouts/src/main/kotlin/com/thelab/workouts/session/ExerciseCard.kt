package com.thelab.workouts.session

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thelab.core.Navigator
import com.thelab.core.data.Record
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.isCardio
import com.thelab.core.isShown
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabMenuItem
import com.thelab.core.ui.changing
import com.thelab.core.ui.popsWhen
import com.thelab.core.ui.rememberNewRows
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.Plates
import com.thelab.workouts.R
import com.thelab.workouts.advice.AdviceLine
import com.thelab.workouts.demo.rememberDemo
import com.thelab.workouts.gym.PLATES_PART
import com.thelab.workouts.gym.loadsIn
import com.thelab.workouts.gym.rememberWarmUps
import com.thelab.workouts.gym.withWarmUps

/** One exercise of a workout with all its sets, and everything that can be changed about it. */
@Composable
internal fun ExerciseCard(
    exercise: WorkoutExercise,
    record: Record<Workout>,
    unit: WeightUnit,
    lastTime: LastTime?,
    ownNote: String?,
    next: String?,
    editing: String?,
    editedField: SetField,
    navigator: Navigator,
    onEdit: (WorkoutSet, SetField) -> Unit,
    onCheck: (WorkoutSet) -> Unit,
    onMenu: () -> Unit,
) {
    val log = rememberWorkoutLog()
    val today = rememberToday()
    val aim = exercise.sharedAim(unit)
    LabCard(exercise.exercise.name, actions = { ExerciseMenu(exercise, record, unit, navigator, onMenu) }) {
        val partners = record.data.exercises.filter { exercise.superset != null && it.superset == exercise.superset && it.id != exercise.id }
        if (partners.isNotEmpty()) LabHint("Superset with ${partners.joinToString(" and ") { it.exercise.name }}")
        aim?.let { Text(it) }
        ownNote?.let { LabHint("Your note: $it") }
        exercise.note?.let { LabHint("Note: $it") }
        lastTime?.let { LabHint(it.text(exercise.exercise.tracking, unit, today)) }
        AdviceLine(exercise, record)
        val newRow = rememberNewRows(exercise.sets.map { it.id })
        for (set in exercise.sets) key(set.id) {
            Box(newRow(set.id)) {
                SetRow(exercise, set, unit, aim == null, isNext = set.id == next, isEditing = set.id == editing, editedField, onEdit = { onEdit(set, it) }, onCheck = { onCheck(set) })
            }
        }
        Row {
            TextButton(onClick = { log.change(record.id, "Added a set to ${exercise.exercise.name}") { it.addSet(exercise.id) } }, Modifier.heightIn(min = 48.dp)) {
                Text("Add set")
            }
            if (rememberDemo(exercise.exerciseId) != null) {
                TextButton(
                    onClick = {
                        // Keeps what was typed.
                        onMenu()
                        navigator.open(ExerciseInfo(exercise.exerciseId))
                    },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Show me how to do ${exercise.exercise.name}" },
                ) {
                    Text("Show me how")
                }
            }
        }
    }
}

/** The number to type first for a set that can't be logged yet. */
internal fun WorkoutExercise.firstMissing(set: WorkoutSet): SetField = if (isCardio) SetField.MINUTES else when (exercise.tracking) {
    Tracking.WEIGHT_REPS -> if (set.weightG == null) SetField.WEIGHT else SetField.REPS
    Tracking.BODYWEIGHT_REPS -> SetField.REPS
    Tracking.TIME -> SetField.MINUTES
    Tracking.DISTANCE_TIME -> SetField.DISTANCE
}

/** Tapping a number changes it. The large tick marks the set as done, and takes that back. */
@Composable
private fun SetRow(
    exercise: WorkoutExercise, set: WorkoutSet, unit: WeightUnit, showAim: Boolean, isNext: Boolean, isEditing: Boolean, editedField: SetField,
    onEdit: (SetField) -> Unit, onCheck: () -> Unit,
) {
    val name = exercise.nameOf(set)
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(isNext, isEditing, editedField) {
        // What is at the bottom of the screen changes at the same moment, and has to get its new height first.
        repeat(2) { withFrameNanos {} }
        if (isNext || isEditing) view.bringIntoView()
    }
    Column(Modifier.bringIntoViewRequester(view).padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            val label = when (set.type) {
                SetType.WORKING -> name.removePrefix("set ")
                SetType.WARM_UP -> "Warm"
                SetType.DROP -> "Drop"
                SetType.REST_PAUSE -> "R-P"
            }
            Text(label, Modifier.width(48.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1)
            for ((field, text) in exercise.boxes(set, unit)) {
                NumberBox(text, "${field.name.lowercase().replaceFirstChar(Char::uppercase)} of $name: $text", isEditing && field == editedField.box, Modifier.weight(1f)) { onEdit(field) }
            }
            CheckButton(set.doneAt != null, isNext, "$name of ${exercise.exercise.name}", onCheck)
        }
        val aim = set.plan?.aim(unit)?.takeIf { showAim }?.let { "Plan: $it" }
        val rir = set.rirTenths?.let { "${rirText(it)} in reserve" }
        val speed = if (exercise.isCardio) set.speedText(unit) else null
        listOfNotNull(aim, rir, speed).joinToString(" · ").ifEmpty { null }?.let { LabHint(it, Modifier.padding(start = 56.dp)) }
    }
}

/** Minutes and seconds are typed apart, but show as one time. */
private val SetField.box get() = if (this == SetField.SECONDS) SetField.MINUTES else this

/** The numbers of a set as they show in its row. */
private fun WorkoutExercise.boxes(set: WorkoutSet, unit: WeightUnit): List<Pair<SetField, String>> {
    val bodyweight = exercise.tracking == Tracking.BODYWEIGHT_REPS
    val weight = SetField.WEIGHT to (set.weightG?.takeIf { !bodyweight || it != 0L }?.let { unit.loadText(it, bodyweight) } ?: if (bodyweight) "Body" else "– ${unit.label}")
    val time = SetField.MINUTES to (set.seconds?.let(::timeText) ?: "–:––")
    val distance = SetField.DISTANCE to (set.distanceCm?.let { distanceText(it, unit) } ?: "– ${DistanceUnit.choices(unit).first().label}")
    if (isCardio) {
        val machine = cardioFields(exerciseId, exercise).mapNotNull { field ->
            when (field) {
                SetField.INCLINE -> "${set.inclineTenths?.let(::tenthsText) ?: "–"}%".takeIf { set.inclineTenths != null || set.levelTenths == null }
                SetField.LEVEL -> "Lvl ${set.levelTenths?.let(::tenthsText) ?: "–"}".takeIf { set.levelTenths != null || set.inclineTenths == null }
                else -> null
            }?.let { field to it }
        }
        // A machine can have either one, and four numbers next to each other get too small. Tapping any opens all of them.
        return listOfNotNull(weight.takeIf { set.weightG != null }, time, distance.takeIf { exercise.tracking == Tracking.DISTANCE_TIME }) + if (set.inclineTenths == null && set.levelTenths == null) machine.take(1) else machine
    }
    return when (exercise.tracking) {
        Tracking.WEIGHT_REPS, Tracking.BODYWEIGHT_REPS -> listOf(weight, SetField.REPS to (set.reps?.let { if (it == 1L) "1 rep" else "$it reps" } ?: "– reps"))
        Tracking.TIME -> listOfNotNull(weight.takeIf { set.weightG != null }, time)
        Tracking.DISTANCE_TIME -> listOfNotNull(weight.takeIf { set.weightG != null }, distance, time)
    }
}

@Composable
private fun NumberBox(text: String, description: String, isEditing: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.semantics {
            contentDescription = description
            role = Role.Button
            selected = isEditing
        },
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(if (isEditing) 2.dp else 1.dp, changing(MaterialTheme.colorScheme.run { if (isEditing) primary else outline })),
    ) {
        Box(Modifier.heightIn(min = 52.dp).padding(horizontal = 8.dp), Alignment.Center) {
            // As large as fits, to be read from a bench.
            val style = MaterialTheme.typography.titleLarge
            Text(text, style = style, autoSize = TextAutoSize.StepBased(12.sp, style.fontSize), maxLines = 1)
        }
    }
}

@Composable
private fun CheckButton(done: Boolean, isNext: Boolean, set: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = Modifier.popsWhen(done).size(56.dp).semantics {
            contentDescription = if (done) "Take back $set" else "Log $set"
            role = Role.Button
        },
        shape = MaterialTheme.shapes.small,
        color = changing(if (done) colors.primary else colors.surfaceContainerLow),
        // Stays while the color changes, or the box would be gone for a moment.
        border = BorderStroke(if (isNext) 3.dp else 1.dp, changing(if (done || isNext) colors.primary else colors.outline)),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = changing(if (done) colors.onPrimary else colors.outline))
        }
    }
}

/** Everything that can be changed about an exercise for today. The finish page offers to keep it in the program. */
@Composable
private fun ExerciseMenu(exercise: WorkoutExercise, record: Record<Workout>, unit: WeightUnit, navigator: Navigator, onOpen: () -> Unit) {
    val log = rememberWorkoutLog()
    val name = exercise.exercise.name
    val workout = record.data
    var open by remember { mutableStateOf(false) }
    var writing by rememberSaveable(exercise.id) { mutableStateOf(false) }

    fun change(text: String, change: (Workout) -> Workout) = log.change(record.id, text) { change(it) }

    Box {
        LabIconButton(R.drawable.ic_more, "Change $name", onClick = {
            onOpen()
            open = true
        })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun item(text: String, @DrawableRes icon: Int, onClick: () -> Unit) = LabMenuItem(text, icon, onClick = {
                open = false
                onClick()
            })
            item("Swap for another exercise", LabIcons.swap) { navigator.open(PickExercise(record.id, exercise.id)) }
            if (isShown(PLATES_PART) && workout.gymId != null && workout.endedAt == null && exercise.sets.any { it.doneAt == null }) {
                item("Not at this gym", LabIcons.place) { log.notAtThisGym(record.id, exercise.id, orElse = { navigator.open(PickExercise(record.id, exercise.id)) }) }
            }
            val warmUps = rememberWarmUps(exercise, record)
            if (warmUps != null) {
                item("Add warm-ups: $warmUps", LabIcons.burned) { log.change(record.id, "Added warm-ups to $name") { withWarmUps(it, exercise.id) } }
            }
            if (isShown(PLATES_PART) && !exercise.isCardio) {
                item("Plates and warm-ups", LabIcons.plates) {
                    val weight = (exercise.sets.firstOrNull { it.doneAt == null && it.type == SetType.WORKING } ?: exercise.sets.lastOrNull())?.weightG
                    navigator.open(Plates(workout.gymId, exercise.exerciseId, weight?.takeIf { it > 0 }))
                }
            }
            item("Add a warm-up set", LabIcons.burned) { change("Added a warm-up to $name") { it.addWarmUp(exercise.id) } }
            if (!exercise.isCardio) item("Add a drop set", LabIcons.drop) { log.change(record.id, "Added a drop set to $name") { it.addDrop(exercise.id, loadsIn(exercise, it.gymId)) } }
            item(if (exercise.note == null) "Add a note" else "Change the note", LabIcons.note) { writing = true }
            if (exercise.superset != null) {
                item("Take out of the superset", LabIcons.unlink) { change("$name is no longer in a superset") { it.leaveSuperset(exercise.id) } }
            }
            workout.nextTo(exercise.id)?.let { other ->
                item("Superset with ${other.exercise.name}", LabIcons.link) { change("Superset with ${other.exercise.name}") { it.joinNext(exercise.id) } }
            }
            if (workout.canMove(exercise.id, down = false)) item("Move up", LabIcons.up) { change("Moved $name up") { it.move(exercise.id, down = false) } }
            if (workout.canMove(exercise.id, down = true)) item("Move down", LabIcons.down) { change("Moved $name down") { it.move(exercise.id, down = true) } }
            item("About this exercise", LabIcons.info) { navigator.open(ExerciseInfo(exercise.exerciseId)) }
            item("Remove from this workout", LabIcons.delete) { change("Removed $name") { it.removeExercise(exercise.id) } }
        }
    }
    if (writing) {
        NoteDialog(name, exercise.note, onClose = { writing = false }) { note ->
            change("Changed the note of $name") { workout -> workout.changeExercise(exercise.id) { it.copy(note = note) } }
        }
    }
}

@Composable
private fun NoteDialog(name: String, note: String?, onClose: () -> Unit, onSave: (String?) -> Unit) {
    var text by rememberSaveable { mutableStateOf(note.orEmpty()) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Note for $name") },
        text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().semantics { contentDescription = "Note" }) },
        confirmButton = {
            TextButton(onClick = {
                onSave(text.trim().ifEmpty { null })
                onClose()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
