package com.thelab.workouts.setgoals

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.thelab.core.Navigator
import com.thelab.core.data.Program
import com.thelab.core.data.SetProgress
import com.thelab.core.data.setGoals
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.history.Line
import com.thelab.workouts.library.label
import com.thelab.workouts.program.weeks

/** What a program that is being written has for each muscle, next to the goals. [weekNow] is the week to start on. */
@Composable
internal fun ProgramGoalsCard(program: Program, weekNow: Int, navigator: Navigator) {
    val today = rememberToday()
    // In a list, because "no goals yet" is an answer too.
    val saved = rememberSaved(today) { listOfNotNull(setGoals(today)) }
    var picked by rememberSaveable { mutableIntStateOf(weekNow) }
    val week = picked.coerceAtMost(program.weeks)
    LabCard(title = "Sets a week for each muscle", icon = LabIcons.bars) {
        if (saved.unreadable) LabUnreadable()
        val now = (saved.value ?: return@LabCard).firstOrNull()
        val goals = now?.goals.orEmpty()
        val planned = program.plannedWeek(week, now?.workoutsAWeek, now?.extraSets.orEmpty())
        if (program.weeks > 1) LabChips((1..program.weeks).toList(), setOf(week), { "Week $it" }, { picked = it })
        for (progress in goals.map { SetProgress(it, planned.of(it.muscles)) }) {
            Line(progress.goal.label, progress.text, hint = progress.verdict())
            LabBar(progress.share)
        }
        val others = planned.muscles - goals.flatMap { it.muscles }.toSet()
        if (others.isNotEmpty()) LabHint(others.joinToString(prefix = if (goals.isEmpty()) "In this program: " else "Without a goal: ") { "${it.label} ${planned.of(listOf(it))}" })
        planned.extra(planned.muscles).takeIf { it != 0 }?.let { LabHint("Counts ${it.moreOrFewer()} a week that the app changed beside this program.") }
        LabHint(if (goals.isEmpty()) "Set a goal for the muscles you care about, and see here what's short or over." else planned.basis)
        LabSecondaryButton(if (goals.isEmpty()) "Set goals" else "Change your goals", onClick = { navigator.open(EditSetGoals) })
    }
}
