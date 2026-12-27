package com.thelab.habits

import com.thelab.core.data.AutoTick
import com.thelab.core.data.DayCalendar
import com.thelab.core.data.Habit
import com.thelab.core.data.HabitGoal
import com.thelab.core.data.HabitNow
import com.thelab.core.data.Streak
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Such as "Every day", "Mon, Thu" or "3 times a week". */
val Habit.scheduleText: String
    get() = when (val days = weekdays) {
        null -> if (timesAWeek == 1) "Once a week" else "$timesAWeek times a week"
        else -> if (days.size == 7) "Every day" else days.sorted().joinToString { it.shortName }
    }

/** Such as "8 glasses a day". */
val HabitGoal.dailyText: String get() = "${withUnit(amount)} a day"

/** Such as "43 glasses", or a bare number when the goal has no unit. */
fun HabitGoal.withUnit(counted: Int): String = listOfNotNull("%,d".format(Locale.US, counted), unit).joinToString(" ")

/** Such as "5 of 8 glasses". */
internal fun HabitGoal.progress(counted: Int): String = "${"%,d".format(Locale.US, counted)} of ${withUnit(amount)}"

/** Such as "5 of 8 glasses", or `null` when one tick makes today done. */
internal val HabitNow.progressToday: String? get() = goalOn(today)?.progress(amountOn(today))

/** The line under a habit's name in a list. */
internal fun HabitNow.summary(withStrength: Boolean): String = listOfNotNull(
    if (habit.paused) null else progressToday,
    if (!habit.paused && habit.goal != null && habit.weekdays?.size == 7) null // The amount already says it is for each day.
    else if (habit.paused || habit.timesAWeek == null) habit.scheduleText else "$doneThisWeek of ${habit.timesAWeek} this week",
    if (habit.auto == null) null else "ticks itself",
    if (withStrength) "strength $strength%" else null,
).joinToString(" · ")

internal fun days(count: Int) = if (count == 1) "1 day" else "${"%,d".format(Locale.US, count)} days"

/** Such as "12 days" or "1 week". */
internal fun Streak.text(count: Int) = if (!inWeeks) days(count) else if (count == 1) "1 week" else "$count weeks"

/** Such as "18 of 26 days", or "12 days" for what doesn't belong to every day. */
internal fun DayCalendar.countText(from: LocalDate, to: LocalDate, everyDay: Boolean): String {
    val possible = possible(from, to)
    return if (everyDay && possible > 0) "${done(from, to)} of ${days(possible)}" else days(done(from, to))
}

/** In place of today's list. */
internal val List<HabitNow>.nothingToday get() = if (any { it.isOnHold }) "Your habits are on hold until you're back." else "Nothing is planned for today."

/** Such as "2 of 5 done", for the habits on today's list. */
internal fun List<HabitNow>.doneText() = "${count { it.isDoneToday }} of $size done"

val AutoTick.label: String
    get() = when (this) {
        AutoTick.PROTEIN -> "Protein target"
        AutoTick.CALORIES -> "Calorie target"
        AutoTick.FOOD_LOGGED -> "Food logged"
        AutoTick.WEIGH_IN -> "Weigh-in"
        AutoTick.WORKOUT -> "Workout"
    }

/** A name to start with for a habit that ticks itself. */
internal val AutoTick.habitName: String
    get() = when (this) {
        AutoTick.PROTEIN -> "Hit protein"
        AutoTick.CALORIES -> "Hit calories"
        AutoTick.FOOD_LOGGED -> "Log food"
        AutoTick.WEIGH_IN -> "Weigh in"
        AutoTick.WORKOUT -> "Work out"
    }

internal val AutoTick.explanation: String
    get() = when (this) {
        AutoTick.PROTEIN -> "Ticks itself once the food you logged reaches that day's protein target."
        AutoTick.CALORIES -> "Ticks itself while the food you logged is within 10% of that day's calorie target. Days marked partial don't count."
        AutoTick.FOOD_LOGGED -> "Ticks itself once you log food or mark the day as fasted. Days marked partial don't count."
        AutoTick.WEIGH_IN -> "Ticks itself once you log your weight."
        AutoTick.WORKOUT -> "Ticks itself once you finish a workout with at least one set done."
    }

internal val DayOfWeek.shortName: String get() = getDisplayName(TextStyle.SHORT, Locale.US)

/** Such as "Fri, Apr 4", or "Apr 4, 2030" in another year. */
internal fun LocalDate.text(today: LocalDate): String =
    format(DateTimeFormatter.ofPattern(if (year == today.year) "EEE, MMM d" else "MMM d, yyyy", Locale.US))
