package com.thelab.habits

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.AutoTick
import com.thelab.core.data.DayCalendar
import com.thelab.core.data.DayMark
import com.thelab.core.data.HABIT
import com.thelab.core.data.HabitNow
import com.thelab.core.data.Reader
import com.thelab.core.data.WeekStart
import com.thelab.core.data.calendar
import com.thelab.core.data.foodCalendar
import com.thelab.core.data.habit
import com.thelab.core.data.preferences
import com.thelab.core.data.weekStart
import com.thelab.core.data.weighInCalendar
import com.thelab.core.data.workoutCalendar
import com.thelab.core.foodOn
import com.thelab.core.pastWorkout
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.weighInOn
import java.time.LocalDate

/** What is logged in the other tabs, each with a calendar of its own. */
internal enum class LogCalendar(
    /** The feature it belongs to. Hiding that hides the calendar too. */
    val feature: String,
    val label: String,
    val everyDay: Boolean,
    val hint: String,
    private val done: String,
    private val nothing: String,
    val read: Reader.(LocalDate) -> DayCalendar,
) {
    FOOD("food", "Food", true, "Tap a day to see or fix what you logged.", "Logged", "Nothing logged", Reader::foodCalendar),
    WEIGH_INS("weight", "Weigh-ins", true, "Tap a day to add or correct its weigh-in.", "Weighed in", "No weigh-in", Reader::weighInCalendar),
    WORKOUTS("workouts", "Workouts", false, "Tap a workout to open it.", "Worked out", "No workout", Reader::workoutCalendar);

    fun state(mark: DayMark?) = when (mark) {
        DayMark.DONE -> done
        DayMark.PART -> "Partly logged"
        else -> nothing
    }

    /** What a tap on [day] opens, or `null` when there is nothing to see or add. */
    fun link(day: LocalDate, calendar: DayCalendar): String? = when (this) {
        FOOD -> foodOn(day)
        WEIGH_INS -> weighInOn(day)
        WORKOUTS -> calendar.ids[day]?.let(::pastWorkout)
    }

    companion object {
        fun shown(visibility: FeatureVisibility) = entries.filter { visibility.isShown(it.feature) }
    }
}

/** On the Habits tab: the last five weeks of each [LogCalendar]. */
@Composable
internal fun CalendarsCard(navigator: Navigator) {
    val today = rememberToday()
    val shown = LogCalendar.shown(LocalFeatureVisibility.current)
    if (shown.isEmpty()) return
    val saved = rememberSaved(today, shown) { preferences().weekStartsOn to shown.map { it.read(this, today) } }
    val (weekStartsOn, calendars) = saved.value ?: return
    LabCard(title = "Calendars", icon = LabIcons.calendar, wide = true, onClick = { navigator.open(Calendars()) }) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
            for ((log, calendar) in shown zip calendars) {
                Column(
                    Modifier.weight(1f).clickable(role = Role.Button) { navigator.open(Calendars(log.name)) }.semantics(mergeDescendants = true) {},
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    LabHint(log.label)
                    Squares(today.weekStart(weekStartsOn).minusWeeks(4), weeks = 5, calendar) { true }
                    Text(calendar.streak.run { if (current > 0) "$current-${if (inWeeks) "week" else "day"} streak" else "${days(calendar.total)} in all" }, style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
}

private class Page(val weekStartsOn: WeekStart, val calendar: DayCalendar?, val habit: HabitNow?)

/** Habits with a calendar on this page. Those that only repeat a [LogCalendar] are left out, and keep theirs on their own page. */
private fun Reader.habitsWithCalendar(logs: List<LogCalendar>): List<Pair<String, String>> {
    val repeated = logs.map {
        when (it) {
            LogCalendar.FOOD -> AutoTick.FOOD_LOGGED
            LogCalendar.WEIGH_INS -> AutoTick.WEIGH_IN
            LogCalendar.WORKOUTS -> AutoTick.WORKOUT
        }
    }
    return all(HABIT).groupBy { it.data.habitId }.values.map { it.last().data }.filter { !it.paused && it.auto !in repeated }.map { it.habitId to it.name }
}

/** One calendar at a time, of what is logged in the other tabs or of a habit. */
@Composable
internal fun CalendarsScreen(key: Calendars, navigator: Navigator) {
    val today = rememberToday()
    val logs = LogCalendar.shown(LocalFeatureVisibility.current)
    // The name of a LogCalendar, or the id of a habit.
    var picked by rememberSaveable { mutableStateOf(key.of ?: logs.firstOrNull()?.name) }
    val log = logs.find { it.name == picked }
    // Read apart, so that the choices stay where they are while the next calendar loads.
    val habits = rememberSaved(logs) { habitsWithCalendar(logs) }.value
    val saved = rememberSaved(today, picked, logs) {
        Page(preferences().weekStartsOn, log?.read?.invoke(this, today), if (log == null) picked?.let { habit(it, today) } else null)
    }
    val saver = rememberSaver()
    val page = saved.value
    var typingFor by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    BackHandler(enabled = typingFor != null) { typingFor = null }
    val habit = page?.habit
    LabScreen(
        title = "Calendars",
        onBack = { if (typingFor != null) typingFor = null else navigator.back() },
        actions = {
            AskClaudeButton(
                if (page?.calendar != null && log != null) askAbout(log.label, page.calendar, log.everyDay)
                else habit?.let { askAbout(it.habit.name, it.calendar(page.weekStartsOn), everyDay = false) },
            )
        },
        bottom = typingFor?.let { day -> habit?.goalOn(day)?.let { goal -> { TypeAmount(habit, day, goal, saver, onClose = { typingFor = null }) } } },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (habits == null) return@LabScreen
        SaveFailed(saver)
        val names = logs.associate { it.name to it.label } + habits
        LabChips(names.keys.toList(), listOfNotNull(picked), { names.getValue(it) }, onTap = {
            typingFor = null
            picked = it
        }, inOneRow = true)
        if (page == null) return@LabScreen
        // Each keeps its own place in time.
        key(picked) {
            if (log != null && page.calendar != null) {
                CalendarCard(log.label, page.calendar, page.weekStartsOn, log.hint, "A faded day is partly logged. It doesn't add to a streak or end one.", log.everyDay) { day ->
                    DayOnCalendar(log.state(page.calendar.marks[day]), log.link(day, page.calendar)?.let { link -> DayTap.Open { navigator.openLink(link) } })
                }
            } else if (habit != null) {
                HabitCalendarCard(habit.habit.name, habit, page.weekStartsOn, saver, onType = { typingFor = it })
            }
        }
    }
}

/** A habit's calendar, where a tap ticks a day or takes the tick away. */
@Composable
internal fun HabitCalendarCard(title: String, now: HabitNow, weekStartsOn: WeekStart, saver: Saver, onType: (LocalDate) -> Unit) = CalendarCard(
    title = title,
    calendar = now.calendar(weekStartsOn),
    weekStartsOn = weekStartsOn,
    hint = when {
        now.habit.goal != null -> "Tap a day to type how much you did."
        now.habit.auto == null -> "Tap a day to tick it or take the tick away."
        else -> "These days tick themselves from what you log."
    },
    partHint = "A faded day has a part of its amount.",
    everyDay = false,
) { day ->
    val goal = now.goalOn(day)
    DayOnCalendar(
        state = listOfNotNull(if (day in now.done) "Done" else if (day in now.missed) "Missed" else "Not done", goal?.progress(now.amountOn(day))).joinToString(),
        tap = when {
            !now.canChange(day) -> null
            goal != null -> DayTap.Open { onType(day) }
            else -> DayTap.Tick { saver.setDone(now, day, it) }
        },
    )
}
