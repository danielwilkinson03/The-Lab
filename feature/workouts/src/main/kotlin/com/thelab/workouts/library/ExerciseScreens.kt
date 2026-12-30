package com.thelab.workouts.library

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.EXERCISE
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Editor
import com.thelab.core.data.Exercise
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.LabStore
import com.thelab.core.data.preferences
import com.thelab.core.data.WeightUnit
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.player.Demo
import com.thelab.workouts.EditExercise
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.Exercises
import com.thelab.workouts.advice.AdviceCard
import com.thelab.workouts.demo.DemoCard
import com.thelab.workouts.demo.demosOf
import com.thelab.workouts.history.ExerciseHistory
import com.thelab.workouts.timer.RestCard
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

internal fun EntryProviderScope<NavKey>.libraryScreens(navigator: Navigator) {
    entry<Exercises> {
        ExercisePicker("Exercises", navigator, onBack = navigator::back, onPick = { navigator.open(ExerciseInfo(it.id)) }, picks = false)
    }
    entry<ExerciseInfo> { ExerciseInfoScreen(it, navigator) }
    entry<EditExercise> { EditExerciseScreen(it, navigator) }
}

@Composable
internal fun LibraryCard(navigator: Navigator) {
    LabCard(title = "Exercises", icon = LabIcons.book, onClick = { navigator.open(Exercises) }) {
        LabHint("Look one up, add a note such as your seat height, or make your own.")
    }
}

/** Changes one of an exercise's settings and keeps the others. */
internal fun Editor.changeSettings(exerciseId: String, change: ExerciseSettings.() -> ExerciseSettings) {
    val settings = (get(EXERCISE_SETTINGS, exerciseId)?.data ?: ExerciseSettings()).change()
    if (settings == ExerciseSettings()) clear(EXERCISE_SETTINGS, exerciseId) else set(EXERCISE_SETTINGS, exerciseId, settings)
}

private class NameTaken(name: String) : Exception("Another exercise is called “$name” now. Give that one a different name first.")

/** What the page shows. [exercise] is `null` once it was deleted. */
private data class Info(val exercise: LibraryExercise?, val settings: ExerciseSettings, val unit: WeightUnit, val demo: Demo?)

@Composable
internal fun ExerciseInfoScreen(key: ExerciseInfo, navigator: Navigator) {
    val context = LocalContext.current
    val library = ExerciseLibrary.of(context)
    val store = LabStore.of(context)
    val scope = rememberCoroutineScope()
    val id = key.exerciseId
    val saved = rememberSaved(id) { Info(library.find(this, id), get(EXERCISE_SETTINGS, id)?.data ?: ExerciseSettings(), preferences().weightUnit, demosOf(context)[id]) }
    // The owner's version that was just removed, to offer Undo even after Android closed the app.
    var removed by rememberSaveable { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun save(then: () -> Unit, change: Editor.() -> Unit) {
        scope.launch {
            val failure = runCatching { store.edit(change) }.onSuccess { then() }.exceptionOrNull()
            problem = failure?.let { (it as? NameTaken)?.message ?: "That didn't save. Nothing was changed. Try again." }
        }
    }

    val info = saved.value
    LabScreen(
        title = when {
            info == null -> "Exercise"
            info.exercise == null -> "Exercise deleted"
            else -> info.exercise.exercise.name
        },
        onBack = navigator::back,
    ) {
        if (saved.unreadable) LabUnreadable()
        problem?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        if (info == null) return@LabScreen
        val exercise = info.exercise
        if (exercise == null) LabHint("Workouts you logged with it stay as they are.")
        // Not once there is a newer version of the owner's, which this would replace.
        removed?.takeIf { exercise == null || exercise.origin == LibraryExercise.Origin.APP }?.let { json ->
            LabSecondaryButton(if (exercise == null) "Undo" else "Undo: bring back your version", onClick = {
                save({ removed = null }) {
                    val old = Json.decodeFromString(Exercise.serializer(), json)
                    if (library.otherNamed(this, old.name, id) != null) throw NameTaken(old.name)
                    set(EXERCISE, id, old)
                }
            })
        }
        if (exercise == null) return@LabScreen

        info.demo?.let { DemoCard(it, exercise.exercise.name) }
        LabCard(title = "About", icon = LabIcons.info) {
            Text(exercise.exercise.muscleText())
            LabHint("${exercise.exercise.equipment.label} · ${exercise.exercise.tracking.label.lowercase()}")
        }
        NoteCard(info.settings.note) { note ->
            save({}) { changeSettings(id) { copy(note = note) } }
        }
        RestCard(id, info.settings.restS) { seconds ->
            save({}) { changeSettings(id) { copy(restS = seconds) } }
        }
        AdviceCard(id, exercise.exercise.tracking, info.settings, info.unit, navigator) { save({}, it) }
        ExerciseHistory(id, exercise.exercise.tracking, navigator)
        LabSecondaryButton("Change this exercise", onClick = { navigator.open(EditExercise(id)) }, icon = LabIcons.edit)
        if (exercise.origin != LibraryExercise.Origin.APP) {
            LabSecondaryButton(if (exercise.origin == LibraryExercise.Origin.OWN) "Delete this exercise" else "Go back to the original", onClick = {
                save({ removed = Json.encodeToString(Exercise.serializer(), exercise.exercise) }) {
                    val original = library.original(id)
                    if (original != null && library.otherNamed(this, original.name, id) != null) throw NameTaken(original.name)
                    clear(EXERCISE, id)
                }
            })
        }
    }
}

@Composable
private fun NoteCard(saved: String?, onSave: (String?) -> Unit) {
    var text by rememberSaveable { mutableStateOf(saved.orEmpty()) }
    val typed = text.trim().ifEmpty { null }
    LabCard(title = "Your note", icon = LabIcons.note) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Such as: seat on 4, thumbs over the bar") },
        )
        if (typed != saved) LabButton("Save note", onClick = { onSave(typed) })
    }
}
