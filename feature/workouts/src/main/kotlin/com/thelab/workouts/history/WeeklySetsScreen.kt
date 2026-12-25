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
import com.thelab.core.data.muscleSets
import com.thelab.core.data.preferences
import com.thelab.core.data.weekStart
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.workouts.library.MuscleGroup
import com.thelab.workouts.library.label
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** How many sets each muscle got in a week. */
@Serializable
internal data object WeeklySets : NavKey

/** @property before the week before it, to compare with. */
internal data class Week(val start: LocalDate, val sets: Map<Muscle, MuscleSets>, val before: Map<Muscle, MuscleSets>) {
    /** A muscle that got nothing this week is still there if it was trained the week before. */
    val muscles = MuscleGroup.entries.flatMap { it.muscles.toList() }.filter { it in sets || (before[it]?.main ?: 0) > 0 }
    val total = sets.values.sumOf { it.main }

    fun main(muscle: Muscle) = sets[muscle]?.main ?: 0

    /** What stands below a muscle's own sets. */
    fun hint(muscle: Muscle): String {
        val helping = sets[muscle]?.helping ?: 0
        return listOfNotNull("$helping more as a helper".takeIf { helping > 0 }, "${before[muscle]?.main ?: 0} the week before").joinToString(" · ")
    }
}

internal const val WHAT_COUNTS =
    "Each working set counts once, for the exercise's main muscle. Warm-ups, runs, rides and carries don't count, and a drop set is part of the set before it."

private fun Reader.week(today: LocalDate, weeksAgo: Long): Week {
    val start = today.weekStart(preferences().weekStartsOn).minusWeeks(weeksAgo)
    return Week(start, muscleSets(start, start.plusDays(6)), muscleSets(start.minusWeeks(1), start.minusDays(1)))
}

@Composable
internal fun WeeklySetsScreen(navigator: Navigator) {
    val today = rememberToday()
    var weeksAgo by rememberSaveable { mutableLongStateOf(0) }
    val saved = rememberSaved(today, weeksAgo) { week(today, weeksAgo) }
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
        LabCard(title = "$title · ${setsText(week.total)}") {
            if (week.muscles.isEmpty()) LabHint("No sets in finished workouts.")
            val most = week.muscles.maxOfOrNull(week::main) ?: 0
            for (muscle in week.muscles) {
                Line(muscle.label, setsText(week.main(muscle)), hint = week.hint(muscle))
                LabBar(if (most == 0) 0f else week.main(muscle).toFloat() / most)
            }
        }
        LabHint(WHAT_COUNTS, Modifier.padding(horizontal = 16.dp))
    }
}
