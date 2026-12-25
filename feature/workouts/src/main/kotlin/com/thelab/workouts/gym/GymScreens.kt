package com.thelab.workouts.gym

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.Equipment
import com.thelab.core.data.GYM
import com.thelab.core.data.Gym
import com.thelab.core.data.LabStore
import com.thelab.core.data.Record
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.shownLoad
import com.thelab.core.data.toGrams
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.core.ui.rememberSaved
import com.thelab.workouts.Plates
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.library.ExercisePicker
import com.thelab.workouts.library.label
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/** Says that a change wasn't saved. */
@Composable
internal fun Problem() = Text(
    "That didn't save. Nothing was changed. Try again.",
    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    color = MaterialTheme.colorScheme.error,
)

/** A gym on a page that saves every tap. */
private class OpenGym(val gym: Gym, val failed: Boolean, private val save: (then: () -> Unit, change: (Gym) -> Gym) -> Unit) {
    /** @param then only once it is saved. */
    fun change(then: () -> Unit = {}, change: (Gym) -> Gym) = save(then, change)
}

/** Reads the gym for [content], or says that it is gone. */
@Composable
private fun WithGym(id: String, navigator: Navigator, content: @Composable (OpenGym) -> Unit) {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    val saved = rememberSaved(id) { listOfNotNull(get(GYM, id)?.data) }
    val gym = saved.value?.firstOrNull()
    if (gym == null) {
        LabScreen("Gym", onBack = navigator::back) {
            if (saved.unreadable) LabUnreadable()
            if (saved.value != null) LabHint("This gym was deleted.")
        }
        return
    }
    content(
        OpenGym(gym, failed) { then, change ->
            scope.launch { failed = runCatching { store.changeGym(id, change) }.onSuccess { then() }.isFailure }
        },
    )
}

@Composable
internal fun GymInfoScreen(id: String, navigator: Navigator) {
    val context = LocalContext.current
    val store = LabStore.of(context)
    val library = ExerciseLibrary.of(context)
    val scope = rememberCoroutineScope()
    // Kept as text, so that Undo is still there after Android closed the app.
    var deleted by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val saved = rememberSaved(id) {
        fun name(exerciseId: String) = library.find(this, exerciseId)?.exercise?.name ?: "Deleted exercise"
        listOfNotNull(get(GYM, id)?.data).map { gym -> Triple(gym, gym.machines.map { it to name(it.exerciseId) }, gym.missingExercises.map { it to name(it) }) }
    }
    val found = saved.value?.firstOrNull()

    fun change(change: (Gym) -> Gym) {
        scope.launch { failed = runCatching { store.changeGym(id, change) }.isFailure }
    }

    LabScreen(found?.first?.name ?: if (saved.value == null) "Gym" else "Gym deleted", onBack = navigator::back) {
        if (saved.unreadable) LabUnreadable()
        if (failed) Problem()
        if (saved.value == null) return@LabScreen
        if (found == null) {
            LabHint("Workouts you logged there stay as they are.")
            deleted?.let { json ->
                LabSecondaryButton("Undo", onClick = {
                    scope.launch {
                        failed = runCatching { store.edit { undoDelete(GYM, Record(id, 0, Json.decodeFromString(Gym.serializer(), json))) } }.isFailure
                    }
                })
            }
            return@LabScreen
        }
        val (gym, machines, missing) = found
        val unit = gym.weightUnit
        LabHint("Check that this matches your gym. Tap anything to change it.")
        LabCard(title = "Bars") {
            gym.bars.forEachIndexed { i, bar ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                TapRow(bar.name, barWeight(bar, unit)) { navigator.open(EditBar(id, i)) }
            }
            LabSecondaryButton("Add a bar", onClick = { navigator.open(EditBar(id)) })
        }
        LabCard(title = "Plates", onClick = { navigator.open(EditPlates(id)) }) {
            Text(gym.plates.sortedByDescending { it.weightG }.joinToString { unit.shownLoad(it.weightG).toPlainString() }.ifEmpty { "None yet" } + " ${unit.label}")
            val few = gym.plates.filter { it.pairs != null }
            if (few.isNotEmpty()) LabHint(few.joinToString { "${pairs(it.pairs!!)} of ${unit.shownLoad(it.weightG).toPlainString()}" })
        }
        LabCard(title = "Dumbbells", onClick = { navigator.open(EditDumbbells(id)) }) { Text(range(gym.dumbbellsG, unit)) }
        LabCard(title = "Machines and cables") {
            LabHint("Add the ones you use, so that suggested weights match the stack. You can also give an exercise a bar of its own here.")
            machines.forEachIndexed { i, (machine, name) ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                TapRow(name, machineText(machine, unit)) { navigator.open(EditMachine(id, machine.exerciseId)) }
            }
            LabSecondaryButton("Add a machine", onClick = { navigator.open(PickMachine(id)) })
        }
        LabCard(title = "Also has") {
            LabChips(USUALLY_THERE, USUALLY_THERE - gym.lacks.toSet(), { it.many }, { kind ->
                change { it.copy(lacks = if (kind in it.lacks) it.lacks - kind else it.lacks + kind) }
            })
            LabHint("Tap what isn't there to take it off. A workout here then swaps every exercise that needs it.")
            missing.forEach { (exerciseId, name) ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                TapRow("No $name", "Tap if this gym does have it.") { change { it.withAgain(exerciseId) } }
            }
        }
        LabSecondaryButton("Work out plates here", onClick = { navigator.open(Plates(id)) })
        LabSecondaryButton("Rename this gym", onClick = { navigator.open(NameGym(id)) })
        LabSecondaryButton("Delete this gym", onClick = {
            scope.launch {
                failed = runCatching {
                    store.edit {
                        get(GYM, id)?.let {
                            deleted = Json.encodeToString(Gym.serializer(), it.data)
                            delete(GYM, id)
                        }
                    }
                }.isFailure
            }
        })
    }
}

private val Equipment.many
    get() = when (this) {
        Equipment.CABLE -> "Cables"
        Equipment.MACHINE -> "Weight machines"
        Equipment.BAND -> "Bands"
        Equipment.OTHER -> label
        else -> "${label}s"
    }

private fun barWeight(bar: Gym.Bar, unit: WeightUnit) = if (bar.weightG == 0L) "0 ${unit.label}, only the plates count" else unit.text(bar.weightG)

private fun pairs(number: Int) = if (number == 1) "1 pair" else "$number pairs"

private fun range(weights: List<Long>, unit: WeightUnit): String = when (weights.size) {
    0 -> "None yet"
    1 -> unit.text(weights.single())
    else -> "${unit.shownLoad(weights.min()).toPlainString()} to ${unit.text(weights.max())}, ${weights.size} weights"
}

private fun machineText(machine: Gym.Machine, unit: WeightUnit): String {
    machine.weightsG?.let { return "Stack: ${range(it, unit)}" }
    val empty = machine.emptyG ?: 0
    return (if (empty == 0L) "Takes plates" else "Takes plates, ${unit.text(empty)} empty") + if (machine.oneEnd) ", on one end" else ""
}

@Composable
private fun TapRow(title: String, detail: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp).padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        LabHint(detail)
    }
}

@Composable
internal fun EditBarScreen(key: EditBar, navigator: Navigator) = WithGym(key.gymId, navigator) { open ->
    // As it was when this page opened, so that nothing jumps while it is being changed.
    val old = remember { key.bar?.let(open.gym.bars::getOrNull) }
    val unit = open.gym.weightUnit
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(old?.name.orEmpty()) }
    var equipment by rememberSaveable { mutableStateOf(old?.equipment ?: Equipment.BARBELL) }
    val weight = rememberNumberEntry(old?.let { unit.shownLoad(it.weightG) }, maxDigits = 3)
    val focus = LocalFocusManager.current
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun save(new: Gym.Bar?) {
        if (saving) return
        saving = true
        scope.launch {
            failed = runCatching {
                store.changeGym(key.gymId) { gym ->
                    // Found again by what it was, in case the list changed meanwhile.
                    val place = if (old == null) -1 else gym.bars.indexOf(old)
                    gym.copy(bars = when {
                        place < 0 -> gym.bars + listOfNotNull(new)
                        new == null -> gym.bars.filterIndexed { i, _ -> i != place }
                        else -> gym.bars.mapIndexed { i, bar -> if (i == place) new else bar }
                    })
                }
            }.onSuccess { navigator.close(key) }.isFailure
            saving = false
        }
    }

    LabScreen(
        title = if (old == null) "New bar" else "Change bar",
        onBack = navigator::back,
        bottom = {
            if (failed) Problem()
            LabNumberField("Weight without plates", weight, selected = true, onSelect = focus::clearFocus, Modifier.fillMaxWidth(), unit.label)
            LabNumberPad(weight, "Save", onAction = {
                weight.value?.let { save(Gym.Bar(name.trim().ifEmpty { equipment.label }, equipment, unit.toGrams(it))) }
            })
        },
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Name") },
            placeholder = { Text(equipment.label) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            singleLine = true,
        )
        LabCard(title = "Used for") {
            LabChips(BARS, setOf(equipment), { it.label }, { equipment = it })
            val first = open.gym.bars.firstOrNull { it.equipment == equipment && it != old }
            if (old == null && first != null) LabHint("${first.name} stays the usual one. To use this bar for one exercise, add that exercise under Machines and cables.")
            if (equipment == Equipment.SMITH_MACHINE) LabHint("Use 0 if you only count the plates.")
        }
        if (old != null) LabSecondaryButton("Remove this bar", onClick = { save(null) })
    }
}

/** The sizes that are made most, heaviest first. */
private fun commonPlates(unit: WeightUnit) =
    (if (unit == WeightUnit.LB) listOf(10000L, 5500, 4500, 3500, 2500, 1000, 500, 250, 125) else listOf(5000L, 2500, 2000, 1500, 1000, 500, 250, 200, 150, 125, 100, 50)).map(unit::grams)

private val PAIR_CHOICES = listOf(null, 1, 2, 3, 4, 5, 6, 8, 10)

@Composable
internal fun EditPlatesScreen(gymId: String, navigator: Navigator) = WithGym(gymId, navigator) { open ->
    val unit = open.gym.weightUnit
    val plates = open.gym.plates.sortedByDescending { it.weightG }
    // Sizes that were taken off on this page stay in view, with how many there were, to put them back.
    val seen = remember { mutableMapOf<Long, Gym.Plate>() }
    plates.forEach { seen[it.weightG] = it }
    val other = rememberNumberEntry(maxDigits = 3)

    fun toggle(size: Long) = open.change { gym ->
        gym.copy(plates = if (gym.plates.any { it.weightG == size }) gym.plates.filter { it.weightG != size } else gym.plates + (seen[size] ?: Gym.Plate(size, null)))
    }

    LabScreen(
        title = "Plates",
        onBack = navigator::back,
        bottom = {
            if (open.failed) Problem()
            LabNumberField("Add another size", other, selected = true, onSelect = {}, Modifier.fillMaxWidth(), unit.label)
            LabNumberPad(other, "Add", onAction = {
                val size = other.value?.let(unit::toGrams) ?: return@LabNumberPad
                if (size > 0) open.change { gym -> if (gym.plates.any { it.weightG == size }) gym else gym.copy(plates = gym.plates + Gym.Plate(size, null)) }
                other.select()
            })
        },
    ) {
        LabCard(title = "Sizes your gym has") {
            val sizes = (commonPlates(unit) + seen.keys).distinct().sortedDescending()
            LabChips(sizes, plates.map { it.weightG }, { unit.shownLoad(it).toPlainString() }, ::toggle)
        }
        LabCard(title = "How many pairs") {
            LabHint("Only matters when there are few, such as at home.")
            for (plate in plates) {
                Text(unit.text(plate.weightG), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                LabChips(
                    (PAIR_CHOICES + plate.pairs).distinct(), listOf(plate.pairs), { if (it == null) "No limit" else pairs(it) },
                    { pairs -> open.change { gym -> gym.copy(plates = gym.plates.map { if (it.weightG == plate.weightG) it.copy(pairs = pairs) else it }) } },
                    inOneRow = true,
                )
            }
        }
    }
}

@Composable
internal fun EditDumbbellsScreen(gymId: String, navigator: Navigator) = WithGym(gymId, navigator) { open ->
    WeightList(
        title = "Dumbbells",
        hint = "Tap a weight that your gym doesn't have to take it off.",
        unit = open.gym.weightUnit,
        weights = open.gym.dumbbellsG,
        failed = open.failed,
        onBack = navigator::back,
        onChange = { change -> open.change { it.copy(dumbbellsG = change(it.dumbbellsG)) } },
    )
}

/** Every weight of a rack or a stack. A range is added in one go, and each tap is saved. */
@Composable
private fun WeightList(
    title: String,
    hint: String,
    unit: WeightUnit,
    weights: List<Long>,
    failed: Boolean,
    onBack: () -> Unit,
    onChange: ((List<Long>) -> List<Long>) -> Unit,
    above: @Composable () -> Unit = {},
    below: @Composable () -> Unit = {},
) {
    val seen = remember { mutableSetOf<Long>() }
    seen += weights
    val step = if (unit == WeightUnit.LB) 5 else 2
    val from = rememberNumberEntry(maxDigits = 3)
    val to = rememberNumberEntry(maxDigits = 3)
    val by = rememberNumberEntry(step.toBigDecimal(), maxDigits = 3)
    var selected by rememberSaveable { mutableStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    val fields = listOf("From" to from, "To" to to, "Steps of" to by)

    fun add() {
        val first = from.value?.movePointRight(2)?.toLong()
        val last = to.value?.movePointRight(2)?.toLong() ?: first
        val each = by.value?.movePointRight(2)?.toLong() ?: 0
        message = when {
            first == null || last == null || first <= 0 -> "Type the lightest weight first."
            last < first -> "“To” is lighter than “From”."
            last > first && each <= 0 -> "Type how big the steps are."
            last > first && (last - first) / each > 200 -> "That is more than 200 weights. Use bigger steps."
            else -> null
        }
        if (message != null || first == null || last == null) return
        val new = ((first..last step each.coerceAtLeast(1)) + last).map(unit::grams)
        onChange { old -> (old + new).distinct().sorted() }
        listOf(from, to).forEach { while (it.text.isNotEmpty()) it.backspace() }
        selected = 0
    }

    LabScreen(
        title = title,
        onBack = onBack,
        bottom = {
            if (failed) Problem()
            message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                fields.forEachIndexed { i, (label, entry) ->
                    LabNumberField(label, entry, selected == i, onSelect = { selected = i }, Modifier.weight(1f), unit.label)
                }
            }
            LabNumberPad(fields[selected].second, if (selected == 0) "Next" else "Add", onAction = {
                message = null
                if (selected == 0) {
                    selected = 1
                    to.select()
                } else add()
            })
        },
    ) {
        above()
        LabCard(title = if (weights.isEmpty()) "No weights yet" else range(weights, unit)) {
            LabHint(if (weights.isEmpty()) "Type the lightest and the heaviest below. For a single weight, leave “To” empty." else hint)
            LabChips(seen.sorted(), weights, { unit.shownLoad(it).toPlainString() }, { weight ->
                onChange { old -> if (weight in old) old - weight else (old + weight).sorted() }
            })
        }
        below()
    }
}

@Composable
internal fun PickMachineScreen(gymId: String, navigator: Navigator) =
    ExercisePicker("Which exercise?", navigator, onBack = navigator::back, onPick = { navigator.open(EditMachine(gymId, it.id)) })

@Composable
internal fun EditMachineScreen(key: EditMachine, navigator: Navigator) = WithGym(key.gymId, navigator) { open ->
    val library = ExerciseLibrary.of(LocalContext.current)
    val names = rememberSaved(open.gym.machines, key) {
        (open.gym.machines.map { it.exerciseId } + key.exerciseId).associateWith { library.find(this, it)?.exercise }
    }.value
    val machine = open.gym.machines.firstOrNull { it.exerciseId == key.exerciseId }
    if (names == null) {
        LabScreen("Machine", onBack = navigator::back) {}
        return@WithGym
    }
    val exercise = names[key.exerciseId]
    val title = exercise?.name ?: "Deleted exercise"
    val unit = open.gym.weightUnit
    var pickedPlates by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val platesUsual = exercise?.equipment == Equipment.PLATE_LOADED || exercise?.equipment in BARS
    val takesPlates = pickedPlates ?: machine?.let { it.weightsG == null } ?: platesUsual
    var removed by rememberSaveable { mutableStateOf<String?>(null) }

    // What a change threw away, for Undo: a removed machine, or its stack once it takes plates.
    fun keepForUndo(old: Gym.Machine) {
        removed = Json.encodeToString(Gym.Machine.serializer(), old)
    }

    fun set(then: () -> Unit = {}, change: (Gym.Machine?) -> Gym.Machine?) = open.change(then) { gym ->
        val old = gym.machines.firstOrNull { it.exerciseId == key.exerciseId }
        val new = change(old)
        val changed = gym.copy(machines = if (old == null) gym.machines + listOfNotNull(new) else gym.machines.mapNotNull { if (it === old) new else it })
        // Adding a machine says that it is there after all.
        if (new == null) changed else changed.withAgain(key.exerciseId)
    }

    val above: @Composable () -> Unit = {
        LabCard(title = "How it is loaded") {
            LabChips(listOf(false, true), setOf(takesPlates), { if (it) "Takes plates" else "Weight stack" }, { pickedPlates = it })
        }
    }
    val below: @Composable () -> Unit = {
        val others = open.gym.machines.filter { it.exerciseId != key.exerciseId && (it.weightsG == null) == takesPlates && it.weightsG?.isEmpty() != true }
        if (machine == null && removed == null && others.isNotEmpty()) {
            LabCard(title = "Same as another one") {
                LabChips(others, emptyList(), { names[it.exerciseId]?.name ?: "Deleted exercise" }, { other -> set { other.copy(exerciseId = key.exerciseId) } })
            }
        }
        if (machine != null) {
            LabSecondaryButton("Remove from this gym", onClick = {
                keepForUndo(machine)
                pickedPlates = null
                set { null }
            })
        }
        val undo = removed?.let { Json.decodeFromString(Gym.Machine.serializer(), it) }
        if (undo != null && (machine == null || (machine.weightsG == null) != (undo.weightsG == null))) {
            LabSecondaryButton(if (machine == null) "Undo" else "Undo: bring back what it was", onClick = {
                set(then = {
                    removed = null
                    pickedPlates = null
                }) { undo }
            })
        }
    }

    if (!takesPlates) {
        WeightList(
            title = title,
            hint = "Tap a weight that isn't on the stack to take it off.",
            unit = unit,
            weights = machine?.weightsG.orEmpty(),
            failed = open.failed,
            onBack = navigator::back,
            onChange = { change ->
                machine?.takeIf { it.weightsG == null }?.let(::keepForUndo)
                set { old -> Gym.Machine(key.exerciseId, change(old?.weightsG.orEmpty()), null) }
            },
            above = above,
            below = below,
        )
        return@WithGym
    }
    val plateMachine = machine?.takeIf { it.weightsG == null }
    var oneEnd by rememberSaveable(plateMachine?.oneEnd) { mutableStateOf(plateMachine?.oneEnd ?: (key.exerciseId in ONE_END)) }
    val empty = rememberNumberEntry(plateMachine?.let { unit.shownLoad(it.emptyG ?: 0) }, maxDigits = 3, key = plateMachine?.emptyG)
    LabScreen(
        title = title,
        onBack = navigator::back,
        bottom = {
            if (open.failed) Problem()
            LabNumberField("Weight without plates", empty, selected = true, onSelect = {}, Modifier.fillMaxWidth(), unit.label)
            LabNumberPad(empty, "Save", onAction = {
                empty.value?.let { typed ->
                    machine?.takeIf { it.weightsG != null }?.let(::keepForUndo)
                    set { Gym.Machine(key.exerciseId, null, unit.toGrams(typed), oneEnd) }
                }
            })
        },
    ) {
        above()
        LabCard(title = "Where the plates go") {
            LabChips(listOf(false, true), setOf(oneEnd), { if (it) "On one end" else "On both sides" }, { picked ->
                oneEnd = picked
                if (plateMachine != null) set { it?.copy(oneEnd = picked) }
            })
            LabHint(if (plateMachine == null) "Type its weight without plates and tap Save. Use 0 if you only count the plates." else "Saved: ${machineText(plateMachine, unit).lowercase()}.")
        }
        below()
    }
}
