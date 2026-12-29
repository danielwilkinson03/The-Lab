package com.thelab.workouts.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.Muscle
import com.thelab.core.data.MuscleSets
import com.thelab.core.data.Reader
import com.thelab.core.data.SetGoal
import com.thelab.core.data.muscleSets
import com.thelab.core.data.preferences
import com.thelab.core.data.progress
import com.thelab.core.data.setGoals
import com.thelab.core.data.weekStart
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.workouts.adjust.AdjustSetsInfo
import com.thelab.workouts.body.BODY_MAP_PART
import com.thelab.workouts.body.BodyMap
import com.thelab.workouts.library.MuscleGroup
import com.thelab.workouts.library.label
import com.thelab.workouts.setgoals.EditSetGoals
import com.thelab.workouts.setgoals.SET_GOALS_PART
import com.thelab.workouts.setgoals.label
import com.thelab.workouts.setgoals.share
import com.thelab.workouts.setgoals.text
import com.thelab.workouts.setgoals.verdict
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** How many sets each muscle got in a week. */
@Serializable
internal data object WeeklySets : NavKey

/**
 * @property before the week before it, to compare with.
 * @property goals those that applied at the end of the week.
 */
internal data class Week(val start: LocalDate, val sets: Map<Muscle, MuscleSets>, val before: Map<Muscle, MuscleSets>, val goals: List<SetGoal> = emptyList()) {
    val total = sets.values.sumOf { it.main }

    /** One line for each goal. */
    fun goalRows(today: LocalDate): List<Row> = goals.progress(sets).map { progress ->
        val muscles = progress.goal.muscles
        val parts = muscles.filter { main(it) > 0 }.joinToString { "${it.label} ${main(it)}" }
        Row(
            progress.goal.label,
            progress.text,
            listOfNotNull(
                progress.verdict(going = isGoing(today)),
                parts.takeIf { muscles.size > 1 && it.isNotEmpty() },
                // A set can help several muscles of an area, so their helpers don't add up.
                helping(muscles.first()).takeIf { muscles.size == 1 },
                "${muscles.sumOf { before[it]?.main ?: 0 }} the week before",
            ).joinToString(" · "),
            progress.share,
        )
    }

    /** One line for each muscle without a goal. One that got nothing this week is still there if it was trained the week before. */
    fun otherRows(): List<Row> {
        val inGoals = goals.flatMap { it.muscles }.toSet()
        val muscles = MuscleGroup.entries.flatMap { it.muscles.toList() }.filter { it !in inGoals && (it in sets || (before[it]?.main ?: 0) > 0) }
        val most = muscles.maxOfOrNull(::main) ?: 0
        return muscles.map {
            Row(it.label, setsText(main(it)), listOfNotNull(helping(it), "${before[it]?.main ?: 0} the week before").joinToString(" · "), if (most == 0) 0f else main(it).toFloat() / most)
        }
    }

    fun isGoing(today: LocalDate) = today <= start.plusDays(6)

    private fun main(muscle: Muscle) = sets[muscle]?.main ?: 0

    private fun helping(muscle: Muscle) = sets[muscle]?.helping?.takeIf { it > 0 }?.let { "$it more as a helper" }

    /** @property share how far its bar is filled. */
    data class Row(val label: String, val value: String, val hint: String, val share: Float)
}

internal const val WHAT_COUNTS =
    "Each working set counts once, for the exercise's main muscle. Warm-ups, runs, rides and carries don't count, and a drop set is part of the set before it."

internal fun Reader.week(today: LocalDate, weeksAgo: Long, withGoals: Boolean): Week {
    val start = today.weekStart(preferences().weekStartsOn).minusWeeks(weeksAgo)
    val end = start.plusDays(6)
    return Week(start, muscleSets(start, end), muscleSets(start.minusWeeks(1), start.minusDays(1)), if (withGoals) setGoals(end)?.goals.orEmpty() else emptyList())
}

@Composable
internal fun WeeklySetsScreen(navigator: Navigator) {
    val today = rememberToday()
    var weeksAgo by rememberSaveable { mutableLongStateOf(0) }
    val withGoals = isShown(SET_GOALS_PART)
    val saved = rememberSaved(today, weeksAgo, withGoals) { week(today, weeksAgo, withGoals) }
    LabScreen(
        title = "Weekly sets",
        onBack = navigator::back,
        actions = { AskClaudeButton(saved.value?.let { askAbout(it, today) }) },
        bottom = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LabSecondaryButton("Week before", { weeksAgo++ }, Modifier.weight(1f))
                LabSecondaryButton("Week after", { weeksAgo-- }, Modifier.weight(1f), enabled = weeksAgo > 0)
            }
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        val week = saved.value ?: return@LabScreen
        val title = when (weeksAgo) {
            0L -> "This week"
            1L -> "Last week"
            else -> "Week of ${week.start.text(today)}"
        }
        val goals = week.goalRows(today)
        val others = week.otherRows()
        LabCard(title = "$title · ${setsText(week.total)}", icon = LabIcons.bars) {
            if (goals.isEmpty() && others.isEmpty()) LabHint("No sets in finished workouts.")
            Rows(goals.ifEmpty { others })
        }
        if (goals.isNotEmpty() && others.isNotEmpty()) LabCard(title = "Without a goal") { Rows(others) }
        if (weeksAgo == 0L && isShown(BODY_MAP_PART)) LabSecondaryButton("See it on a body", { navigator.open(BodyMap) }, icon = LabIcons.body)
        if (withGoals) LabSecondaryButton(if (goals.isEmpty()) "Set weekly goals" else "Change your goals", { navigator.open(EditSetGoals) }, icon = LabIcons.goal)
        if (goals.isNotEmpty()) LabSecondaryButton("Sets that adjust themselves", { navigator.open(AdjustSetsInfo) }, icon = LabIcons.adjust)
        LabHint(WHAT_COUNTS, Modifier.padding(horizontal = 16.dp))
    }
}

@Composable
private fun Rows(rows: List<Week.Row>) {
    for (row in rows) {
        Line(row.label, row.value, hint = row.hint)
        LabBar(row.share)
    }
}
