package com.thelab.habits

import com.thelab.core.data.AutoTick
import com.thelab.core.data.Habit
import com.thelab.core.data.HabitNow
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Such as "Every day", "Mon, Thu" or "3 times a week". */
internal val Habit.scheduleText: String
    get() = when (val days = weekdays) {
        null -> if (timesAWeek == 1) "Once a week" else "$timesAWeek times a week"
        else -> if (days.size == 7) "Every day" else days.sorted().joinToString { it.shortName }
    }

/** The line under a habit's name in a list. */
internal fun HabitNow.summary(withStrength: Boolean): String = listOfNotNull(
    if (habit.paused || habit.timesAWeek == null) habit.scheduleText else "$doneThisWeek of ${habit.timesAWeek} this week",
    if (habit.auto == null) null else "ticks itself",
    if (withStrength) "strength $strength%" else null,
).joinToString(" · ")

/** Such as "2 of 5 done", for the habits on today's list. */
internal fun List<HabitNow>.doneText() = "${count { it.isDoneToday }} of $size done"

internal val AutoTick.label: String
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
