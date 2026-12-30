package com.thelab.workouts.session

import com.thelab.core.data.Feeling
import com.thelab.core.data.Program
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.ui.asName
import com.thelab.core.ui.askClaudeText
import com.thelab.core.ui.buildWithClaudeText
import com.thelab.core.ui.inFull
import com.thelab.workouts.feeling.text
import java.time.LocalDate

/** A workout for Claude: the plan, the sets done so far and last time's. Notes stay out. `null` without exercises. */
internal fun askAbout(workout: Workout, lastTimes: Map<String, LastTime>, unit: WeightUnit, today: LocalDate, feeling: Feeling? = null): String? {
    if (workout.exercises.isEmpty()) return null
    val going = if (workout.endedAt == null) ", still going on" else ""
    return askClaudeText(
        "My workout ${workout.name.asName(100)} on ${workout.day.inFull()}$going: ${workout.progressText()}",
        *listOfNotNull(
            feeling?.let { "How I felt before it, from 1 (rough) to 5 (great): ${it.text().replaceFirstChar(Char::lowercase)}." },
            "I made it easier for that day, with fewer sets and less weight.".takeIf { workout.easier },
        ).toTypedArray(),
        *workout.exercises.flatMap { it.lines(lastTimes[it.id], unit, today) }.toTypedArray(),
    )
}

private fun WorkoutExercise.lines(lastTime: LastTime?, unit: WeightUnit, today: LocalDate): List<String> {
    val aim = sharedAim(unit)
    val done = sets.filter { it.doneAt != null }.map { set ->
        val plan = set.plan?.aim(unit)?.takeIf { aim == null }?.let { "planned $it" }
        val rir = set.rirTenths?.let { "${rirText(it)} in reserve" }
        val name = if (set.type == SetType.WORKING) "" else "${nameOf(set)}: "
        "- $name${listOfNotNull(set.text(exercise.tracking, unit), rir, plan).joinToString(", ")}"
    }
    return listOfNotNull("", exercise.name.asName(100), aim?.let { "Plan: $it" }, lastTime?.text(exercise.tracking, unit, today)) + done.ifEmpty { listOf("- No sets done") }
}

/** Asks Claude for a workout for one day. [next] is what the program has for today. */
internal fun askForWorkout(program: Program?, next: List<Routine>, today: LocalDate): String = buildWithClaudeText(
    "Plan one workout for me, just for one day. First ask me what you need to know, such as the day, how much time I have, where I train and how I feel.",
    "Today is ${today.inFull()}.",
    if (program == null) "I don't follow a program now." else "I follow the program ${program.name.asName(100)}, which has these workouts:",
    *program?.routines.orEmpty().map { routine ->
        val isNext = if (next.any { it.id == routine.id }) " (next)" else ""
        "- ${routine.name.asName(100)}$isNext: ${routine.exercises.joinToString { it.exercise.name.asName(100) }.ifEmpty { "no exercises yet" }}"
    }.toTypedArray(),
)
