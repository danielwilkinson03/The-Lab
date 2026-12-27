package com.thelab.workouts.library

import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Muscle
import com.thelab.core.data.Muscle.*
import com.thelab.core.data.Tracking

/** What a muscle, a piece of equipment or a way of tracking is called on screen. */
val Muscle.label: String
    get() = when (this) {
        ABS -> "Abs"
        UPPER_BACK -> "Upper back"
        LOWER_BACK -> "Lower back"
        FRONT_DELTS -> "Front delts"
        SIDE_DELTS -> "Side delts"
        REAR_DELTS -> "Rear delts"
        HIP_FLEXORS -> "Hip flexors"
        else -> name.lowercase().replaceFirstChar(Char::uppercase)
    }

val Equipment.label: String
    get() = when (this) {
        Equipment.EZ_BAR -> "EZ bar"
        Equipment.OTHER -> "Other equipment"
        Equipment.PLATE_LOADED -> "Plate-loaded machine"
        else -> name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)
    }

val Tracking.label: String
    get() = when (this) {
        Tracking.WEIGHT_REPS -> "Weight and reps"
        Tracking.BODYWEIGHT_REPS -> "Bodyweight reps"
        Tracking.TIME -> "Time"
        Tracking.DISTANCE_TIME -> "Distance and time"
    }

/** Muscles as people look for them. Every muscle is in exactly one. */
enum class MuscleGroup(val label: String, vararg val muscles: Muscle) {
    CHEST_GROUP("Chest", CHEST),
    BACK("Back", LATS, UPPER_BACK, TRAPS, LOWER_BACK),
    SHOULDERS("Shoulders", FRONT_DELTS, SIDE_DELTS, REAR_DELTS),
    BICEPS_GROUP("Biceps", BICEPS),
    TRICEPS_GROUP("Triceps", TRICEPS),
    FOREARMS_GROUP("Forearms", FOREARMS),
    QUADS_GROUP("Quads", QUADS),
    HAMSTRINGS_GROUP("Hamstrings", HAMSTRINGS),
    GLUTES_GROUP("Glutes", GLUTES),
    CALVES_GROUP("Calves", CALVES, SHINS),
    CORE("Core", ABS, OBLIQUES),
    HIPS_AND_NECK("Hips and neck", ADDUCTORS, ABDUCTORS, HIP_FLEXORS, NECK),
}

/** What an exercise is for, in a word: its main muscle, or "Cardio". */
internal val Exercise.kindText: String get() = if (cardio) "Cardio" else mainMuscle.label

/** "Chest · also front delts, triceps", or "Cardio · works quads, calves" */
internal fun Exercise.muscleText(): String =
    if (cardio) "Cardio · works ${(listOf(mainMuscle) + otherMuscles).joinToString { it.label.lowercase() }}"
    else listOfNotNull(mainMuscle.label, otherMuscles.joinToString { it.label.lowercase() }.takeIf { it.isNotEmpty() }?.let { "also $it" }).joinToString(" · ")
