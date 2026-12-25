package com.thelab.app.macrofactor

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.thelab.core.Navigator
import com.thelab.core.data.LabStore
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.preferences
import com.thelab.core.data.shown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabSwitchRow
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.textWithin
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.library.ExercisePicker
import com.thelab.workouts.library.LibraryExercise
import com.thelab.workouts.library.label
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.time.LocalDate
import java.time.ZoneId

/** Copies past food, weigh-ins and workouts from MacroFactor's export files, after showing what was found in them. */
@Composable
fun ImportScreen(navigator: Navigator) {
    val app = LocalContext.current.applicationContext
    val model = viewModel { ImportModel(LabStore.of(app), ExerciseLibrary.of(app), app.contentResolver, app.cacheDir) }
    val open = rememberLauncherForActivityResult(OpenMultipleDocuments()) { if (it.isNotEmpty()) model.open(it) }
    val found = model.found
    var picking by rememberSaveable { mutableStateOf<String?>(null) }

    val name = picking
    if (name != null && found != null) {
        BackHandler { picking = null }
        ExercisePicker(name, navigator, onBack = { picking = null }, onPick = {
            model.pick(name, it)
            picking = null
        })
        return
    }

    LabScreen(
        title = "MacroFactor history",
        onBack = navigator::back,
        bottom = {
            model.message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            // Any type of file, because some places forget what type a spreadsheet is.
            if (found == null) LabButton("Choose export files", onClick = { open.launch(arrayOf("*/*")) }, enabled = !model.busy)
            else {
                val count = model.chosen.sumOf { it.new.size + if (model.bringBackDeleted) it.deleted.size else 0 }
                LabButton(if (count == 0) "Nothing new to import" else "Import ${counted(count, "record")}", onClick = model::save, enabled = !model.busy && count > 0 && model.unsolved == null)
                model.unsolved?.let { LabHint(it) }
            }
        },
    ) {
        if (found == null) {
            HowToExport()
            Imported(model)
        } else {
            LabHint("Nothing is saved yet. Check that this looks like your history.")
            if (found.past.needsUnit) LabCard("Pounds or kilograms?") {
                LabHint("The files don't say which unit your weights are in.")
                LabChoice(listOf(WeightUnit.LB, WeightUnit.KG), model.unit, { it?.name?.lowercase().orEmpty() }, { it?.let(model::chooseUnit) })
            }
            Parts(found, model)
            Exercises(found, onPick = { picking = it })
            BothHands(found, model)
            LeftOut(found)
            LabSecondaryButton("Choose other files", onClick = { open.launch(arrayOf("*/*")) }, enabled = !model.busy)
        }
    }
}

@Composable
private fun HowToExport() {
    LabCard("Get your files") {
        Text("1. In MacroFactor, tap More, Data Export, then Granular Export.")
        Text("2. Export only the Food Log, for all time. Then do the same with only the Workout Log.")
        Text("3. Export once more with everything on. That file has your weigh-ins.")
        Text("4. Save the files on this phone, then choose them all here.")
        LabHint("You'll see what was found before anything is saved. The files are read on this phone and aren't sent anywhere.", Modifier.padding(top = 8.dp))
    }
    LabCard("What stays the same") {
        LabHint("Days where you already logged food, a weigh-in or a workout in The Lab keep what you logged, and get none of that from MacroFactor. Importing the same files again adds nothing twice.")
    }
}

@Composable
private fun Imported(model: ImportModel) {
    val counts = rememberSaved { importedCounts() }.value ?: return
    if (counts.sum() == 0) return
    var asking by remember { mutableStateOf(false) }
    val (foods, weights, workouts) = counts
    val all = listOf(counted(foods, "food entry", "food entries"), counted(weights, "weigh-in"), counted(workouts, "workout")).joinToString(", ")
    LabCard("Already imported") {
        LabHint("$all.")
        LabSecondaryButton("Remove what was imported", onClick = { asking = true }, Modifier.padding(top = 8.dp), enabled = !model.busy)
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Remove your MacroFactor history?") },
        text = { Text("This removes $all from The Lab, with any changes you made to them here. What you logged in The Lab itself stays. You can import the files again later.") },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                model.remove()
            }) { Text("Remove") }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Parts(found: Found, model: ImportModel) {
    val today = rememberToday()
    val unit = rememberSaved { preferences().weightUnit }.value ?: return
    val past = found.past
    fun range(days: List<LocalDate>) = "${days.min().textWithin(today)} to ${days.max().textWithin(today)}"

    if (past.foods.isNotEmpty() || past.days.isNotEmpty()) {
        val separate = past.foods.map { it.day }.toSet()
        val totals = past.days.filter { it.day !in separate }
        val days = separate + totals.map { it.day }
        val eaten = (past.foods.map { it.nutrients } + totals.map { it.nutrients }).sumOf { it.energyCal ?: 0 } / days.size / 1000
        PartCard("Food", found.plan.foods, model, IMPORT_FOOD) {
            Text("${counted(past.foods.size, "food")} on ${counted(separate.size, "day")}".takeIf { separate.isNotEmpty() } ?: counted(totals.size, "daily total"))
            if (separate.isNotEmpty() && totals.isNotEmpty()) LabHint("${counted(totals.size, "more day")} with only a daily total")
            LabHint(range(days.toList()))
            LabHint("About %,d kcal a day".format(eaten))
            val partial = days.count { it in past.partialDays }
            if (partial > 0) LabHint("${counted(partial, "day")} marked as partly logged, so averages leave ${if (partial == 1) "it" else "them"} out")
            if (separate.isEmpty()) LabHint("These files only have daily totals. To bring over each food, export the food log too.")
        }
    }
    if (past.weights.isNotEmpty()) PartCard("Weight", found.plan.weights, model, IMPORT_WEIGHT) {
        val inOrder = past.weights.sortedBy { it.day }
        Text(counted(inOrder.size, "weigh-in"))
        LabHint(range(inOrder.map { it.day }))
        LabHint("From ${unit.shown(inOrder.first().weightG)} to ${unit.shown(inOrder.last().weightG)} ${unit.name.lowercase()}")
    }
    if (past.workouts.isNotEmpty()) PartCard("Workouts", found.plan.workouts, model, IMPORT_WORKOUTS) {
        Text("${counted(past.workouts.size, "workout")}, ${counted(past.workouts.sumOf { workout -> workout.exercises.sumOf { it.sets.size } }, "set")}")
        LabHint(range(past.workouts.map { it.day }))
        LabHint(if (past.workouts.any { it.time == null }) "The files don't say what time you trained, so these show as noon." else "")
    }
    if (past.workouts.isEmpty()) LabCard("No workouts found") {
        LabHint("To bring over your sets, export the workout log and choose it here too.")
    }
    val deleted = model.chosen.sumOf { it.deleted.size }
    if (deleted > 0) LabSwitchRow(
        "Bring back deleted entries", model.bringBackDeleted, { model.bringBackDeleted = it },
        description = "You imported ${counted(deleted, "of these", "of these")} before and deleted them since.",
    )
}

@Composable
private fun PartCard(title: String, part: Part<*>, model: ImportModel, id: String, content: @Composable () -> Unit) = LabCard(title) {
    content()
    if (part.already > 0) LabHint("${counted(part.already, "record")} already imported")
    if (part.ownDays.isNotEmpty()) LabHint("${counted(part.ownDays.size, "day")} left as you logged ${if (part.ownDays.size == 1) "it" else "them"} in The Lab")
    if (part.refused > 0) LabHint("${counted(part.refused, "record")} left out, because a number is far too large")
    LabSwitchRow("Import this", id !in model.leftOut, { model.include(id, it) })
}

@Composable
private fun Exercises(found: Found, onPick: (String) -> Unit) {
    val (sure, unsure) = found.names.entries.sortedBy { it.key.lowercase() }.partition { it.value.isSure }
    if (unsure.isNotEmpty()) LabCard("Check these exercises") {
        LabHint("MacroFactor's name is on top, with the closest one in The Lab below it. Tap one that's wrong to change it.")
        unsure.forEach { (name, match) -> ExerciseLine(name, match, onPick) }
    }
    if (sure.isNotEmpty()) {
        var open by rememberSaveable { mutableStateOf(false) }
        LabCard("Matched exercises") {
            LabHint("${counted(sure.size, "exercise")} matched by name.")
            if (open) sure.forEach { (name, match) -> ExerciseLine(name, match, onPick) }
            else TextButton(onClick = { open = true }) { Text("Show them") }
        }
    }
}

@Composable
private fun ExerciseLine(name: String, match: NameMatch, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().clickable { onPick(name) }.heightIn(min = 60.dp).padding(vertical = 8.dp)) {
        Text(name, style = MaterialTheme.typography.bodyLarge)
        val exercise = match.exercise
        if (exercise == null) Text("Tap to choose", color = MaterialTheme.colorScheme.error) else LabHint(if (match.isNew) "Added as an exercise of your own: ${exercise.exercise.mainMuscle.label.lowercase()}" else exercise.exercise.name)
    }
}

@Composable
private fun BothHands(found: Found, model: ImportModel) {
    val names = found.weighted.filter { isForBothHands(it) != null }.sortedBy { it.lowercase() }
    if (names.isNotEmpty()) LabCard("Two dumbbells or handles") {
        LabHint("MacroFactor adds up both hands. The Lab saves one hand, the number on the dumbbell. The weights of these are cut in half. Switch one off if you logged one hand.")
        names.forEach { name -> LabSwitchRow(name, name in found.halved, { model.halve(name, it) }) }
    }
}

@Composable
private fun LeftOut(found: Found) {
    val problems = found.past.problems
    if (problems.isNotEmpty()) LabCard("Couldn't be read") {
        Text("${counted(problems.size, "row")} will be left out.")
        problems.take(SHOWN_PROBLEMS).forEach { LabHint("${it.table}, row ${it.row}: ${it.why}") }
        if (problems.size > SHOWN_PROBLEMS) LabHint("And ${counted(problems.size - SHOWN_PROBLEMS, "more", "more")}.")
    }
    if (found.past.unused.isNotEmpty()) LabCard("Not used") {
        val unused = found.past.unused
        LabHint("${counted(unused.size, "sheet")} ${if (unused.size == 1) "has" else "have"} no food, weight or workout history, such as summaries, settings and plans.")
        var open by rememberSaveable { mutableStateOf(false) }
        if (open) unused.forEach { Text(it) } else TextButton(onClick = { open = true }) { Text("Show which") }
    }
}

private const val SHOWN_PROBLEMS = 8

private fun counted(count: Int, one: String, many: String = "${one}s") = "%,d %s".format(count, if (count == 1) one else many)

private const val IMPORT_FOOD = "food"
private const val IMPORT_WEIGHT = "weight"
private const val IMPORT_WORKOUTS = "workouts"

/** What is in the chosen files, and what importing it would do. */
private class Found(val tables: List<Table>, val past: PastHistory, val names: Map<String, NameMatch>, val halved: Set<String>, val plan: ImportPlan) {
    /** Exercises that were done with a weight. */
    val weighted = past.workouts.flatMap { it.exercises }.filter { exercise -> exercise.sets.any { it.weightG != null } }.map { it.name }.toSet()
}

private class ImportModel(private val store: LabStore, private val library: ExerciseLibrary, private val files: ContentResolver, private val temporary: File) : ViewModel() {
    var found by mutableStateOf<Found?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var unit by mutableStateOf<WeightUnit?>(null)
        private set
    var leftOut by mutableStateOf(emptySet<String>())
        private set
    var bringBackDeleted by mutableStateOf(false)

    private val picks = mutableMapOf<String, LibraryExercise>()

    /** Where the owner says something else than [isForBothHands]. */
    private val halves = mutableMapOf<String, Boolean>()

    /** The parts of [plan] that the owner wants. */
    private fun chosenOf(plan: ImportPlan): List<Part<*>> =
        listOf(IMPORT_FOOD to plan.foods, IMPORT_WEIGHT to plan.weights, IMPORT_WORKOUTS to plan.workouts).filter { it.first !in leftOut }.map { it.second }

    val chosen get() = found?.let { chosenOf(it.plan) }.orEmpty()

    /** What the owner has to do first. */
    val unsolved: String?
        get() {
            val found = found ?: return null
            val missing = if (IMPORT_WORKOUTS in leftOut) 0 else found.names.values.count { it.exercise == null }
            return when {
                found.past.needsUnit && unit == null -> "Choose pounds or kilograms first."
                missing > 0 -> "Choose ${counted(missing, "exercise")} first, or switch workouts off."
                else -> null
            }
        }

    fun open(chosen: List<Uri>) = run("Those files couldn't be opened. Nothing was changed.") {
        val tables = withContext(Dispatchers.IO) { chosen.flatMap(::read) }
        picks.clear()
        halves.clear()
        leftOut = emptySet()
        unit = null
        val new = look(tables)
        // Once everything was removed, choosing the files again can only mean that it should come back.
        bringBackDeleted = new.plan.parts.sumOf { it.already } == 0
        if (new.past.run { foods.isEmpty() && days.isEmpty() && weights.isEmpty() && workouts.isEmpty() && problems.isEmpty() && !needsUnit }) {
            found = null
            "There's no food, weight or workout history in ${if (chosen.size == 1) "that file" else "those files"}. Nothing was changed."
        } else {
            found = new
            null
        }
    }

    fun chooseUnit(new: WeightUnit) = again { unit = new }

    fun pick(name: String, exercise: LibraryExercise) = again { picks[name] = exercise }

    fun halve(name: String, yes: Boolean) = again { halves[name] = yes }

    fun include(part: String, yes: Boolean) {
        leftOut = if (yes) leftOut - part else leftOut + part
    }

    fun save() {
        val now = found ?: return
        if (unsolved != null) return
        run("That didn't import. Nothing was changed. Try again.") {
            message = "Importing. This can take a minute."
            val exercises = now.exercises()
            // Worked out again, because something may have been logged since the owner looked.
            val added = store.edit { planImport(now.past, exercises, ZoneId.systemDefault(), now.halved).let { runImport(it, bringBackDeleted, chosenOf(it)) } }
            found = null
            "Imported ${counted(added, "record")}. Save a new backup in Settings to keep them safe."
        }
    }

    fun remove() = run("That didn't work. Nothing was changed.") {
        store.edit { removeImported() }
        "Your MacroFactor history was removed."
    }

    private fun again(change: () -> Unit) {
        val tables = found?.tables ?: return
        run("Your saved data can't be read right now. Nothing was changed.") {
            change()
            found = look(tables)
            null
        }
    }

    private suspend fun look(tables: List<Table>): Found = withContext(Dispatchers.Default) {
        val today = LocalDate.now()
        val past = readHistory(tables, today, unit)
        val names = ExerciseNames(store.read { library.all(this, today) }, past.ownExercises)
        val matches = past.workouts.flatMap { it.exercises }.map { it.name }.distinct().associateWith { name -> picks[name]?.let { NameMatch(it, false) } ?: names.match(name) }
        val halved = matches.keys.filter { halves[it] ?: isForBothHands(it) == true }.toSet()
        Found(tables, past, matches, halved, store.read { planImport(past, matches.found(), ZoneId.systemDefault(), halved) })
    }

    private fun Found.exercises() = names.found()

    private fun Map<String, NameMatch>.found() = mapNotNull { (name, match) -> match.exercise?.let { name to it } }.toMap()

    private fun read(uri: Uri): List<Table> {
        val name = runCatching {
            files.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "File"
        // A zip file can only be read from a real file. It is in the app's own storage, and gone right after.
        val copy = File.createTempFile("import", null, temporary)
        try {
            (files.openInputStream(uri) ?: throw FileNotFoundException()).use { input -> copy.outputStream().use(input::copyTo) }
            return try {
                readTables(copy, name) { headerOf(it) != null }
            } catch (e: UnreadableFile) {
                throw NotASpreadsheet(name, e)
            }
        } finally {
            copy.delete()
        }
    }

    private class NotASpreadsheet(val file: String, cause: Throwable) : Exception(cause)

    private fun run(failed: String, block: suspend () -> String?) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            message = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: NotASpreadsheet) {
                "${e.file} isn't a spreadsheet that can be read. Nothing was changed."
            } catch (_: Exception) {
                failed
            } finally {
                busy = false
            }
        }
    }
}
