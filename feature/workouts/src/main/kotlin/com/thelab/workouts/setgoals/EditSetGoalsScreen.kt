package com.thelab.workouts.setgoals

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.LabStore
import com.thelab.core.data.SetGoal
import com.thelab.core.data.SetGoals
import com.thelab.core.data.saveSetGoals
import com.thelab.core.data.setGoals
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.confirmLeaving
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.program.PlanNumber
import com.thelab.workouts.program.Problem
import com.thelab.workouts.program.rememberNumberForm
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Changes the goals. They apply to the whole of this week and to later ones. */
@Serializable
internal data object EditSetGoals : NavKey

/** [saved] is `null` when no goals were ever set. */
private class Opened(val saved: SetGoals?)

@Composable
internal fun EditSetGoalsScreen(navigator: Navigator) {
    val store = LabStore.of(LocalContext.current)
    val today = rememberToday()
    // Read once, not watched: a form that is being filled in must not change by itself.
    val loaded by produceState<Result<Opened>?>(null) { value = runCatching { store.read { Opened(setGoals(today)) } } }
    val opened = loaded?.getOrNull()
    if (opened != null) return Form(opened.saved, navigator)
    LabScreen(title = TITLE, onBack = navigator::back) { if (loaded?.isFailure == true) LabUnreadable() }
}

private const val TITLE = "Weekly set goals"
private const val MOST_WORKOUTS = 7

@Composable
private fun Form(saved: SetGoals?, navigator: Navigator) {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    val today = rememberToday()
    val goals = saved?.goals.orEmpty()
    // One for each of AREAS, and 0 where there is no goal.
    val start = remember { AREAS.map { area -> goals.firstOrNull { it.muscles.toSet() == area.toSet() }?.sets ?: 0 } }
    var sets by rememberSaveable { mutableStateOf(ArrayList(start)) }
    var workoutsAWeek by rememberSaveable { mutableStateOf(saved?.workoutsAWeek) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    val numbers = AREAS.mapIndexed { i, area ->
        val label = SetGoal(area, 1).label
        PlanNumber("$i", if (area.size > 1) "Whole ${label.lowercase()}" else label, sets[i].takeIf { it > 0 }?.toBigDecimal(), digits = 2) { typed ->
            sets = ArrayList(sets).apply { set(i, typed?.toInt() ?: 0) }
        }
    }
    val form = rememberNumberForm(numbers)
    val leave = confirmLeaving(changed = sets != start || workoutsAWeek != saved?.workoutsAWeek, onLeave = navigator::back)

    fun save() {
        if (saving) return
        form.commit()
        saving = true
        val new = AREAS.zip(sets).filter { it.second > 0 }.map { (area, wanted) -> SetGoal(area, wanted) } +
            // One this form has no place for must not disappear.
            goals.filter { goal -> AREAS.none { it.toSet() == goal.muscles.toSet() } }
        scope.launch {
            if (runCatching { store.edit { saveSetGoals(new, workoutsAWeek, today) } }.isSuccess) return@launch navigator.close(EditSetGoals)
            problem = "That didn't save. Nothing was changed. Try again."
            saving = false
        }
    }

    LabScreen(
        title = TITLE,
        onBack = {
            form.commit()
            leave()
        },
        bottom = {
            if (form.isTyping) with(form) { Pad() }
            Problem(problem)
            // Also while typing: few people want a goal for everything, and "Next" goes through it all.
            LabButton("Save", onClick = { save() }, enabled = !saving)
        },
    ) {
        LabHint("How many sets you want in a week. Leave a muscle empty for no goal. Each set counts once, for the exercise's main muscle.")
        for (section in Section.entries) {
            LabCard(title = section.title) {
                val ids = section.areas.map { "${AREAS.indexOf(it)}" }
                // The whole area gets a row to itself, above its parts.
                val (whole, parts) = ids.partition { section.areas[ids.indexOf(it)].size > 1 }
                for (row in whole.chunked(1) + parts.chunked(2)) form.Fields(*row.toTypedArray())
            }
        }
        LabCard(title = "Workouts a week") {
            LabHint("Only for a program that is next in line, because it has no days to count from.")
            LabChips(
                listOf(null) + (1..maxOf(MOST_WORKOUTS, saved?.workoutsAWeek ?: 0)),
                setOf(workoutsAWeek),
                { if (it == null) "Each workout once" else "$it" },
                { workoutsAWeek = it },
            )
        }
    }
}
