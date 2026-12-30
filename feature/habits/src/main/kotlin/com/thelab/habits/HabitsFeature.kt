package com.thelab.habits

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.FeatureVisibility
import com.thelab.core.LabFeature
import com.thelab.core.LabTool
import com.thelab.core.Navigator
import com.thelab.core.TodayCard
import com.thelab.core.data.REMINDER_TIMES
import com.thelab.core.data.Reader
import com.thelab.core.data.WeekReview
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabIcons
import kotlinx.serialization.Serializable
import java.time.OffsetDateTime
import java.time.ZonedDateTime

@Serializable
data object HabitsHome : NavKey

/** One habit: its score, its history, and the way to change it. */
@Serializable
data class HabitInfo(val habitId: String) : NavKey

/** Makes a habit, or changes the one with [habitId]. */
@Serializable
data class EditHabit(val habitId: String? = null) : NavKey

/** Calendars of what was done. [of] is the name of a [LogCalendar] or the id of a habit, and `null` starts with the first. */
@Serializable
data class Calendars(val of: String? = null) : NavKey

object HabitsFeature : LabFeature {
    override val id = "habits"
    override val home = HabitsHome
    override val label = "Habits"
    override val icon = R.drawable.ic_habits
    override val hue = LabHue.TEAL

    val STRENGTH = FeaturePart("habits.strength", "Strength score", "How steady each habit is, from 0 to 100%.")
    internal val AMOUNTS = FeaturePart("habits.amounts", "Amounts", "Lets a new habit count toward an amount, such as 8 glasses. Habits that already do keep counting.")
    internal val REMINDERS = FeaturePart("habits.reminders", "Reminders", "A notification at a time you set, if a habit isn't done by then.")
    internal val CALENDARS = FeaturePart("habits.calendars", "Calendars", "The days you logged food, weighed in and worked out, with streaks. Each habit keeps its own calendar.")
    override val parts = listOf(STRENGTH, AMOUNTS, REMINDERS, CALENDARS)
    override val tools = listOf(
        LabTool("New habit", LabIcons.add) { EditHabit() },
        LabTool("Calendars", LabIcons.calendar, CALENDARS) { Calendars() },
    )
    override val automations = listOf(REMINDER_TIMES)

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<HabitsHome> { HabitsScreen(navigator) }
        entry<HabitInfo> { HabitInfoScreen(it, navigator) }
        entry<Calendars> { CalendarsScreen(it, navigator) }
        entry<EditHabit> { EditHabitScreen(it, navigator) }
    }

    override fun screenAt(link: String): NavKey? = if (link == HABITS_LINK) HabitsHome else null

    override val todayCards = listOf(
        TodayCard("habits.today", "Habits", "Today's habits, ticked with one tap", TodayCard.Type.TRACKER, icon, startsOn = true) { HabitsTodayCard(it) },
        TodayCard("habits.calendars.today", "Calendars", "Five weeks of food, weigh-ins and workouts, with streaks", TodayCard.Type.CHART, LabIcons.calendar, part = CALENDARS) { CalendarsCard(it) },
    )

    @Composable
    override fun nextSteps(navigator: Navigator, now: ZonedDateTime) = habitNextSteps(now)

    override fun Reader.weekTips(week: WeekReview, now: OffsetDateTime, context: Context, visibility: FeatureVisibility) = habitWeekTips(week, now.toLocalDate(), context, visibility)
}
