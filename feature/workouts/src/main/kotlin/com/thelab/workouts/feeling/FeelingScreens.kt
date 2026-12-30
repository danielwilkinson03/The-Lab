package com.thelab.workouts.feeling

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.Feeling
import com.thelab.core.data.Readiness
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.nextSet
import com.thelab.core.data.preferences
import com.thelab.core.isShown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.workouts.easier.Befores
import com.thelab.workouts.easier.NOT_FEELING_IT_PART
import com.thelab.workouts.easier.makeRestEasier
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import com.thelab.workouts.session.ProblemLine
import com.thelab.workouts.session.rememberWorkoutLog
import kotlinx.serialization.Serializable
import java.time.LocalDate

val FEELING_PART = FeaturePart(
    "workouts.feeling", "How do you feel?", "Three taps before training: sleep, muscles and energy. Suggests to push, train as planned or go easier. Also lets \"What works for me\" look at your sleep.",
)

/** The three questions for a workout that was just started, for whoever didn't see them on the Workouts tab. */
@Serializable
internal data class HowDoYouFeel(val workoutId: String) : NavKey

/** The questions with the suggestion below them. They always take the same room, so that no button below moves away from a finger. */
@Composable
internal fun FeelingQuestions(day: LocalDate, advice: FeelingAdvice, workoutName: String, unit: WeightUnit, ease: WayToEase) {
    val log = rememberWorkoutLog()
    // Android makes large text grow less than small text, so both sizes go by the text that has to fit.
    val (labels, lines) = with(LocalDensity.current) { 16.sp.toDp() * 4.2f to 20.sp.toDp() * 4.4f }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        for (question in Feeling.Question.entries) {
            val answer = advice.feeling?.get(question)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(question.label, Modifier.width(labels), maxLines = 1)
                LabChoice<Int?>(
                    Feeling.ANSWERS.toList(), answer, { it.toString() },
                    // A second tap takes the answer back.
                    onChange = { log.feel(day, question, it.takeIf { it != answer }) },
                    Modifier.weight(1f), say = { "${question.label} $it of 5" },
                )
            }
        }
        Column(Modifier.fillMaxWidth().heightIn(min = lines).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            val text = advice.text(workoutName, unit, ease)
            if (text == null) return@Column LabHint("1 is rough, 5 is great. For muscles, 1 is very sore.")
            Text(advice.readiness!!.title, style = MaterialTheme.typography.titleLarge)
            LabHint(text)
        }
    }
}

@Composable
internal fun FeelingScreen(key: HowDoYouFeel, navigator: Navigator) {
    val log = rememberWorkoutLog()
    val befores = Befores.of(LocalContext.current)
    val estimates = isShown(ESTIMATED_MAX_PART)
    val saved = rememberSaved(key.workoutId, estimates) {
        val workout = get(WORKOUT, key.workoutId)?.data
        Triple(workout, workout?.let { feelingAdvice(it.day, estimates, key.workoutId) { it } }, preferences().weightUnit)
    }
    val (workout, advice, unit) = saved.value ?: Triple(null, null, null)
    // It was deleted on the page below this one.
    if (saved.value != null && workout == null) LaunchedEffect(Unit) { navigator.close(key) }
    val ease = when {
        workout?.easier == true -> WayToEase.IS_EASIER
        !isShown(NOT_FEELING_IT_PART) || workout?.nextSet == null -> WayToEase.NONE
        else -> WayToEase.BUTTON_HERE
    }
    LabScreen("How do you feel?", onBack = navigator::back, bottom = {
        ProblemLine()
        if (advice?.readiness == Readiness.EASIER && ease == WayToEase.BUTTON_HERE) {
            LabButton("Not feeling it", onClick = {
                log.makeRestEasier(key.workoutId, befores)
                navigator.close(key)
            }, icon = LabIcons.easier)
        } else {
            LabButton("Back to the workout", onClick = { navigator.close(key) })
        }
    }) {
        if (saved.unreadable) LabUnreadable()
        if (workout == null || advice == null || unit == null) return@LabScreen
        LabCard(title = workout.name, icon = LabIcons.question) { FeelingQuestions(workout.day, advice, workout.name, unit, ease) }
    }
}
