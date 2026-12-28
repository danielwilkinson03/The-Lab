package com.thelab.workouts.adjust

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
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.OnePerApp
import com.thelab.core.data.AutoMode
import com.thelab.core.data.PastChange
import com.thelab.core.data.Reader
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.modeOf
import com.thelab.core.data.preferences
import com.thelab.core.data.setGoals
import com.thelab.core.data.undoAutomatic
import com.thelab.core.data.weekStart
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.Saved
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.workouts.history.Line
import com.thelab.workouts.history.setsText
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.lighter.Problem
import com.thelab.workouts.lighter.rememberSaver
import com.thelab.workouts.session.now
import com.thelab.workouts.setgoals.SET_GOALS_PART
import com.thelab.workouts.setgoals.label
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.time.LocalDate
import kotlin.math.abs

/** What the app would change about the sets this week, and why. */
@Serializable
internal data object AdjustSetsInfo : NavKey

internal fun EntryProviderScope<NavKey>.adjustScreens(navigator: Navigator) {
    entry<AdjustSetsInfo> { AdjustSetsScreen(navigator) }
}

/**
 * What the card and the page show.
 *
 * @property check `null` without goals.
 * @property open whether this week's question still has no answer.
 * @property last the app's last change, this week's or an older one.
 * @property hasExtra whether any exercise has other sets than the program says.
 */
internal data class SetNews(
    val today: LocalDate, val mode: AutoMode, val check: SetCheck?, val open: Boolean, val last: PastChange?, val hasExtra: Boolean,
) {
    val asks get() = open && mode == AutoMode.ASK && check?.changes.orEmpty().isNotEmpty()
    val doesIt get() = open && mode == AutoMode.DO_IT && check?.changes.orEmpty().isNotEmpty()
}

internal fun Reader.setNews(today: LocalDate, library: ExerciseLibrary, declinedOn: LocalDate?): SetNews {
    val mode = modeOf(ADJUST_SETS)
    val declined = declinedOn != null && declinedOn <= today && declinedOn >= today.weekStart(preferences().weekStartsOn)
    val open = !declined && !changedThisWeek(today)
    return SetNews(
        today, mode, if (mode == AutoMode.OFF) null else checkSets(today, library), open,
        automaticChanges(today, 1, ADJUST_SETS).firstOrNull(), setGoals(today)?.extraSets.orEmpty().isNotEmpty(),
    )
}

/** Reads the news, and makes this week's change by itself when the owner chose that. */
@Composable
internal fun rememberSetNews(): Saved<SetNews> {
    val context = LocalContext.current
    val library = ExerciseLibrary.of(context)
    val today = rememberToday()
    val saver = rememberSaver()
    val shown = isShown(SET_GOALS_PART)
    val declinedOn by NotThisWeek.of(context).day.collectAsState()
    val saved = rememberSaved(today, declinedOn) { setNews(today, library, declinedOn) }
    val doesIt = shown && saved.value?.doesIt == true
    LaunchedEffect(doesIt, today) { if (doesIt) saver.save { adjustSets(library, now(), byItself = true) } }
    return saved
}

/** Remembers the last "no". It is only about what is on screen, so it isn't part of the saved data. */
internal class NotThisWeek private constructor(app: Context) {
    private val saved = app.getSharedPreferences("adjust_sets", Context.MODE_PRIVATE)
    private val last = MutableStateFlow(saved.getLong("declined_on", 0).takeIf { it > 0 }?.let(LocalDate::ofEpochDay))
    val day: StateFlow<LocalDate?> get() = last

    fun say(today: LocalDate) {
        saved.edit().putLong("declined_on", today.toEpochDay()).apply()
        last.value = today
    }

    companion object {
        private val one = OnePerApp { NotThisWeek(it) }

        fun of(context: Context): NotThisWeek = one.of(context)
    }
}

/** Only there with a question, and on the day that something changed. */
@Composable
internal fun AdjustSetsCard(news: SetNews, navigator: Navigator) {
    if (!isShown(SET_GOALS_PART)) return
    val library = ExerciseLibrary.of(LocalContext.current)
    val saver = rememberSaver()
    val open = { navigator.open(AdjustSetsInfo) }
    val made = news.last?.takeIf { it.data.day == news.today && it.data.undoneAt == null }
    if (news.asks) {
        LabCard(title = "Sets for this week", icon = LabIcons.adjust, wide = true, onClick = open) {
            for (goal in news.check!!.changes) Line(goal.goal.label, goal.text())
            LabHint("Based on your progress and how hard last week was. Tap to see why.")
            Problem(saver.problem)
            LabSecondaryButton("Use", onClick = { saver.save { adjustSets(library, now(), byItself = false) } })
        }
    } else if (made != null) {
        LabCard(title = "Your sets changed", icon = LabIcons.adjust, wide = true, onClick = open) {
            Text(made.data.title)
            Problem(saver.problem)
            if (made.canUndo) LabSecondaryButton("Undo", onClick = { saver.save { undoAutomatic(made.id, now()) } })
        }
    }
}

/** "15 sets, up 1" */
private fun GoalCheck.text() = setsText(after) + when {
    change > 0 -> ", up $change"
    change < 0 -> ", down ${abs(change)}"
    else -> ", no change"
}

private fun GoalCheck.details() = listOfNotNull(
    why,
    where?.let { if (change > 0) "One set more of $it." else "One set fewer of $it." },
    if (goalAfter != goal.sets) "Your goal goes from ${goal.sets} to $goalAfter." else if (before != goal.sets) "Your goal is ${goal.sets}." else null,
).joinToString(" ")

@Composable
private fun AdjustSetsScreen(navigator: Navigator) {
    val context = LocalContext.current
    val library = ExerciseLibrary.of(context)
    val saved = rememberSetNews()
    val saver = rememberSaver()
    val news = saved.value
    val check = news?.check
    // After an answer, the list is about next week, and nobody knows that yet.
    val goals = check?.goals.orEmpty().takeIf { news?.open == true }.orEmpty()
    LabScreen(
        title = "Sets that adjust",
        onBack = navigator::back,
        actions = { AskClaudeButton(news?.let { goals.forClaude(it.today) }) },
        bottom = {
            Problem(saver.problem)
            if (news?.asks == true) {
                LabButton("Use", onClick = { saver.save { adjustSets(library, now(), byItself = false) } })
                LabSecondaryButton("Not this week", onClick = { NotThisWeek.of(context).say(news.today) })
            }
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (news == null) return@LabScreen
        LabCard(title = "This week", icon = LabIcons.bars) {
            when {
                news.mode == AutoMode.OFF -> LabHint("This is off. Turn it on in Settings, under Automatic changes.")
                check == null -> LabHint("Set a weekly goal for a muscle first. The app only changes the sets of muscles with a goal.")
                !news.open -> LabHint("This week is settled. The next check is at the start of next week.")
                check.blocked != null -> LabHint(check.blocked)
                else -> for (goal in goals) Line(goal.goal.label, goal.text(), hint = goal.details())
            }
        }
        news.last?.let { last ->
            LabCard(title = "Last change, ${last.data.day.text(news.today).replaceFirstChar(Char::lowercase)}") {
                Text(last.data.title)
                LabHint(last.data.why)
                if (last.data.undoneAt != null) LabHint("Undone.")
                if (last.canUndo) LabSecondaryButton("Undo", onClick = { saver.save { undoAutomatic(last.id, now()) } })
            }
        }
        LabCard(title = "How it works", icon = LabIcons.info) { LabHint(HOW_IT_WORKS) }
        if (news.hasExtra) {
            LabSecondaryButton("Go back to my program's sets", onClick = { saver.save { removeExtraSets(news.today) } })
            LabHint("Takes away every set the app added and brings back those it left out. Your goals stay as they are.", Modifier.padding(horizontal = 16.dp))
        }
    }
}

private const val HOW_IT_WORKS =
    "At the start of each week, a muscle with a goal gets a set more when its lifts are going up and the sets weren't too hard. It gets a set fewer when they are stuck. " +
        "It then waits two weeks before changing that muscle again. Your program stays as you wrote it. Logging reps in reserve makes this more exact."

private fun List<GoalCheck>.forClaude(today: LocalDate): String? {
    if (isEmpty()) return null
    return askClaudeText(
        "Should I change my weekly sets? This is what my app suggests, as of ${today.inFull()}:",
        *map { "- ${it.goal.label}: ${it.text()}. ${it.details()}" }.toTypedArray(),
        "",
        HOW_IT_WORKS,
    )
}
