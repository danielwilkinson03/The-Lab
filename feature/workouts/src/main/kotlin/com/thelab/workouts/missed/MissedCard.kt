package com.thelab.workouts.missed

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.thelab.core.OnePerApp
import com.thelab.core.data.AutoMode
import com.thelab.core.data.PastChange
import com.thelab.core.data.Reader
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.modeOf
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.Saved
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.library.label
import com.thelab.workouts.program.long
import com.thelab.workouts.session.WorkoutLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

/**
 * What there is to say about missed workouts.
 *
 * @property week a better week, to say yes or no to.
 * @property madeToday what was rearranged today, to show it and offer Undo.
 */
internal data class MissedNews(val today: LocalDate, val declinedOn: LocalDate?, val mode: AutoMode, val week: Rearranged?, val madeToday: PastChange?)

private fun Reader.missedNews(today: LocalDate, declinedOn: LocalDate?): MissedNews {
    val lastChange = automaticChanges(today, 1, MISSED_WORKOUTS).firstOrNull()?.takeIf { it.data.day == today && it.data.undoneAt == null }
    return MissedNews(today, declinedOn, modeOf(MISSED_WORKOUTS), rearranged(today, declinedOn), lastChange)
}

/** Reads the news, and rearranges the week by itself when the owner chose that. */
@Composable
internal fun rememberMissedNews(): Saved<MissedNews> {
    val context = LocalContext.current
    val today = rememberToday()
    val declinedOn by Declined.of(context).day.collectAsState()
    val saved = rememberSaved(today, declinedOn) { missedNews(today, declinedOn) }
    val news = saved.value
    val week = news?.week
    if (week != null && news.mode == AutoMode.DO_IT) {
        LaunchedEffect(news) { WorkoutLog.of(context).rearrange(week, news.today, news.declinedOn, byItself = true) }
    }
    return saved
}

/** Remembers the last "no". It is only about what is on screen, so it isn't part of the saved data. */
internal class Declined private constructor(app: Context) {
    private val saved = app.getSharedPreferences("missed_workouts", Context.MODE_PRIVATE)
    private val last = MutableStateFlow(saved.getLong("declined_on", 0).takeIf { it > 0 }?.let(LocalDate::ofEpochDay))
    val day: StateFlow<LocalDate?> get() = last

    fun say(today: LocalDate) {
        saved.edit().putLong("declined_on", today.toEpochDay()).apply()
        last.value = today
    }

    companion object {
        private val one = OnePerApp { Declined(it) }

        fun of(context: Context): Declined = one.of(context)
    }
}

/** Offers a better week after a missed workout, or shows the one that was made today. */
@Composable
internal fun MissedCard(news: MissedNews) {
    val context = LocalContext.current
    val log = WorkoutLog.of(context)
    val (today, declinedOn, mode, week, made) = news
    if (week != null && mode == AutoMode.ASK) {
        LabCard(title = "Make up for ${week.missed.names()}", icon = LabIcons.missed) {
            LabHint("${week.missed.plannedText()} Your week could go like this:")
            for (line in week.lines(today)) Text(line)
            LabHint(week.setsText())
            LabButton("Rearrange my week", onClick = { log.rearrange(week, today, declinedOn, byItself = false) }, Modifier.padding(top = 8.dp))
            LabSecondaryButton("Leave it as it is", onClick = { Declined.of(context).say(today) })
        }
    } else if (made != null) {
        LabCard(title = "Your week was rearranged", icon = LabIcons.missed) {
            Text(made.data.title)
            LabHint(made.data.why)
            if (made.canUndo) LabSecondaryButton("Undo", onClick = { log.undoRearranged(made.id) })
        }
    }
}

/** One line under the workout of the day on Today, or `null` when there is nothing to answer. */
internal fun MissedNews.todayText(): String? =
    week?.takeIf { mode == AutoMode.ASK }?.let { "${it.missed.names()} can still fit into your week. Tap to see how." }

/** Such as "Upper A and Lower A". */
private fun List<Due>.names() = map { it.name }.distinct().inWords()

private fun List<String>.inWords() = if (size < 2) joinToString() else dropLast(1).joinToString() + " and " + last()

private fun LocalDate.name(today: LocalDate) = when (this) {
    today -> "today"
    today.plusDays(1) -> "tomorrow"
    else -> dayOfWeek.long
}

/** Such as "It was planned for Monday." */
private fun List<Due>.plannedText() =
    if (size == 1) "It was planned for ${first().day.dayOfWeek.long}." else map { "${it.name} was planned for ${it.day.dayOfWeek.long}" }.inWords() + "."

private fun Extra.text(to: Due): String {
    val more = if (to.exercises.any { it.exerciseId == exercise.exerciseId }) " more" else ""
    return "$sets$more ${if (sets == 1) "set" else "sets"} of ${exercise.exercise.name}"
}

/** One line for each workout that changes, by day. */
internal fun Rearranged.lines(today: LocalDate): List<String> = placed.sortedBy { it.day }.map { (due, day, extras) ->
    val name = "${due.name} ${if (day <= today.plusDays(1)) "" else "on "}${day.name(today)}"
    val from = if (day == due.day) "" else ", from ${due.day.name(today)}"
    val more = if (extras.isEmpty()) "" else ", with ${extras.map { it.text(due) }.inWords()}"
    "$name$from$more"
}

/** Such as "Sets this week: chest 5 of 6, lats 6 of 6." */
internal fun Rearranged.setsText() =
    "Sets this week: ${muscles.joinToString { "${it.muscle.label.lowercase()} ${it.got} of ${it.planned}" }}."

/** The change in the list of everything automatic, where it is read on later days too: so with the names of the days. */
internal fun Rearranged.title(): String = placed.sortedBy { it.day }.joinToString("; ") { (due, day, extras) ->
    val more = if (extras.isEmpty()) "" else extras.map { it.text(due) }.inWords()
    val moved = "${due.name} from ${due.day.dayOfWeek.long} to ${day.dayOfWeek.long}"
    when {
        day == due.day -> "$more added to ${due.name} on ${day.dayOfWeek.long}"
        more.isEmpty() -> moved
        else -> "$moved, with $more"
    }
}

internal fun Rearranged.reason(): String =
    "${missed.map { "${it.name} on ${it.day.dayOfWeek.long}" }.inWords()} ${if (missed.size == 1) "wasn't" else "weren't"} done. ${setsText()}"
