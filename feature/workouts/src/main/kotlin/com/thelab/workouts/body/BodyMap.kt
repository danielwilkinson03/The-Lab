package com.thelab.workouts.body

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.Muscle
import com.thelab.core.data.Reader
import com.thelab.core.data.Recovery
import com.thelab.core.data.recovery
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.Saved
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.inFull
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.textWithin
import com.thelab.workouts.history.Line
import com.thelab.workouts.history.WEEKLY_SETS_PART
import com.thelab.workouts.history.WHAT_COUNTS
import com.thelab.workouts.history.Week
import com.thelab.workouts.history.WeeklySets
import com.thelab.workouts.history.setsText
import com.thelab.workouts.history.week
import com.thelab.workouts.library.MuscleGroup
import com.thelab.workouts.library.label
import com.thelab.workouts.setgoals.SET_GOALS_PART
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.OffsetDateTime

val BODY_MAP_PART = FeaturePart("workouts.body_map", "Body map", "Your week and recovery on a body, front and back")

/** The muscles of a body, front and back, colored by this week's sets or by how recovered they are. */
@Serializable
internal data object BodyMap : NavKey

internal fun EntryProviderScope<NavKey>.bodyScreens(navigator: Navigator) {
    entry<BodyMap> { BodyMapScreen(navigator) }
}

/** What the colors stand for. */
internal enum class Shows(val label: String, val within: String) { SETS("Sets this week", "sets this week"), RECOVERY("Recovery", "recovery") }

internal const val ROUGH = "Recovery is a rough guess from how many sets a muscle got and how long ago. It doesn't know how you slept, ate or feel."

/** Everything the page says, at one moment. */
internal class BodyWeek(private val now: OffsetDateTime, private val week: Week, private val recovery: Map<Muscle, Recovery>) {
    private val today: LocalDate = now.toLocalDate()

    /** The row of the Weekly sets page that a muscle is in. */
    private val rows: Map<Muscle, Week.Row> = buildMap {
        for (row in week.otherRows()) Muscle.entries.firstOrNull { it.label == row.label }?.let { put(it, row) }
        // A muscle can be in the goal of a whole area as well as in its own, which says more about it.
        for ((goal, row) in week.goals.zip(week.goalRows(today)).sortedByDescending { it.first.muscles.size }) for (muscle in goal.muscles) {
            put(muscle, if (goal.muscles.size == 1) row else row.copy(label = "${muscle.label}, in your goal for ${row.label.lowercase()}"))
        }
    }

    val hasGoals: Boolean get() = week.goals.isNotEmpty()

    fun shares(shows: Shows): Map<Muscle, Float> = Muscle.entries.associateWith {
        when (shows) {
            Shows.SETS -> rows[it]?.share ?: 0f
            Shows.RECOVERY -> recovery[it]?.share?.toFloat() ?: 1f
        }
    }

    fun row(muscle: Muscle, shows: Shows): Week.Row = when (shows) {
        Shows.SETS -> rows[muscle] ?: Week.Row(muscle.label, setsText(0), "None the week before either", 0f)
        Shows.RECOVERY -> {
            val found = recovery[muscle]
            val value = if (found == null || found.fresh) "Fresh" else "${(found.share * 100).toInt()}%"
            Week.Row(muscle.label, value, found?.let { "${it.ready()}${it.trained()}" } ?: "No sets in the last few days", found?.share?.toFloat() ?: 1f)
        }
    }

    /** Those that aren't fresh, the most tired one first. */
    val tired: List<Muscle> = ORDER.filter { recovery[it]?.fresh == false }.sortedBy { recovery.getValue(it).share }

    /** The most telling part, for a screen reader. */
    fun description(shows: Shows): String = "Body from the front and the back. " + when (shows) {
        Shows.SETS -> ORDER.filter { (rows[it]?.share ?: 0f) > 0 }.joinToString(". ") { row(it, shows).let { row -> "${row.label}: ${row.value}" } }.ifEmpty { "No sets yet this week" }
        Shows.RECOVERY -> tired.joinToString(". ") { "${it.label}: ${row(it, shows).value} recovered" }.ifEmpty { "Every muscle is fresh" }
    }

    /** For Claude. */
    fun question(): String = askClaudeText(
        "My sets per muscle this week and how recovered each muscle is, as of ${today.inFull()}",
        "$WHAT_COUNTS $ROUGH",
        "",
        *ORDER.map {
            val sets = row(it, Shows.SETS)
            val recovered = row(it, Shows.RECOVERY)
            "- ${sets.label}: ${sets.value} this week. Recovery: ${recovered.value}, ${recovered.hint.replaceFirstChar(Char::lowercase)}"
        }.toTypedArray(),
    )

    private fun Recovery.ready() = readyAt?.let { "Ready ${it.about(today)} · " }.orEmpty()

    private fun Recovery.trained(): String {
        val sets = listOfNotNull(setsText(sets.main).takeIf { sets.main > 0 }, "${sets.helping} as a helper".takeIf { sets.helping > 0 }).joinToString(" and ")
        return "$sets ${if (lastDay == today || lastDay == today.minusDays(1)) lastDay.textWithin(today) else "on ${lastDay.textWithin(today)}"}"
    }
}

/** No more exact than the guess it is, such as "tomorrow evening". */
internal fun OffsetDateTime.about(today: LocalDate): String {
    val part = when (hour) {
        in 0..11 -> "morning"
        in 12..16 -> "afternoon"
        else -> "evening"
    }
    return when (val day = toLocalDate()) {
        today -> "this $part"
        today.plusDays(1) -> "tomorrow $part"
        else -> "${day.dayOfWeek.name.lowercase().replaceFirstChar(Char::uppercase)} $part"
    }
}

/** In the order of the exercise list, from the chest down. */
private val ORDER = MuscleGroup.entries.flatMap { it.muscles.toList() }

internal fun Reader.bodyWeek(now: OffsetDateTime, withGoals: Boolean) = BodyWeek(now, week(now.toLocalDate(), 0, withGoals), recovery(now))

/** Up to date whenever the owner comes back to the app. */
@Composable
private fun rememberBodyWeek(): Saved<BodyWeek> {
    var now by remember { mutableStateOf(OffsetDateTime.now()) }
    LifecycleResumeEffect(Unit) {
        now = OffsetDateTime.now()
        onPauseOrDispose {}
    }
    val withGoals = isShown(SET_GOALS_PART)
    return rememberSaved(now, withGoals) { bodyWeek(now, withGoals) }
}

/** What was looked at last stays, on the page and on Today. */
@Composable
private fun rememberShows(): MutableState<Shows> {
    val app = LocalContext.current.applicationContext
    val settings = remember(app) { app.getSharedPreferences("body_map", Context.MODE_PRIVATE) }
    val state = remember { mutableStateOf(Shows.entries.firstOrNull { it.name == settings.getString("shows", null) } ?: Shows.SETS) }
    return remember {
        object : MutableState<Shows> by state {
            override var value: Shows
                get() = state.value
                set(shows) {
                    state.value = shows
                    settings.edit().putString("shows", shows.name).apply()
                }
        }
    }
}

@Composable
internal fun BodyMapScreen(navigator: Navigator) {
    val saved = rememberBodyWeek()
    var shows by rememberShows()
    var muscle by rememberSaveable { mutableStateOf(Muscle.CHEST) }
    val body = saved.value
    LabScreen(title = "Body map", onBack = navigator::back, actions = { AskClaudeButton(body?.question()) }) {
        if (saved.unreadable) LabUnreadable()
        LabChoice(Shows.entries, shows, { it.label }, { shows = it })
        if (body == null) return@LabScreen
        LabCard(title = "Tap a muscle") {
            LabChips(ORDER, listOf(muscle), { it.label }, { muscle = it }, inOneRow = true)
            BodyFigure(body.shares(shows), body.description(shows), selected = muscle) { muscle = it }
            // Below the body, because one or two lines of text must not move it from under a finger.
            body.row(muscle, shows).let { Line(it.label, it.value, it.hint) }
        }
        when (shows) {
            Shows.SETS -> {
                val meaning = if (body.hasGoals) "Full color means a goal is reached. Muscles without a goal are compared with each other." else "The more color, the more sets. The muscle with the most has full color."
                LabHint(meaning, Modifier.padding(horizontal = 16.dp))
                if (isShown(WEEKLY_SETS_PART)) LabSecondaryButton("Weekly sets", { navigator.open(WeeklySets) }, icon = LabIcons.bars)
            }
            Shows.RECOVERY -> {
                LabHint("Full color means ready to train again. $ROUGH", Modifier.padding(horizontal = 16.dp))
                LabCard(title = "Still recovering") {
                    if (body.tired.isEmpty()) LabHint("Every muscle is fresh.")
                    for (tired in body.tired) body.row(tired, shows).let { Line(it.label, it.value, it.hint) }
                }
            }
        }
        LabHint(CREDIT, Modifier.padding(horizontal = 16.dp))
    }
}

/** Its license asks for this wherever the figure is shown. The full text is in core/src/main/assets/licenses/. */
private const val CREDIT =
    "Body drawn from human-muscle-rig © 2026 Robin Neubauer, adapted from BodyParts3D © The Database Center for Life Science. Both are licensed under CC BY 4.0 (creativecommons.org/licenses/by/4.0). Made into two pictures and colored for this app."

/** The way there from the Workouts tab. */
@Composable
internal fun BodyMapCard(navigator: Navigator) {
    if (!isShown(BODY_MAP_PART)) return
    LabCard(title = "Body map", icon = LabIcons.body, onClick = { navigator.open(BodyMap) }) { LabHint("Which muscles got their sets, and which are ready again.") }
}

@Composable
internal fun BodyTodayCard(navigator: Navigator) {
    val saved = rememberBodyWeek()
    val shows by rememberShows()
    LabCard(title = "Body map · ${shows.within}", icon = LabIcons.body, onClick = { navigator.open(BodyMap) }, wide = true) {
        if (saved.unreadable) return@LabCard LabUnreadable()
        BodyFigure(saved.value?.shares(shows).orEmpty(), saved.value?.description(shows).orEmpty(), Modifier.fillMaxWidth(0.7f).align(Alignment.CenterHorizontally))
    }
}
