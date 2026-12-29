package com.thelab.workouts

import android.content.Context
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.TodayCard
import com.thelab.core.TodayCard.Type
import com.thelab.core.data.Best
import com.thelab.core.data.LiftSession
import com.thelab.core.data.Reader
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.easeBacks
import com.thelab.core.data.liftGoals
import com.thelab.core.data.liftSessions
import com.thelab.core.data.lighterWeeks
import com.thelab.core.data.preferences
import com.thelab.core.data.progress
import com.thelab.core.data.records
import com.thelab.core.data.sessions
import com.thelab.core.isShown
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.adjust.rememberSetNews
import com.thelab.workouts.body.BODY_MAP_PART
import com.thelab.workouts.body.BodyTodayCard
import com.thelab.workouts.clubs.CLUBS_PART
import com.thelab.workouts.clubs.ClubsTodayCard
import com.thelab.workouts.goals.GOALS_PART
import com.thelab.workouts.goals.GoalsTodayCard
import com.thelab.workouts.goals.goalsShown
import com.thelab.workouts.gym.PLATES_PART
import com.thelab.workouts.history.ChartCard
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import com.thelab.workouts.history.Line
import com.thelab.workouts.history.WEEKLY_SETS_PART
import com.thelab.workouts.history.WeeklySets
import com.thelab.workouts.history.setsText
import com.thelab.workouts.history.week
import com.thelab.workouts.missed.rememberMissedNews
import com.thelab.workouts.session.WorkoutTodayCard
import com.thelab.workouts.setgoals.SET_GOALS_PART
import java.time.LocalDate

internal val WORKOUT_TODAY_CARDS = listOf(
    TodayCard("workouts.today", "Workouts", "The next workout, or the one going on", Type.TRACKER, R.drawable.ic_workouts, startsOn = true, whenOff = { ChangesByItself() }) { WorkoutTodayCard(it) },
    TodayCard("workouts.goals.today", "Strength goals", "How close each lift is to its goal", Type.TRACKER, LabIcons.goal, part = GOALS_PART) { GoalsTodayCard(it) },
    TodayCard("workouts.clubs.today", "Plate clubs", "How far each big lift is from its next plate", Type.TRACKER, LabIcons.lift, part = CLUBS_PART) { ClubsTodayCard(it) },
    TodayCard("workouts.lift.today", "A lift over time", "Your best sets of the last months, for one lift you pick", Type.CHART, LabIcons.chart) { LiftCard() },
    TodayCard("workouts.weekly_sets.today", "Sets this week", "Sets per muscle, and what's left to your goals", Type.CHART, LabIcons.bars, part = WEEKLY_SETS_PART) { SetsCard(it) },
    TodayCard("workouts.body.today", "Body map", "This week's sets or recovery, on a body", Type.CHART, LabIcons.body, part = BODY_MAP_PART) { BodyTodayCard(it) },
    TodayCard("workouts.plates.today", "Work out plates", "Which plates to put on, and warm-ups", Type.TOOL, LabIcons.plates, part = PLATES_PART) { navigator ->
        LabCard(title = "Work out plates", icon = LabIcons.plates, onClick = { navigator.open(Plates()) }) { LabHint("Which plates to put on for any weight, and its warm-ups.") }
    },
)

/** What the owner lets the app change by itself has to happen before a workout is started, with or without a card. */
@Composable
private fun ChangesByItself() {
    rememberSetNews()
    rememberMissedNews()
}

private const val MOST_ROWS = 6

@Composable
private fun SetsCard(navigator: Navigator) {
    val today = rememberToday()
    val withGoals = isShown(SET_GOALS_PART)
    val saved = rememberSaved(today, withGoals) { week(today, 0, withGoals) }
    val week = saved.value
    LabCard(title = "Sets this week" + week?.let { " · ${setsText(it.total)}" }.orEmpty(), icon = LabIcons.bars, onClick = { navigator.open(WeeklySets) }, wide = true) {
        if (saved.unreadable) LabUnreadable()
        if (week == null) return@LabCard
        val goals = week.goalRows(today)
        // What needs the most work first, or what got the most when there is no goal to compare with.
        val rows = if (goals.isEmpty()) week.otherRows().sortedByDescending { it.share } else goals.sortedBy { it.share }
        if (rows.isEmpty()) LabHint("No sets in finished workouts yet this week.")
        for (row in rows.take(MOST_ROWS)) {
            Line(row.label, row.value)
            LabBar(row.share)
        }
        if (rows.size > MOST_ROWS) LabHint("Tap to see ${rows.size - MOST_ROWS} more.")
    }
}

private const val CHOICES = 6

/** What is done most often lately, by exercise id. */
private fun Reader.usualLifts(today: LocalDate): List<Pair<String, String>> =
    between(WORKOUT, today.minusDays(90), today).filter { it.data.endedAt != null }.asReversed().sessions().entries
        .sortedByDescending { it.value.size }.take(CHOICES)
        .map { (id, sessions) -> id to sessions.first().sets.first().first.exercise.name }

/** The chart of an exercise's own page. The lift that was picked last stays, also after the app was closed. */
@Composable
private fun LiftCard() {
    val today = rememberToday()
    val app = LocalContext.current.applicationContext
    val settings = remember(app) { app.getSharedPreferences("today_lift", Context.MODE_PRIVATE) }
    var picked by remember { mutableStateOf(settings.getString("exercise", null)) }
    val withGoal = goalsShown()
    val withMax = isShown(ESTIMATED_MAX_PART)
    val lifts = rememberSaved(today) { usualLifts(today) }
    val id = picked.takeIf { it in lifts.value.orEmpty().map { lift -> lift.first } } ?: lifts.value?.firstOrNull()?.first
    val saved = rememberSaved(id, today, withGoal) {
        val sessions: List<LiftSession> = id?.let { liftSessions(it) }.orEmpty()
        val goal = if (withGoal && id != null) liftGoals()[id] else null
        Triple(preferences().weightUnit, sessions, goal?.let { sessions.progress(it, today, lighterWeeks(), easeBacks()) })
    }
    val record = saved.value?.second?.records()?.firstOrNull { withMax || it.best != Best.ESTIMATED_MAX }
    if (record == null || lifts.value == null) {
        LabCard(title = "A lift over time", icon = LabIcons.chart) {
            if (saved.unreadable || lifts.unreadable) LabUnreadable()
            else if (lifts.value?.isEmpty() == true) LabHint("Your best sets show up here after a finished workout.")
            // About what the chart needs, so that the cards below hardly move once it is there.
            else Spacer(Modifier.height(376.dp))
        }
        return
    }
    val (unit, sessions, goal) = saved.value!!
    ChartCard(record, sessions, unit, today, goal.takeIf { record.best == Best.ESTIMATED_MAX }) {
        LabChips(lifts.value!!, lifts.value!!.filter { it.first == id }, { it.second }, onTap = {
            picked = it.first
            settings.edit().putString("exercise", it.first).apply()
        }, inOneRow = true)
    }
}
