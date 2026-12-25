package com.thelab.workouts.program

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.thelab.core.Navigator
import com.thelab.core.data.ACTIVE_PROGRAM
import com.thelab.core.data.LabStore
import com.thelab.core.data.LighterWeek
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.Program
import com.thelab.core.data.Routine
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.follow
import com.thelab.core.data.lighterWeeks
import com.thelab.core.data.preferences
import com.thelab.core.data.programs
import com.thelab.core.data.saveProgram
import com.thelab.core.data.weekOn
import com.thelab.core.data.withWeekNow
import com.thelab.core.isShown
import com.thelab.core.ui.BuildWithClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.confirmLeaving
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.library.ExercisePicker
import com.thelab.workouts.setgoals.ProgramGoalsCard
import com.thelab.workouts.setgoals.SET_GOALS_PART
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Where the owner is inside the editor. */
@Serializable
internal sealed interface Page {
    val parent: Page?

    @Serializable
    data object Whole : Page {
        override val parent get() = null
    }

    @Serializable
    data class OneRoutine(val routineId: String) : Page {
        override val parent get() = Whole
    }

    @Serializable
    data class AddExercises(val routineId: String) : Page {
        override val parent get() = OneRoutine(routineId)
    }

    @Serializable
    data class OneExercise(val routineId: String, val planId: String) : Page {
        override val parent get() = OneRoutine(routineId)
    }

    @Serializable
    data class Swap(val routineId: String, val planId: String) : Page {
        override val parent get() = OneExercise(routineId, planId)
    }

    /** The sets from [place] on. How many there are changes while they are edited. */
    @Serializable
    data class Sets(val routineId: String, val planId: String, val place: Int, val size: Int) : Page {
        override val parent get() = OneExercise(routineId, planId)
    }
}

/** What the editor starts from. [baseId] is the saved version it changes, or `null` for a new program. */
/** @property isFirst true while the owner has no program at all. */
internal class Opened(val program: Program, val baseId: String?, val unit: WeightUnit, val weekStart: WeekStart, val lighter: List<LighterWeek>, val isFirst: Boolean = false)

/** A program while it is being written. Nothing is saved until the owner is done. */
@Stable
internal class Draft(program: Program, page: Page, val opened: Opened, val today: LocalDate) {
    var program by mutableStateOf(program)
        private set
    var page by mutableStateOf(page)

    /** The program before something was taken out, and what that was. Gone after the next change. */
    var undo by mutableStateOf<Pair<String, Program>?>(null)
        private set

    val weekNow get() = program.weekOn(today, opened.weekStart, opened.lighter)

    fun change(new: Program) {
        program = new
        undo = null
    }

    fun takeOut(what: String, new: Program) {
        val before = program
        program = new
        undo = what to before
    }

    fun bringBack() {
        undo?.let { change(it.second) }
    }

    fun routine(id: String): Routine? = program.routines.firstOrNull { it.id == id }

    fun exercise(routineId: String, planId: String): PlannedExercise? = routine(routineId)?.exercises?.firstOrNull { it.id == planId }

    fun change(routine: Routine) = change(program.with(routine))

    fun change(routineId: String, exercise: PlannedExercise) {
        val routine = routine(routineId) ?: return
        change(routine.copy(exercises = routine.exercises.map { if (it.id == exercise.id) exercise else it }))
    }
}

/** Packed, because Android closes an app that hands it more than about a megabyte, and a long block is many sets. */
private val ProgramSaver = Saver<Program, ByteArray>(
    save = { program ->
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(Json.encodeToString(Program.serializer(), program).encodeToByteArray()) }
        bytes.toByteArray()
    },
    restore = { bytes ->
        Json.decodeFromString(Program.serializer(), GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }.decodeToString())
    },
)

private fun draftSaver(opened: Opened, today: LocalDate) = Saver<Draft, ArrayList<Any>>(
    save = { arrayListOf(with(ProgramSaver) { save(it.program)!! }, Json.encodeToString(Page.serializer(), it.page)) },
    restore = { Draft(ProgramSaver.restore(it[0] as ByteArray)!!, Json.decodeFromString(Page.serializer(), it[1] as String), opened, today) },
)

@Composable
internal fun EditProgramScreen(key: EditProgram, navigator: Navigator) {
    val context = LocalContext.current
    val library = ExerciseLibrary.of(context)
    val store = LabStore.of(context)
    val today = rememberToday()
    // Kept from the first time, so that a form that comes back still knows what it was started from.
    var start by rememberSaveable(stateSaver = Saver<Program?, ByteArray>({ it?.let { with(ProgramSaver) { save(it) } } }, ProgramSaver::restore)) { mutableStateOf(null) }
    var baseId by rememberSaveable { mutableStateOf<String?>(null) }
    // Read once, not watched: a form that is being filled in must not change by itself.
    val loaded by produceState<Result<Opened?>?>(null) {
        value = runCatching {
            store.read {
                val preferences = preferences()
                val all = programs(today)
                val saved = key.programId?.let { id -> all.firstOrNull { it.data.programId == id } }
                val program = start ?: when {
                    key.programId == null -> newProgram(today, if (all.isEmpty()) "My program" else "")
                    saved == null -> null
                    else -> withLibrary(library, if (key.asCopy) saved.data.copied() else saved.data)
                }
                if (start == null && !key.asCopy) baseId = saved?.id
                program?.let { Opened(it, baseId, preferences.weightUnit, preferences.weekStartsOn, lighterWeeks(), isFirst = all.none { program -> !program.data.archived }) }
            }
        }.onSuccess { opened -> start = opened?.program }
    }
    val opened = loaded?.getOrNull()
    if (opened == null) {
        LabScreen(title = "Program", onBack = navigator::back) {
            if (loaded?.isFailure == true) LabUnreadable() else if (loaded != null) LabHint("This program isn't there anymore.")
        }
    } else {
        Pages(key, opened, today, navigator)
    }
}

@Composable
private fun Pages(key: EditProgram, opened: Opened, today: LocalDate, navigator: Navigator) {
    val draft = rememberSaveable(saver = draftSaver(opened, today)) {
        Draft(opened.program, Page.Whole, opened, today)
    }
    val leave = confirmLeaving(changed = draft.program != opened.program, onLeave = navigator::back)
    val holder = rememberSaveableStateHolder()
    val page = draft.page
    val back = {
        val parent = page.parent
        if (parent == null) {
            leave()
        } else {
            // A page starts fresh the next time. The one below still knows how far it was scrolled.
            holder.removeState(page.key)
            draft.page = parent
        }
    }
    // Comes after the one in confirmLeaving, so that it goes first.
    BackHandler(enabled = page.parent != null) { back() }
    holder.SaveableStateProvider(page.key) {
        when (page) {
            Page.Whole -> WholePage(key, draft, leave, navigator)
            is Page.OneRoutine -> RoutinePage(page, draft, back)
            is Page.AddExercises -> AddExercisesPage(page, draft, navigator, back)
            is Page.OneExercise -> ExercisePage(page, draft, back)
            is Page.Swap -> ExercisePicker("Swap for", navigator, onBack = back, onPick = { picked ->
                draft.exercise(page.routineId, page.planId)?.let { draft.change(page.routineId, it.swapped(picked)) }
                back()
            })
            is Page.Sets -> SetsPage(page, draft, back)
        }
    }
}

private val Page.key get() = if (this is Page.Sets) copy(size = 0).toString() else toString()

@Composable
private fun WholePage(key: EditProgram, draft: Draft, onLeave: () -> Unit, navigator: Navigator) {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    val program = draft.program
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var warned by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var reordered by rememberSaveable { mutableStateOf(false) }

    fun save() {
        problem = if (program.name.isBlank()) "Give the program a name first." else null
        if (problem != null || saving) return
        saving = true
        scope.launch {
            try {
                val saved = store.edit {
                    val now = programs(draft.today).firstOrNull { it.data.programId == program.programId }
                    // Such as after "from now on" in a workout, while this was still open.
                    if (now?.id != draft.opened.baseId && !warned) return@edit false
                    saveProgram(program, draft.today)
                    // The first program is there to be followed.
                    if (all(ACTIVE_PROGRAM).isEmpty()) follow(program.programId, draft.today)
                    true
                }
                if (saved) return@launch navigator.close(key)
                warned = true
                problem = "This program was changed somewhere else since you opened it. Tap Save again to use this version instead."
            } catch (_: Exception) {
                problem = "That didn't save. Nothing was changed. Try again."
            }
            saving = false
        }
    }

    LabScreen(
        title = if (key.programId == null || key.asCopy) "New program" else "Change program",
        onBack = onLeave,
        bottom = {
            Problem(problem)
            LabButton("Save", onClick = { save() }, enabled = !saving)
        },
    ) {
        PlanTextField("Name", program.name, {
            draft.change(program.copy(name = it))
            problem = null
        })
        LabCard(title = "Order") {
            LabChoice(Program.Order.entries, program.order, { if (it == Program.Order.WEEKDAYS) "Fixed days" else "Next in line" }, { draft.change(program.copy(order = it)) })
            LabHint(
                if (program.order == Program.Order.WEEKDAYS) "Each workout has its own days of the week."
                else "Whenever you train, you get the one after your last. Nothing is ever missed.",
            )
        }
        LabCard(title = "Workouts") {
            if (program.routines.isEmpty()) LabHint("Add one for each different day, such as push, pull and legs.")
            program.routines.forEachIndexed { i, routine ->
                PlanRow(
                    title = routine.name.ifBlank { "Workout ${i + 1}" },
                    details = listOfNotNull(
                        routine.whenText().takeIf { program.order == Program.Order.WEEKDAYS },
                        routine.exercises.joinToString { it.exercise.name }.ifEmpty { "No exercises yet" },
                    ),
                    onOpen = { draft.page = Page.OneRoutine(routine.id) },
                    isFirst = i == 0,
                    isLast = i == program.routines.lastIndex,
                    reordered = reordered,
                    onMove = { down -> draft.change(program.copy(routines = program.routines.moved(i, down))) },
                )
            }
            ReorderButton(program.routines.size, reordered) { reordered = it }
        }
        UndoButton(draft)
        // The page with every program has this button too, but the first program starts here.
        if (draft.opened.isFirst && program.routines.isEmpty()) BuildWithClaudeButton("Build it with Claude", askForProgram(null, draft.opened.unit))
        LabSecondaryButton("Add a workout", onClick = {
            val new = program.withNewRoutine()
            draft.change(new)
            draft.page = Page.OneRoutine(new.routines.last().id)
        })
        if (program.routines.isNotEmpty()) WeeksCard(draft)
        // Last, because it changes height when its goals arrive.
        if (program.routines.isNotEmpty() && isShown(SET_GOALS_PART)) {
            ProgramGoalsCard(program, if (program.order == Program.Order.WEEKDAYS) draft.weekNow else 1, navigator)
        }
    }
}

@Composable
private fun WeeksCard(draft: Draft) {
    val program = draft.program
    val weeks = program.weeks
    LabCard(title = if (weeks == 1) "Different weeks (optional)" else "$weeks weeks") {
        LabHint("For a block with a deload, or weeks A and B. A new week starts as a copy of the last one.")
        if (weeks > 1 && program.order == Program.Order.WEEKDAYS) {
            Text("This week is")
            LabChips((1..weeks).toList(), setOf(draft.weekNow), { "Week $it" }, { draft.change(program.withWeekNow(it, draft.today, draft.opened.weekStart, draft.opened.lighter)) })
        }
        LabSecondaryButton(if (weeks == 1) "Add a second week" else "Add week ${weeks + 1}", onClick = {
            draft.change(program.withWeekAdded(draft.weekNow, draft.today, draft.opened.weekStart, draft.opened.lighter))
        }, enabled = weeks < 52)
        if (weeks > 1) LabSecondaryButton("Remove week $weeks", onClick = {
            draft.takeOut("week $weeks", program.withLastWeekRemoved(draft.weekNow, draft.today, draft.opened.weekStart, draft.opened.lighter))
        })
    }
}

@Composable
internal fun UndoButton(draft: Draft) {
    draft.undo?.let { (what, _) -> LabSecondaryButton("Undo: bring back $what", onClick = draft::bringBack) }
}

@Composable
internal fun PlanTextField(label: String, value: String, onChange: (String) -> Unit, oneLine: Boolean = true, hint: String? = null) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = hint?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = if (oneLine) ImeAction.Done else ImeAction.Default),
        singleLine = oneLine,
    )
}
