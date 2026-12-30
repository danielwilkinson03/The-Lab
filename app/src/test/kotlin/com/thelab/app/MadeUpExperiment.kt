package com.thelab.app

import com.thelab.core.data.Editor
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Experiment
import com.thelab.core.data.Muscle
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

internal val EIGHT_WEEKS = listOf(true, false, false, true, false, true, true, false)

internal fun caffeine(from: LocalDate) = Experiment(from, Experiment.What.CAFFEINE, null, dayBefore = false, carbsMg = null, bedBy = null, weeks = EIGHT_WEEKS)

/** Four made-up workouts a week until the day before [until], [gain] better in the weeks with it. */
internal fun Editor.addWorkouts(experiment: Experiment, until: LocalDate, gain: Double) {
    val random = Random(7)
    experiment.weeks.forEachIndexed { week, with ->
        for (dayOfWeek in listOf(0L, 2L, 4L, 5L)) {
            val day = experiment.day.plusDays(7L * week + dayOfWeek)
            if (day < until) add(WORKOUT, pressing(day, 100_000 * (1 + 0.003 * week + (if (with) gain else 0.0) + random.nextDouble(-0.02, 0.02))))
        }
    }
}

private fun pressing(day: LocalDate, grams: Double): Workout {
    val at = day.atTime(18, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime()
    val press = Exercise("Example press", Muscle.CHEST, listOf(Muscle.TRICEPS), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    val sets = List(3) { WorkoutSet("made-up-set-$it", SetType.WORKING, null, at, grams.toLong(), 6, null, null, null) }
    return Workout(day, at, at.plusHours(1), "Push", null, null, null, null, listOf(WorkoutExercise("exercise-1", null, "example-press", press, null, null, null, sets)))
}
