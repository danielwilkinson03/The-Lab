package com.thelab.workouts.session

import androidx.compose.runtime.Composable
import com.thelab.core.Navigator
import com.thelab.core.NextStep
import com.thelab.core.NextSteps
import com.thelab.core.data.Program
import com.thelab.core.data.USUAL_DAYS
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.daysThrough
import com.thelab.core.data.doneSets
import com.thelab.core.data.startTime
import com.thelab.core.data.usualTime
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.usuallyAround
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.WorkoutsHome
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** Where to begin until there are workouts to learn from. */
private val FIRST_GUESS: LocalTime = LocalTime.of(17, 0)

/** A workout that is late can still be done. */
private const val STILL_TO_DO = 0.25

/** The workout that is going on, or else today's. The program isn't brought up while everything is on hold. */
@Composable
internal fun workoutNextSteps(navigator: Navigator, now: ZonedDateTime): NextSteps {
    val log = rememberWorkoutLog()
    val today = now.toLocalDate()
    val saved = rememberSaved(today) {
        val past = between(WORKOUT, today.minusDays(USUAL_DAYS), today.minusDays(1)).map { it.data }.filter { it.endedAt != null && it.doneSets.isNotEmpty() }
        dayOf(today) to past.associate { it.day to it.startTime }
    }
    val justDone: (@Composable () -> Unit)? = if (log.failure == null) null else ({ ProblemLine() })
    val (day, trained) = saved.value ?: return NextSteps(if (saved.unreadable) emptyList() else null, justDone)
    val open = { id: String ->
        // The tab goes underneath, because that is where the owner looks for the workout later.
        navigator.open(WorkoutsHome)
        navigator.openFresh(DoWorkout(id))
    }

    val times = trained.mapNotNull { (day, time) -> time?.let { day to it } }.toMap()
    day.goingOn?.let { (id, _, workout) ->
        val started = if (workout.day == today) null else "Started ${workout.day.shortText(today)} and never finished."
        return NextSteps(
            listOf(NextStep("going-on-$id", workout.name, listOfNotNull(workout.progressText(), started), "Continue workout", NextStep.UNDER_WAY, workout.at.toLocalTime()) { open(id) }),
            justDone,
        )
    }
    // Planned for this very day, so it goes before the program, as on the Workouts tab.
    day.oneTimeToday.firstOrNull()?.let { (id, _, planned) ->
        val time = usualTime(times, emptyList(), now, FIRST_GUESS, STILL_TO_DO)!!
        val step = NextStep(
            id = "one-time-$id",
            title = planned.name,
            details = listOf(planned.exercises.contents()),
            action = "Start ${planned.name}",
            fit = maxOf(time.fit, STILL_TO_DO),
            at = time.at,
        ) { log.startPlanned(id, open) }
        return NextSteps(listOf(step), justDone)
    }
    if (day.pause != null) return NextSteps(emptyList(), justDone)
    val next = day.toDo.firstOrNull() ?: return NextSteps(emptyList(), justDone)
    val onFixedDays = day.program?.order == Program.Order.WEEKDAYS
    // A program that goes in order always has a next workout, but one a day is enough.
    if (!onFixedDays && day.done.isNotEmpty()) return NextSteps(emptyList(), justDone)
    // On fixed days it is known that today is one. Otherwise, days without a workout make one less likely.
    val days: List<LocalDate> = if (onFixedDays) emptyList() else times.keys.minOrNull()?.daysThrough(today.minusDays(1)).orEmpty() - (trained.keys - times.keys)
    val time = usualTime(times, days, now, FIRST_GUESS, STILL_TO_DO)!!
    val step = NextStep(
        id = "workout-${next.id}",
        title = next.name,
        details = listOfNotNull(next.contents(), if (day.lighter) "A lighter week, with half the sets" else null, if (time.learned) time.at.usuallyAround() else null),
        action = "Start ${next.name}",
        // Planned for today, so it is on offer all day once nothing else fits better.
        fit = if (onFixedDays) maxOf(time.fit, STILL_TO_DO) else time.fit,
        at = time.at,
    ) { log.start(day.program?.programId, next, then = open) }
    return NextSteps(listOf(step), justDone)
}
