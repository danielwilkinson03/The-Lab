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
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.text
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** The records of every exercise, the one done last first. */
@Serializable
internal data object Records : NavKey

/** @property name as it was called in the last workout, so that a deleted exercise keeps its records. */
private data class ExerciseRecords(val exerciseId: String, val name: String, val records: List<BestSet>)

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
    LabScreen(title = "Records", onBack = navigator::back) {
        if (saved.unreadable) LabUnreadable()
        val (unit, lifts) = saved.value ?: return@LabScreen
        if (lifts.isEmpty()) LabHint("Your best sets show up here after your first finished workout.")
        val maxShown = isShown(ESTIMATED_MAX_PART)
        for (lift in lifts) {
            val records = lift.records.filter { maxShown || it.best != Best.ESTIMATED_MAX }
            if (records.isEmpty()) continue
            LabCard(title = lift.name, onClick = { navigator.open(ExerciseInfo(lift.exerciseId)) }) { RecordLines(records, unit, today) }
        }
    }
}

@Composable
internal fun RecordLines(records: List<BestSet>, unit: WeightUnit, today: LocalDate) {
    for (record in records) {
        // The set behind it, unless that says the same thing twice.
        val from = record.set.text(record.tracking, unit).takeIf { record.best == Best.ESTIMATED_MAX || record.best == Best.WEIGHT || record.set.weightG != null }
        Line(record.label(), record.valueText(unit), hint = listOfNotNull(from, record.day.text(today)).joinToString(" · "))
    }
}
