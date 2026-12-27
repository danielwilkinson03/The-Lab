package com.thelab.workouts

import android.content.Context
import com.thelab.core.FeatureVisibility
import com.thelab.core.WeekTip
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekReview
import com.thelab.core.data.activeProgram
import com.thelab.core.data.cover
import com.thelab.core.data.daysThrough
import com.thelab.core.data.doneSets
import com.thelab.core.data.plannedOn
import com.thelab.core.data.preferences
import com.thelab.core.data.setGoals
import com.thelab.core.data.standstill
import com.thelab.workouts.adjust.AdjustSetsInfo
import com.thelab.workouts.adjust.NotThisWeek
import com.thelab.workouts.adjust.adjustSets
import com.thelab.workouts.adjust.setNews
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.lighter.LighterWeekInfo
import com.thelab.workouts.lighter.NotNow
import com.thelab.workouts.lighter.isBroughtUp
import com.thelab.workouts.lighter.lighterNews
import com.thelab.workouts.lighter.reason
import com.thelab.workouts.lighter.takeLighterWeek
import com.thelab.workouts.setgoals.SET_GOALS_PART
import com.thelab.workouts.setgoals.label
import com.thelab.workouts.stuck.StuckLifts
import com.thelab.workouts.stuck.notNow
import com.thelab.workouts.stuck.sinceText
import com.thelab.workouts.stuck.stuckNews
import com.thelab.workouts.stuck.take
import java.time.OffsetDateTime

/* What the Workouts tab suggests for the week ahead, in the weekly review. The same as its own cards, with the same yes. */

/** Fewer workouts than planned for this many weeks is no longer an odd week. */
private const val WEEKS_SHORT = 3L

/** The rest is on the page for stuck lifts. */
private const val MOST_LIFTS = 2

internal fun Reader.workoutWeekTips(week: WeekReview, now: OffsetDateTime, context: Context, visibility: FeatureVisibility): List<WeekTip> {
    val today = now.toLocalDate()
    val library = ExerciseLibrary.of(context)
    val tips = mutableListOf<WeekTip>()
    val lighter = lighterNews(today)
    if (lighter.isBroughtUp(NotNow(context), today)) {
        tips += WeekTip(
            "workouts.lighter", "Take a lighter week", "${lighter.check.stuck.reason()} A week with half the sets can help you recover.", LighterWeekInfo, "Use it next week",
        ) { at -> takeLighterWeek(lighterNews(at.toLocalDate()).nextWeek, at.toLocalDate(), at) }
    } else {
        // Being tired comes before changing any single lift.
        tips += stuckNews(today, now, library).lifts.filterNot { notNow(context, it).isQuiet(today) }.take(MOST_LIFTS).map { news ->
            val fix = news.fixes.first()
            WeekTip("workouts.stuck.${news.lift.exerciseId}", "Get ${news.name} moving", "${news.lift.sinceText(today)}. ${fix.why}", StuckLifts, fix.button) { at ->
                take(news, fix, at.toLocalDate(), at)
            }
        }
    }
    val sets = if (visibility.isShown(SET_GOALS_PART.id)) setNews(today, library, NotThisWeek.of(context).day.value) else null
    if (sets?.asks == true) {
        val changes = sets.check!!.changes
        tips += WeekTip(
            "workouts.sets", "Weekly sets: " + changes.joinToString { "${it.goal.label} from ${it.before} to ${it.after}" }, changes.joinToString(" ") { it.why }, AdjustSetsInfo, "Use",
        ) { at -> adjustSets(library, at, byItself = false) }
    }
    if (week.isOver(today)) fewerDays(week)?.let { tips += it }
    return tips
}

/** When the program has asked for more workouts than there was time for, several weeks in a row. */
private fun Reader.fewerDays(week: WeekReview): WeekTip? {
    val first = week.from.minusWeeks(WEEKS_SHORT - 1)
    val program = activeProgram(week.through)?.data ?: return null
    if (activeProgram(first)?.data?.programId != program.programId) return null
    val off = standstill()
    if (first.daysThrough(week.through).any { day -> off.pauses.cover(day) || off.lighter.any { day in it } }) return null
    val startsOn = preferences().weekStartsOn
    val trained = between(WORKOUT, first, week.through).map { it.data }.filter { it.endedAt != null && it.doneSets.isNotEmpty() }
    val weeks = List(WEEKS_SHORT.toInt()) { n ->
        val days = first.plusWeeks(n.toLong()).let { it.daysThrough(it.plusDays(6)) }
        val planned = if (program.order == Program.Order.WEEKDAYS) days.sumOf { program.plannedOn(it, startsOn, off).size } else setGoals(days.last())?.workoutsAWeek ?: return null
        trained.count { it.day in days } to planned
    }
    // Without any workouts there is no number of days to suggest.
    val most = weeks.maxOf { it.first }
    if (most == 0 || weeks.any { (done, planned) -> done >= planned }) return null
    return WeekTip(
        "workouts.fewer-days", "Fit your program to $most ${if (most == 1) "day" else "days"} a week",
        "You trained ${weeks.dropLast(1).joinToString(", ") { "${it.first}" }} and ${weeks.last().first} times in the last $WEEKS_SHORT weeks, and it asks for ${weeks.last().second}. With fewer days, every muscle still gets its turn.",
        ProgramInfo(program.programId),
    )
}
