package com.thelab.workouts.cardio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.Reader
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.doneSets
import com.thelab.core.data.isCardio
import com.thelab.core.data.preferences
import com.thelab.core.data.weekStart
import com.thelab.core.isShown
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.library.ExercisePicker
import com.thelab.workouts.session.ProblemLine
import com.thelab.workouts.session.rememberWorkoutLog
import kotlinx.serialization.Serializable
import java.time.LocalDate

val CARDIO_PART = FeaturePart("workouts.cardio", "Cardio card", "Starts a run, a ride or a class without a program.")

/** Every cardio exercise. A tap starts a workout with it, or adds it to the one that is going on. */
@Serializable
internal data object PickCardio : NavKey

internal fun EntryProviderScope<NavKey>.cardioScreens(navigator: Navigator) {
    entry<PickCardio> { PickCardioScreen(navigator) }
}

/** @property times how many workouts had cardio in them. */
internal data class CardioWeek(val times: Int, val seconds: Long)

/** What was done in finished workouts since the week of [today] began. */
internal fun Reader.cardioWeek(today: LocalDate): CardioWeek {
    val cardio = between(WORKOUT, today.weekStart(preferences().weekStartsOn), today).filter { it.data.endedAt != null }
        .map { it.data.doneSets.filter { (exercise, _) -> exercise.isCardio } }.filter { it.isNotEmpty() }
    return CardioWeek(cardio.size, cardio.flatten().sumOf { (_, set) -> set.seconds ?: 0 })
}

/** Such as "This week: 2 times, 55 min". */
internal fun CardioWeek.text(): String {
    if (times == 0) return "A run, a ride or a class, without a plan."
    val minutes = (seconds + 30) / 60
    val length = if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
    return "This week: " + listOfNotNull(if (times == 1) "once" else "$times times", length.takeIf { minutes > 0 }).joinToString(", ")
}

@Composable
internal fun CardioCard(navigator: Navigator) {
    if (!isShown(CARDIO_PART)) return
    val today = rememberToday()
    val saved = rememberSaved(today) { cardioWeek(today) }
    LabCard(title = "Cardio", icon = LabIcons.cardio, onClick = { navigator.open(PickCardio) }) {
        // Always one line, also while loading, so that the cards below don't move away from under a tap.
        if (saved.unreadable) LabUnreadable() else LabHint(saved.value?.text().orEmpty())
    }
}

@Composable
private fun PickCardioScreen(navigator: Navigator) {
    val log = rememberWorkoutLog()
    // The page still takes taps while it closes.
    var picked by remember { mutableStateOf(false) }
    ExercisePicker("Cardio", navigator, onBack = navigator::back, cardio = true, onPick = pick@{ choice ->
        if (picked && log.failure == null) return@pick
        picked = true
        log.startCardio(choice.id) { workoutId ->
            navigator.close(PickCardio)
            navigator.open(DoWorkout(workoutId))
        }
    }, bottom = if (log.failure == null) null else ({ ProblemLine() }))
}
