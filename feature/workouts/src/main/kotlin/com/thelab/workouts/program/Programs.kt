package com.thelab.workouts.program

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Editor
import com.thelab.core.data.Exercise
import com.thelab.core.data.ExtraSets
import com.thelab.core.data.LabStore
import com.thelab.core.data.PlannedSwitch
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.activeProgram
import com.thelab.core.data.follow
import com.thelab.core.data.lifePause
import com.thelab.core.data.nextPlannedDay
import com.thelab.core.data.plannedSwitches
import com.thelab.core.data.preferences
import com.thelab.core.data.programs
import com.thelab.core.data.routinesFor
import com.thelab.core.data.routinesOn
import com.thelab.core.data.saveProgram
import com.thelab.core.data.setGoals
import com.thelab.core.data.standstill
import com.thelab.core.data.weekOn
import com.thelab.core.data.workoutInProgress
import com.thelab.core.ui.BuildWithClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.textWithin
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.ProgramInfo
import com.thelab.workouts.Programs
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.lighter.LighterWeekInfo
import com.thelab.workouts.session.ProblemLine
import com.thelab.workouts.session.rememberWorkoutLog
import com.thelab.workouts.setgoals.moreOrFewer
import com.thelab.workouts.setgoals.of
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** Makes a program, or changes the one with [programId]. With [asCopy], it makes a new one that starts out the same. */
@Serializable
internal data class EditProgram(val programId: String? = null, val asCopy: Boolean = false) : NavKey

/** L4: writing and choosing programs. See docs/WORKOUTS.md. */
internal fun EntryProviderScope<NavKey>.programScreens(navigator: Navigator) {
    entry<Programs> { ProgramsScreen(navigator) }
    entry<ProgramInfo> { ProgramInfoScreen(it, navigator) }
    entry<EditProgram> { EditProgramScreen(it, navigator) }
}

/** [active] is the followed program, and [next] what comes next in it. */
private data class Current(val active: Program?, val next: String, val hasPrograms: Boolean)

/** The program the owner follows, and what comes next in it. */
@Composable
internal fun ProgramCard(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { Current(activeProgram(today)?.data, nextText(today), programs(today).any { !it.data.archived }) }
    val current = saved.value
    val active = current?.active
    val open = {
        when {
            active != null -> navigator.open(ProgramInfo(active.programId))
            current?.hasPrograms == false -> navigator.open(EditProgram())
            else -> navigator.open(Programs)
        }
    }
    LabCard(title = active?.name ?: "Your program", icon = LabIcons.program, onClick = open) {
        when {
            saved.unreadable -> LabUnreadable()
            current == null -> LabHint("")
            active != null -> LabHint(current.next)
            current.hasPrograms -> LabHint("You're not following one now. Pick one here.")
            // One line, like while loading, so that the cards below don't move away from under a tap.
            else -> LabHint("Write it the way you train, set by set.")
        }
    }
}

/** What the followed program has today, also when it was moved here from another day. */
private fun Reader.programDay(program: Program, today: LocalDate): List<Routine> =
    if (program.order == Program.Order.WEEKDAYS) routinesOn(program, today, preferences().weekStartsOn, standstill()) else routinesFor(today)

/** What the followed program has next, in words. */
private fun Reader.nextText(today: LocalDate): String {
    val program = activeProgram(today)?.data ?: return ""
    val planned = programDay(program, today).joinToString { it.name }
    if (program.routines.isEmpty()) return "Nothing in it yet"
    if (lifePause() != null) return if (planned.isEmpty()) "On hold until you're back" else "On hold until you're back. Next: $planned"
    if (program.order == Program.Order.NEXT_IN_LINE) return "Next: $planned"
    if (planned.isNotEmpty()) return "Today: $planned"
    val (day, routines) = nextPlannedDay(today) ?: return "No days picked yet"
    val inDays = day.toEpochDay() - today.toEpochDay()
    val name = when {
        inDays == 1L -> "tomorrow"
        inDays < 7 -> "on ${day.dayOfWeek.long}"
        else -> "in $inDays days"
    }
    return "Nothing today. Next: ${routines.joinToString { it.name }} $name"
}

/** Saves right away, and has a sentence to show when that didn't work. */
private class Saver(val problem: String?, val save: (Editor.() -> Unit) -> Unit)

@Composable
private fun rememberSaver(): Saver {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    return Saver(problem) { change ->
        scope.launch { problem = if (runCatching { store.edit(change) }.isSuccess) null else "That didn't save. Nothing was changed. Try again." }
    }
}

@Composable
internal fun Problem(text: String?) {
    if (text != null) Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
}

private data class AllPrograms(val active: Program?, val kept: List<Program>, val putAway: List<Program>, val unit: WeightUnit)

@Composable
private fun ProgramsScreen(navigator: Navigator) {
    val library = ExerciseLibrary.of(LocalContext.current)
    val today = rememberToday()
    val saved = rememberSaved(today) {
        val (putAway, kept) = programs(today).map { it.data }.sortedBy { it.name.lowercase() }.partition { it.archived }
        AllPrograms(activeProgram(today)?.data?.let { withLibrary(library, it) }, kept, putAway, preferences().weightUnit)
    }
    LabScreen(title = "Programs", onBack = navigator::back, bottom = { LabButton("New program", onClick = { navigator.open(EditProgram()) }, icon = LabIcons.add) }) {
        if (saved.unreadable) LabUnreadable()
        val all = saved.value ?: return@LabScreen
        if (all.kept.isEmpty()) LabHint("Keep as many as you like, such as one for a bulk and one for a cut, and switch when you want.")
        for (program in all.kept.sortedBy { it.programId != all.active?.programId }) ProgramLink(program, program.programId == all.active?.programId, navigator)
        BuildWithClaudeButton("Build one with Claude", askForProgram(all.active, all.unit))
        if (all.putAway.isNotEmpty()) {
            Text("Put away", style = MaterialTheme.typography.titleMedium)
            for (program in all.putAway) ProgramLink(program, false, navigator)
        }
    }
}

@Composable
private fun ProgramLink(program: Program, active: Boolean, navigator: Navigator) {
    LabCard(title = program.name, icon = LabIcons.program, onClick = { navigator.open(ProgramInfo(program.programId)) }) {
        if (active) Text("You're following this one", color = MaterialTheme.colorScheme.primary)
        LabHint(program.routines.joinToString { it.name }.ifEmpty { "Nothing in it yet" })
    }
}

/**
 * [week] is which week of a cycle it is now, and [noMax] the exercises with percentages of a max that isn't known.
 * [canStart] is false while a workout is going on.
 */
private data class Info(
    val program: Program?,
    val active: Boolean,
    val nextIds: Set<String>,
    val week: Int,
    val noMax: List<Pair<String, Exercise>>,
    val unit: WeightUnit,
    val canStart: Boolean,
    /** The switches planned with a bulk or cut that are about this program. */
    val switches: List<PlannedSwitch>,
    /** What the app changed about the sets, beside the program. */
    val extraSets: List<ExtraSets>,
)

private fun Reader.info(library: ExerciseLibrary, programId: String, today: LocalDate): Info {
    val program = programs(today).firstOrNull { it.data.programId == programId }?.data?.let { withLibrary(library, it) }
    val active = program != null && activeProgram(today)?.data?.programId == programId
    val byPercent = program?.routines.orEmpty().flatMap { it.exercises }.filter { exercise -> exercise.sets.any { it.percentTenths != null } }
    return Info(
        program = program,
        active = active,
        nextIds = if (active) programDay(program!!, today).map { it.id }.toSet() else emptySet(),
        week = program?.weekOn(today, preferences().weekStartsOn, standstill()) ?: 1,
        noMax = byPercent.map { it.exerciseId to it.exercise }.distinctBy { it.first }.filter { (id, _) -> get(EXERCISE_SETTINGS, id)?.data?.maxG == null },
        unit = preferences().weightUnit,
        canStart = active && workoutInProgress() == null,
        switches = plannedSwitches(today).filter { active || it.program.programId == programId },
        extraSets = setGoals(today)?.extraSets.orEmpty(),
    )
}

@Composable
private fun ProgramInfoScreen(key: ProgramInfo, navigator: Navigator) {
    val library = ExerciseLibrary.of(LocalContext.current)
    val today = rememberToday()
    val saved = rememberSaved(key, today) { info(library, key.programId, today) }
    val saver = rememberSaver()
    val log = rememberWorkoutLog()
    val info = saved.value
    val program = info?.program
    LabScreen(
        title = program?.name ?: "Program",
        onBack = navigator::back,
        bottom = {
            Problem(saver.problem)
            ProblemLine()
            if (program == null) return@LabScreen
            when {
                program.archived -> LabButton("Bring it back", onClick = { saver.save { saveProgram(program.copy(archived = false), today) } })
                info.active -> LabButton("Change it", onClick = { navigator.open(EditProgram(program.programId)) }, icon = LabIcons.edit)
                else -> LabButton("Follow this program", onClick = { saver.save { follow(program.programId, today) } })
            }
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (info == null) return@LabScreen
        if (program == null) return@LabScreen LabHint("This program isn't there anymore.")
        LabHint(aboutText(program, info))
        for ((goal, next) in info.switches) {
            val day = "On ${goal.effectiveFrom.textWithin(today)}, when your ${goal.phase.name.lowercase().replace("maintain", "maintenance")} starts,"
            LabHint(
                when {
                    next.archived -> "$day the plan was to switch to ${next.name}, but it was put away."
                    next.programId == program.programId -> "$day you'll follow this one."
                    else -> "$day you'll switch to ${next.name}."
                },
            )
        }
        for ((id, exercise) in info.noMax) {
            LabCard(title = "No max for ${exercise.name}", onClick = { navigator.open(ExerciseInfo(id)) }) {
                LabHint("The percentages below can't become weights until it has one.")
            }
        }
        for (routine in program.routines) {
            val start = { log.start(program.programId, routine) { id -> navigator.open(DoWorkout(id)) } }
            RoutineCard(routine, program, routine.id in info.nextIds, info.unit, info.extraSets, start.takeIf { info.canStart })
        }
        if (!info.active && !program.archived) LabSecondaryButton("Change it", onClick = { navigator.open(EditProgram(program.programId)) }, icon = LabIcons.edit)
        LabSecondaryButton("Make a copy", onClick = { navigator.open(EditProgram(program.programId, asCopy = true)) }, icon = LabIcons.copy)
        LabSecondaryButton("All programs", onClick = { navigator.openFresh(Programs) }, icon = LabIcons.list)
        if (info.active) LabSecondaryButton("Take a lighter week", onClick = { navigator.open(LighterWeekInfo) }, icon = LabIcons.lighter)
        if (info.active) LabSecondaryButton("Stop following", onClick = { saver.save { follow(null, today) } }, icon = LabIcons.hold)
        if (!program.archived) LabSecondaryButton("Put it away", onClick = { saver.save { saveProgram(program.copy(archived = true), today) } }, icon = LabIcons.backup)
    }
}

private fun aboutText(program: Program, info: Info): String {
    val order = when {
        program.order == Program.Order.NEXT_IN_LINE -> "Next in line, whenever you train."
        program.cycleWeeks > 1 -> "Fixed days, over ${program.cycleWeeks} weeks. This is week ${info.week}."
        else -> "Fixed days."
    }
    return when {
        program.archived -> "Put away. Workouts you did with it stay in your history."
        info.active -> "You're following this one. $order"
        else -> order
    }
}

private fun extraText(sets: Int) = if (sets == 0) null else "${sets.moreOrFewer()} a week for now, by the app"

@Composable
private fun RoutineCard(routine: Routine, program: Program, next: Boolean, unit: WeightUnit, extraSets: List<ExtraSets>, onStart: (() -> Unit)?) {
    LabCard(title = routine.name) {
        if (next) Text(if (program.order == Program.Order.NEXT_IN_LINE) "Next" else "Today", color = MaterialTheme.colorScheme.primary)
        if (program.order == Program.Order.WEEKDAYS) LabHint(routine.whenText())
        routine.note?.let { LabHint(it) }
        if (routine.exercises.isEmpty()) LabHint("No exercises yet")
        for (exercise in routine.exercises) {
            Text(exercise.exercise.name, style = MaterialTheme.typography.bodyLarge)
            LabHint(listOfNotNull(exercise.setsText(unit), extraText(extraSets.of(exercise)), exercise.restS?.let { "Rest ${timeText(it)}" }, routine.supersetText(exercise), exercise.note).joinToString("\n"))
        }
        if (onStart != null) LabSecondaryButton("Start ${routine.name}", onClick = onStart, icon = LabIcons.start)
    }
}
