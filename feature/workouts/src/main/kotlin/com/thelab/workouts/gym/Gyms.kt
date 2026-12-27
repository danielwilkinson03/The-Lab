package com.thelab.workouts.gym

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.Equipment
import com.thelab.core.data.GYM
import com.thelab.core.data.Gym
import com.thelab.core.data.LabStore
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.gyms
import com.thelab.core.data.preferences
import com.thelab.core.data.shownLoad
import com.thelab.core.data.usualGym
import com.thelab.core.isShown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.workouts.Gyms
import com.thelab.workouts.Plates
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Hides the gyms and the plates that come from them. */
val PLATES_PART = FeaturePart("workouts.plates", "Plates and gyms", "Which plates to put on, warm-ups, and what each gym has")

/** Makes a gym, or gives the one with [gymId] another name. */
@Serializable
internal data class NameGym(val gymId: String? = null) : NavKey

@Serializable
internal data class GymInfo(val gymId: String) : NavKey

/** @property bar its place in the gym's list, or `null` for a new one. */
@Serializable
internal data class EditBar(val gymId: String, val bar: Int? = null) : NavKey

@Serializable
internal data class EditPlates(val gymId: String) : NavKey

@Serializable
internal data class EditDumbbells(val gymId: String) : NavKey

@Serializable
internal data class PickMachine(val gymId: String) : NavKey

@Serializable
internal data class EditMachine(val gymId: String, val exerciseId: String) : NavKey

internal fun EntryProviderScope<NavKey>.gymScreens(navigator: Navigator) {
    entry<Gyms> { GymsScreen(navigator) }
    entry<Plates> { PlatesScreen(it, navigator) }
    entry<NameGym> { NameGymScreen(it, navigator) }
    entry<GymInfo> { GymInfoScreen(it.gymId, navigator) }
    entry<EditBar> { EditBarScreen(it, navigator) }
    entry<EditPlates> { EditPlatesScreen(it.gymId, navigator) }
    entry<EditDumbbells> { EditDumbbellsScreen(it.gymId, navigator) }
    entry<PickMachine> { PickMachineScreen(it.gymId, navigator) }
    entry<EditMachine> { EditMachineScreen(it, navigator) }
}

/** Opens the list of gyms. */
@Composable
internal fun GymCard(navigator: Navigator) {
    if (!isShown(PLATES_PART)) return
    LabCard(title = "Plates and gyms", icon = LabIcons.plates, onClick = { navigator.open(Gyms) }) {
        LabHint("See which plates to put on and how to warm up, with what your gym has.")
    }
}

/** Reads the gym again before changing it, so that nothing saved in the meantime is lost. */
internal suspend fun LabStore.changeGym(id: String, change: (Gym) -> Gym) = edit {
    val old = checkNotNull(get(GYM, id)) { "This gym was deleted" }.data
    val new = change(old)
    if (new != old) change(GYM, id, new)
}

/** What a new gym starts with. */
internal enum class GymSize(val label: String) {
    FULL("Full gym"),
    DUMBBELLS("Dumbbells only"),
    NOTHING("No equipment"),
}

/** What most gyms of this [size] have, to start from. */
internal fun usualEquipment(name: String, unit: WeightUnit, size: GymSize = GymSize.FULL): Gym {
    val full = fullGym(name, unit)
    return when (size) {
        GymSize.FULL -> full
        // Racks in hotels and at home rarely go further than this.
        GymSize.DUMBBELLS -> full.copy(bars = emptyList(), plates = emptyList(), dumbbellsG = full.dumbbellsG.filter { it <= 23_000 }, lacks = USUALLY_THERE)
        GymSize.NOTHING -> full.copy(bars = emptyList(), plates = emptyList(), dumbbellsG = emptyList(), lacks = USUALLY_THERE)
    }
}

private fun fullGym(name: String, unit: WeightUnit): Gym {
    fun grams(vararg weights: Double) = weights.map { unit.grams(Math.round(it * 100)) }
    val inPounds = unit == WeightUnit.LB
    val (bar, curlBar, trapBar) = if (inPounds) grams(45.0, 25.0, 55.0) else grams(20.0, 10.0, 25.0)
    return Gym(
        name = name,
        weightUnit = unit,
        bars = listOf(
            Gym.Bar("Olympic bar", Equipment.BARBELL, bar),
            Gym.Bar("EZ bar", Equipment.EZ_BAR, curlBar),
            Gym.Bar("Trap bar", Equipment.TRAP_BAR, trapBar),
            // These differ too much to guess.
            Gym.Bar("Smith machine", Equipment.SMITH_MACHINE, 0),
        ),
        plates = (if (inPounds) grams(45.0, 35.0, 25.0, 10.0, 5.0, 2.5) else grams(25.0, 20.0, 15.0, 10.0, 5.0, 2.5, 1.25)).map { Gym.Plate(it, null) },
        dumbbellsG = if (inPounds) (5..100 step 5).map { unit.grams(it * 100L) } else (1..20).map { unit.grams(it * 250L) },
        machines = emptyList(),
    )
}

internal val WeightUnit.label get() = if (this == WeightUnit.LB) "lb" else "kg"

/** "61.25 kg" */
internal fun WeightUnit.text(grams: Long) = "${shownLoad(grams).toPlainString()} $label"

@Composable
private fun GymsScreen(navigator: Navigator) {
    val saved = rememberSaved { gyms() to usualGym()?.id }
    LabScreen("Plates and gyms", onBack = navigator::back) {
        if (saved.unreadable) LabUnreadable()
        val (gyms, usual) = saved.value ?: return@LabScreen
        if (gyms.isEmpty()) {
            LabHint("Add your gym first. It starts with the usual bars, plates and dumbbells, and you change what's different.")
            LabButton("Add your gym", onClick = { navigator.open(NameGym()) })
            return@LabScreen
        }
        LabButton("Work out plates", onClick = { navigator.open(Plates()) })
        for ((id, _, gym) in gyms) {
            LabCard(title = gym.name, onClick = { navigator.open(GymInfo(id)) }) {
                val counts = listOf(count(gym.bars.size, "bar"), count(gym.plates.size, "plate size"), count(gym.dumbbellsG.size, "dumbbell"), count(gym.machines.size, "machine"))
                LabHint(counts.joinToString(" · "))
                if (gyms.size > 1 && id == usual) LabHint("Your next workout starts here.")
            }
        }
        LabSecondaryButton("Add another gym", onClick = { navigator.open(NameGym()) }, icon = LabIcons.add)
    }
}

private fun count(number: Int, thing: String) = if (number == 1) "1 $thing" else "$number ${thing}s"

@Composable
private fun NameGymScreen(key: NameGym, navigator: Navigator) {
    val saved = rememberSaved(key) { preferences().weightUnit to key.gymId?.let { get(GYM, it)?.data } }
    val value = saved.value
    if (value == null) LabScreen("Gym", onBack = navigator::back) { if (saved.unreadable) LabUnreadable() }
    else NameForm(key, value.first, value.second, navigator)
}

@Composable
private fun NameForm(key: NameGym, usualUnit: WeightUnit, old: Gym?, navigator: Navigator) {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(old?.name.orEmpty()) }
    var unit by rememberSaveable { mutableStateOf(usualUnit) }
    var size by rememberSaveable { mutableStateOf(GymSize.FULL) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun save() {
        if (saving) return
        saving = true
        val typed = name.trim().ifEmpty { "My gym" }
        scope.launch {
            try {
                if (key.gymId != null) {
                    store.changeGym(key.gymId) { it.copy(name = typed) }
                    navigator.close(key)
                } else {
                    val id = store.edit { add(GYM, usualEquipment(typed, unit, size)) }
                    navigator.close(key)
                    navigator.open(GymInfo(id))
                }
            } catch (_: Exception) {
                failed = true
                saving = false
            }
        }
    }

    LabScreen(
        title = if (key.gymId == null) "New gym" else "Rename gym",
        onBack = navigator::back,
        bottom = {
            if (failed) Problem()
            LabButton("Save", onClick = ::save, enabled = !saving)
        },
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Name") },
            placeholder = { Text("My gym") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            singleLine = true,
        )
        if (key.gymId == null) {
            LabCard(title = "What it has") {
                LabChips(GymSize.entries, setOf(size), { it.label }, { size = it })
                LabHint("Only a start. On the next page you change what's different.")
            }
            LabCard(title = "What its plates are marked in") {
                LabChoice(WeightUnit.entries, unit, { it.label }, { unit = it })
                LabHint("This can't be changed later. You can still log in ${usualUnit.label}.")
            }
        }
    }
}
