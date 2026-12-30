package com.thelab.workouts

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.AppShortcut
import com.thelab.core.FeatureVisibility
import com.thelab.core.LabFeature
import com.thelab.core.LabTool
import com.thelab.core.Navigator
import com.thelab.core.PAST_WORKOUT
import com.thelab.core.data.EASE_BACK_IN
import com.thelab.core.data.LIGHTER_WEEKS
import com.thelab.core.data.Reader
import com.thelab.core.data.WeekReview
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.rememberToday
import com.thelab.workouts.adjust.ADJUST_SETS
import com.thelab.workouts.adjust.AdjustSetsCard
import com.thelab.workouts.adjust.SETS_LEFT
import com.thelab.workouts.adjust.adjustScreens
import com.thelab.workouts.adjust.rememberSetNews
import com.thelab.workouts.advice.ADVICE_PART
import com.thelab.workouts.advice.adviceScreens
import com.thelab.workouts.body.BODY_MAP_PART
import com.thelab.workouts.body.BodyMap
import com.thelab.workouts.body.BodyMapCard
import com.thelab.workouts.body.bodyScreens
import com.thelab.workouts.cardio.CARDIO_PART
import com.thelab.workouts.cardio.CardioCard
import com.thelab.workouts.cardio.PickCardio
import com.thelab.workouts.cardio.cardioScreens
import com.thelab.workouts.clubs.CLUBS_PART
import com.thelab.workouts.clubs.PlateClubs
import com.thelab.workouts.clubs.clubScreens
import com.thelab.workouts.demo.DEMOS_PART
import com.thelab.workouts.easeback.EaseBackCard
import com.thelab.workouts.easeback.rememberEaseBackNews
import com.thelab.workouts.easier.NOT_FEELING_IT_PART
import com.thelab.workouts.feeling.FEELING_PART
import com.thelab.workouts.goals.GOALS_PART
import com.thelab.workouts.goals.StrengthGoals
import com.thelab.workouts.goals.goalScreens
import com.thelab.workouts.gym.GymCard
import com.thelab.workouts.gym.PLATES_PART
import com.thelab.workouts.gym.gymScreens
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import com.thelab.workouts.history.HistoryCard
import com.thelab.workouts.history.Records
import com.thelab.workouts.history.WEEKLY_SETS_PART
import com.thelab.workouts.history.WeeklySets
import com.thelab.workouts.history.historyScreens
import com.thelab.workouts.library.LibraryCard
import com.thelab.workouts.library.libraryScreens
import com.thelab.workouts.lighter.LighterWeekCard
import com.thelab.workouts.lighter.NotNow
import com.thelab.workouts.lighter.isBroughtUp
import com.thelab.workouts.lighter.lighterScreens
import com.thelab.workouts.lighter.rememberLighterNews
import com.thelab.workouts.missed.MISSED_WORKOUTS
import com.thelab.workouts.missed.MissedCard
import com.thelab.workouts.missed.rememberMissedNews
import com.thelab.workouts.program.ProgramCard
import com.thelab.workouts.program.programScreens
import com.thelab.workouts.session.GYM_SWAPS
import com.thelab.workouts.session.PROP_UP_PART
import com.thelab.workouts.session.RECORDS_LIVE_PART
import com.thelab.workouts.session.RECORD_SOUND_PART
import com.thelab.workouts.session.REPS_IN_RESERVE
import com.thelab.workouts.session.START_LINK
import com.thelab.workouts.session.SessionCard
import com.thelab.workouts.session.StartNow
import com.thelab.workouts.session.TAKEN_PART
import com.thelab.workouts.session.sessionScreens
import com.thelab.workouts.session.workoutNextSteps
import com.thelab.workouts.setgoals.SET_GOALS_PART
import com.thelab.workouts.setgoals.setGoalScreens
import com.thelab.workouts.share.shareScreens
import com.thelab.workouts.stuck.STUCK_LIFTS
import com.thelab.workouts.stuck.StuckCard
import com.thelab.workouts.stuck.rememberStuck
import com.thelab.workouts.stuck.stuckScreens
import com.thelab.workouts.timebox.SHORT_ON_TIME_PART
import com.thelab.workouts.timebox.timeboxScreens
import com.thelab.workouts.timer.REST_TIMER_PART
import com.thelab.workouts.timer.REST_TIMES
import com.thelab.workouts.timer.WORKOUT_LINK
import java.time.OffsetDateTime
import java.time.ZonedDateTime

object WorkoutsFeature : LabFeature {
    override val id = "workouts"
    override val home = WorkoutsHome
    override val label = "Workouts"
    override val icon = R.drawable.ic_workouts
    override val hue = LabHue.ORANGE
    override val parts = listOf(REST_TIMER_PART, REPS_IN_RESERVE, PLATES_PART, TAKEN_PART, PROP_UP_PART, RECORDS_LIVE_PART, RECORD_SOUND_PART, ESTIMATED_MAX_PART, GOALS_PART, CLUBS_PART, WEEKLY_SETS_PART, SET_GOALS_PART, BODY_MAP_PART, ADVICE_PART, SHORT_ON_TIME_PART, FEELING_PART, NOT_FEELING_IT_PART, CARDIO_PART, DEMOS_PART)
    override val tools = listOf(
        LabTool("Start workout", LabIcons.start) { StartNow(opened = System.currentTimeMillis()) },
        LabTool("Cardio", LabIcons.cardio, CARDIO_PART) { PickCardio },
        LabTool("Programs", LabIcons.program) { Programs },
        LabTool("Work out plates", LabIcons.plates, PLATES_PART) { Plates() },
        LabTool("Body map", LabIcons.body, BODY_MAP_PART) { BodyMap },
        LabTool("Weekly sets", LabIcons.bars, WEEKLY_SETS_PART) { WeeklySets },
        LabTool("History", LabIcons.history) { WorkoutHistory },
        LabTool("Records", LabIcons.record) { Records },
        LabTool("Strength goals", LabIcons.goal, GOALS_PART, ESTIMATED_MAX_PART) { StrengthGoals },
        LabTool("Plate clubs", LabIcons.lift, CLUBS_PART) { PlateClubs },
        LabTool("Exercises", LabIcons.book) { Exercises },
        LabTool("Gyms", LabIcons.place, PLATES_PART) { Gyms },
    )
    override val shortcuts = listOf(AppShortcut("workouts.start", "Start workout", R.drawable.ic_workouts, START_LINK))

    override val automations = listOf(MISSED_WORKOUTS, SETS_LEFT, LIGHTER_WEEKS, STUCK_LIFTS, EASE_BACK_IN, ADJUST_SETS, GYM_SWAPS, REST_TIMES)

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<WorkoutsHome> { WorkoutsHomeScreen(navigator) }
        sessionScreens(navigator)
        cardioScreens(navigator)
        timeboxScreens(navigator)
        programScreens(navigator)
        historyScreens(navigator)
        bodyScreens(navigator)
        goalScreens(navigator)
        clubScreens(navigator)
        setGoalScreens(navigator)
        adjustScreens(navigator)
        gymScreens(navigator)
        adviceScreens(navigator)
        lighterScreens(navigator)
        stuckScreens(navigator)
        libraryScreens(navigator)
        shareScreens(navigator)
    }

    override fun screenAt(link: String): NavKey? = when {
        // These two look like the link of the workout that is going on, so they come first.
        link == START_LINK -> StartNow(opened = System.currentTimeMillis())
        link.startsWith(PAST_WORKOUT) -> PastWorkout(link.removePrefix(PAST_WORKOUT))
        link.startsWith(WORKOUT_LINK) -> DoWorkout(link.removePrefix(WORKOUT_LINK))
        else -> null
    }

    override val todayCards = WORKOUT_TODAY_CARDS

    @Composable
    override fun nextSteps(navigator: Navigator, now: ZonedDateTime) = workoutNextSteps(navigator, now)

    override fun Reader.weekTips(week: WeekReview, now: OffsetDateTime, context: Context, visibility: FeatureVisibility) = workoutWeekTips(week, now, context, visibility)
}

/** One card for each piece, most needed first. A piece fills in its own card, so this rarely changes. */
@Composable
internal fun WorkoutsHomeScreen(navigator: Navigator) {
    val missed = rememberMissedNews()
    val lighter = rememberLighterNews()
    val easeBack = rememberEaseBackNews()
    val sets = rememberSetNews()
    val stuck = rememberStuck()
    val today = rememberToday()
    val notNow = NotNow(LocalContext.current)
    LabScreen(title = WorkoutsFeature.label) {
        // The cards below wait for this one, so that it can't push them away from under a tap.
        if (missed.value == null && !missed.unreadable) return@LabScreen
        missed.value?.let { MissedCard(it) }
        SessionCard(navigator)
        // The cards below wait for these, so that they can't push them away from under a tap.
        if (lighter.value == null && !lighter.unreadable || sets.value == null && !sets.unreadable || easeBack.value == null && !easeBack.unreadable || stuck.value == null && !stuck.unreadable) return@LabScreen
        easeBack.value?.let { EaseBackCard(it) }
        lighter.value?.let { LighterWeekCard(it, navigator) }
        if (lighter.value?.isBroughtUp(notNow, today) != true) stuck.value?.let { StuckCard(it, navigator) }
        sets.value?.let { AdjustSetsCard(it, navigator) }
        ProgramCard(navigator)
        CardioCard(navigator)
        BodyMapCard(navigator)
        HistoryCard(navigator)
        GymCard(navigator)
        LibraryCard(navigator)
    }
}
