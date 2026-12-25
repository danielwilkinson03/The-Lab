package com.thelab.workouts.gym

import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.GYM
import com.thelab.core.data.Gym
import com.thelab.core.data.Reader
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.doneSets
import com.thelab.core.data.gyms
import com.thelab.workouts.library.ExerciseLibrary
import java.time.LocalDate

/** The kinds a gym has unless the owner says otherwise. Bars, dumbbells and plates have lists of their own. */
internal val USUALLY_THERE = listOf(Equipment.CABLE, Equipment.MACHINE, Equipment.PLATE_LOADED, Equipment.KETTLEBELL, Equipment.BAND, Equipment.OTHER)

/** Bodyweight exercises of the app that need something to hang from, lean on or hold the feet. A gym without any bar may not have that. */
internal val NEED_A_STAND = listOf(
    "chest-dip", "triceps-dip", "dead-hang", "pull-up", "chin-up", "neutral-grip-pull-up", "wide-grip-pull-up", "scapular-pull-up", "one-arm-chin-up",
    "muscle-up", "inverted-row", "back-extension", "decline-crunch", "decline-sit-up", "hanging-leg-raise", "hanging-knee-raise", "captains-chair-leg-raise",
    "hanging-oblique-raise", "nordic-curl", "glute-ham-raise",
).map { "std-$it" }.toSet()

/** Which exercises can be done at one gym. Make it with [equipmentAt]. */
internal class AtGym(private val gym: Gym?, lookUp: () -> Set<String>) {
    /** Reads months of workouts, so only once the gym itself has no answer. */
    private val doneHere by lazy(LazyThreadSafetyMode.NONE, lookUp)

    /**
     * Whether [exercise] can be done here, or `null` when nothing says so, as for most machines. What the owner said
     * goes first, then what was done here before, and then the lists of bars and weights.
     */
    fun has(id: String, exercise: Exercise): Boolean? = when {
        gym == null -> if (id in doneHere) true else null
        id in gym.missingExercises -> false
        gym.machines.any { it.exerciseId == id } -> true
        exercise.equipment in gym.lacks -> false
        id in doneHere -> true
        else -> when (exercise.equipment) {
            in BARS -> gym.bars.any { it.equipment == exercise.equipment }
            Equipment.DUMBBELL -> gym.dumbbellsG.isNotEmpty()
            Equipment.PLATE_LOADED -> if (gym.plates.isEmpty()) false else null
            Equipment.BODYWEIGHT -> if (id in NEED_A_STAND && gym.bars.isEmpty()) null else true
            else -> null
        }
    }
}

internal fun Reader.equipmentAt(gymId: String?, today: LocalDate): AtGym = AtGym(gymId?.let { get(GYM, it) }?.data) {
    val past = between(WORKOUT, today.minusDays(ExerciseLibrary.RECENT_DAYS), today).map { it.data }.filter { it.endedAt != null }
    // Imported workouts, and those from before the owner added a gym, have none. They were at the usual one.
    val usual = past.mapNotNull { it.gymId }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: gyms().singleOrNull()?.id
    past.filter { it.gymId == gymId || (it.gymId == null && gymId == usual) }.flatMap { workout -> workout.doneSets.map { (done, _) -> done.exerciseId } }.toSet()
}

/** Remembers that the exercise can't be done here. */
internal fun Gym.without(exerciseId: String) = copy(missingExercises = (missingExercises - exerciseId) + exerciseId)

internal fun Gym.withAgain(exerciseId: String) = copy(missingExercises = missingExercises - exerciseId)
