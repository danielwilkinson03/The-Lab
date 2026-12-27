package com.thelab.workouts.library

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.thelab.core.Navigator
import com.thelab.core.data.EXERCISE
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.Tracking
import com.thelab.core.data.newId
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSwitchRow
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.EditExercise
import kotlinx.coroutines.launch

/** What cardio can be logged with. */
private val TIMED = listOf(Tracking.TIME, Tracking.DISTANCE_TIME)
private const val MACHINE_HINT = "A machine also asks for its level and incline, which can stay empty."

@Composable
internal fun EditExerciseScreen(key: EditExercise, navigator: Navigator) {
    val library = ExerciseLibrary.of(LocalContext.current)
    val today = rememberToday()
    val saved = rememberSaved(key) { library.all(this, today) }
    val all = saved.value
    if (all == null) LabScreen("Exercise", onBack = navigator::back) { if (saved.unreadable) LabUnreadable() }
    else EditForm(key, library, all, navigator)
}

@Composable
private fun EditForm(key: EditExercise, library: ExerciseLibrary, all: List<LibraryExercise>, navigator: Navigator) {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    val old = all.firstOrNull { it.id == key.exerciseId }?.exercise
    // Made once, so that saving again after a failure can't add it twice.
    val id = rememberSaveable { key.exerciseId ?: newId() }
    var name by rememberSaveable { mutableStateOf(old?.name ?: key.name) }
    var mainMuscle by rememberSaveable { mutableStateOf(old?.mainMuscle) }
    var otherMuscles by rememberSaveable { mutableStateOf(ArrayList(old?.otherMuscles.orEmpty())) }
    var equipment by rememberSaveable { mutableStateOf(old?.equipment) }
    // Follows the equipment until the owner picks one.
    var pickedTracking by rememberSaveable { mutableStateOf(old?.tracking) }
    var cardio by rememberSaveable { mutableStateOf(old?.cardio ?: key.cardio) }
    val tracking = pickedTracking?.takeIf { !cardio || it in TIMED }
        ?: if (cardio) Tracking.DISTANCE_TIME else if (equipment == Equipment.BODYWEIGHT) Tracking.BODYWEIGHT_REPS else Tracking.WEIGHT_REPS
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    fun save() {
        val typed = name.trim()
        val muscle = mainMuscle
        val uses = equipment
        message = when {
            typed.isEmpty() -> "Type a name first."
            all.any { it.id != id && it.exercise.name.equals(typed, ignoreCase = true) } -> "There is already an exercise with that name."
            muscle == null -> "Pick the main muscle first."
            uses == null -> "Pick the equipment first."
            else -> null
        }
        if (message != null || muscle == null || uses == null || saving) return
        saving = true
        scope.launch {
            try {
                val new = Exercise(typed, muscle, otherMuscles - muscle, uses, tracking, cardio)
                val original = library.original(id)
                store.edit {
                    // Only a real difference is the owner's own version. Otherwise it would miss later corrections.
                    if (original != null && new.copy(otherMuscles = original.otherMuscles) == original && new.otherMuscles.toSet() == original.otherMuscles.toSet()) clear(EXERCISE, id)
                    else set(EXERCISE, id, new)
                }
                navigator.close(key)
            } catch (_: Exception) {
                message = "That didn't save. Nothing was changed. Try again."
                saving = false
            }
        }
    }

    LabScreen(
        title = if (key.exerciseId == null) "New exercise" else "Change exercise",
        onBack = navigator::back,
        bottom = {
            message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
            LabButton("Save", onClick = { save() }, enabled = !saving)
        },
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it
                message = null
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Name") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            singleLine = true,
        )
        if (key.exerciseId != null) LabHint("Workouts you already logged keep the exercise as it was.")
        // For the app's own exercises it is known already.
        if (library.original(id) == null) LabCard(title = "Kind") {
            LabSwitchRow("Cardio", cardio, { cardio = it }, description = "Counts as time and distance, not as sets for a muscle.")
        }
        LabCard(title = "Equipment") {
            LabChips(Equipment.entries, setOfNotNull(equipment), { it.label }, {
                equipment = it
                message = null
            })
        }
        LabCard(title = "Main muscle") {
            LabChips(Muscle.entries, setOfNotNull(mainMuscle), { it.label }, {
                mainMuscle = it
                message = null
            })
        }
        LabCard(title = "Also works (optional)") {
            LabChips(Muscle.entries - setOfNotNull(mainMuscle), otherMuscles, { it.label }, {
                otherMuscles = ArrayList(if (it in otherMuscles) otherMuscles - it else otherMuscles + it)
            })
        }
        LabCard(title = "What you log for a set") {
            LabChips(if (cardio) TIMED else Tracking.entries, setOf(tracking), { it.label }, { pickedTracking = it })
            LabHint(
                when (tracking) {
                    Tracking.WEIGHT_REPS -> "The weight can stay empty, such as for a band."
                    Tracking.BODYWEIGHT_REPS -> "Weight you add, or help from a machine, is optional."
                    Tracking.TIME -> if (cardio) MACHINE_HINT else "Weight is optional."
                    Tracking.DISTANCE_TIME -> if (cardio) "Either one is enough. $MACHINE_HINT" else "Either one is enough. Weight is optional."
                },
            )
        }
    }
}
