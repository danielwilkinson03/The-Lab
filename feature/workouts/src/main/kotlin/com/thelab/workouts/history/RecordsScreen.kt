package com.thelab.workouts.history

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.Best
import com.thelab.core.data.BestSet
import com.thelab.core.data.Reader
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.finishedWorkouts
import com.thelab.core.data.preferences
import com.thelab.core.data.records
import com.thelab.core.data.sessions
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.session.text
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** The records of every exercise, the one done last first. */
@Serializable
internal data object Records : NavKey

/** @property name as it was called in the last workout, so that a deleted exercise keeps its records. */
internal data class ExerciseRecords(val exerciseId: String, val name: String, val records: List<BestSet>)

private fun Reader.allRecords(): Pair<WeightUnit, List<ExerciseRecords>> {
    val lifts = finishedWorkouts(Int.MAX_VALUE).sessions().map { (id, sessions) ->
        ExerciseRecords(id, sessions.first().sets.last().first.exercise.name, sessions.records())
    }
    return preferences().weightUnit to lifts.filter { it.records.isNotEmpty() }
}

@Composable
internal fun RecordsScreen(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved { allRecords() }
    val maxShown = isShown(ESTIMATED_MAX_PART)
    val shown = saved.value?.let { (_, lifts) ->
        lifts.map { lift -> lift.copy(records = lift.records.filter { maxShown || it.best != Best.ESTIMATED_MAX }) }.filter { it.records.isNotEmpty() }
    }
    LabScreen(
        title = "Records",
        onBack = navigator::back,
        actions = { AskClaudeButton(shown?.let { askAbout(it, saved.value!!.first, today) }) },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (shown == null) return@LabScreen
        val unit = saved.value!!.first
        if (shown.isEmpty()) LabHint("Your best sets show up here after your first finished workout.")
        for (lift in shown) {
            LabCard(title = lift.name, onClick = { navigator.open(ExerciseInfo(lift.exerciseId)) }) { RecordLines(lift.records, unit, today) }
        }
    }
}

/** The set behind a record, unless that says the same thing twice. */
internal fun BestSet.from(unit: WeightUnit): String? =
    set.text(tracking, unit).takeIf { best == Best.ESTIMATED_MAX || best == Best.WEIGHT || set.weightG != null }

@Composable
internal fun RecordLines(records: List<BestSet>, unit: WeightUnit, today: LocalDate) {
    for (record in records) {
        Line(record.label(), record.valueText(unit), hint = listOfNotNull(record.from(unit), record.day.text(today)).joinToString(" · "))
    }
}
