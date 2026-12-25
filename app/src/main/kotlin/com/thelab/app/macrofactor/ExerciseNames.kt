package com.thelab.app.macrofactor

import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Muscle
import com.thelab.core.data.Tracking
import com.thelab.workouts.library.LibraryExercise
import java.security.MessageDigest

/* Finds MacroFactor's exercises in the app's own list. Only a name that means the same is matched without asking. */

/**
 * @property exercise `null` when nothing comes close.
 * @property isNew true for one the owner made in MacroFactor, which the import adds to the list.
 */
data class NameMatch(val exercise: LibraryExercise?, val isSure: Boolean, val isNew: Boolean = false)

/** @param own the exercises the owner made in MacroFactor. */
class ExerciseNames(library: List<LibraryExercise>, private val own: Map<String, Exercise> = emptyMap()) {
    private class Known(val exercise: LibraryExercise, val name: Set<String>, val names: Set<Set<String>>) {
        val equipment = words(exercise.exercise.equipment.name)
    }

    private val known = library.map { item ->
        val name = words(item.exercise.name)
        Known(item, name, setOf(name) + item.alsoCalled.map(::words))
    }

    fun match(name: String): NameMatch {
        val wanted = words(name)
        // Written the same comes first, because "low to high" and "high to low" have the same words.
        // Another name, such as "flye", can belong to several exercises. Then it says too little.
        val same = known.filter { it.exercise.exercise.name.equals(name.trim(), ignoreCase = true) }
            .ifEmpty { known.filter { it.name == wanted } }.ifEmpty { known.filter { wanted in it.names } }
        if (same.size == 1) return NameMatch(same.single().exercise, true)
        own[name]?.let { return NameMatch(LibraryExercise(idOf(name), it, LibraryExercise.Origin.OWN), isSure = false, isNew = true) }
        val best = known.map { it to it.likeness(wanted) }.maxByOrNull { it.second }?.takeIf { it.second >= CLOSE_ENOUGH }
        return NameMatch(best?.first?.exercise, false)
    }

    /** How many of all words the two share. Doing something the other way around counts against it. */
    private fun Known.likeness(wanted: Set<String>): Double {
        // The equipment counts as part of a name that leaves it out.
        val described = name + (equipment intersect wanted)
        val shared = (wanted intersect described).size.toDouble() / (wanted union described).size
        // Half as much when the other name just doesn't say, except for one arm, which it would.
        val different = OPPOSITES.filter { group -> (described intersect group).let { it.isNotEmpty() && (it intersect wanted).isEmpty() } }
            .sumOf { if (it.size > 1 && (wanted intersect it).isEmpty()) 0.5 else 1.0 }
        val otherEquipment = (wanted intersect EQUIPMENT).let { it.isNotEmpty() && (it intersect described).isEmpty() }
        // A wrist curl shares most of its words with a curl, but it is for another muscle.
        val otherPart = ((described union wanted) - (described intersect wanted)).count { it in PARTS }
        val otherMove = listOf(described, wanted).map { it intersect MOVES }.let { (a, b) -> a.isNotEmpty() && b.isNotEmpty() && (a intersect b).isEmpty() }
        return shared - 0.2 * different - 0.2 * otherPart - (if (otherMove) 0.3 else 0.0) - (if (otherEquipment) 0.1 else 0.0) + if (exercise.common) 0.02 else 0.0
    }

    private companion object {
        const val CLOSE_ENOUGH = 0.4
        val OPPOSITES = listOf(
            setOf("wide", "close", "narrow"), setOf("neutral", "overhand", "underhand", "reverse"), setOf("incline", "decline"),
            setOf("internal", "external"), setOf("seated", "standing", "lying", "kneeling"), setOf("one"),
        )
        val PARTS = setOf("wrist", "calf", "hip", "rear", "neck", "upright")
        val MOVES = setOf("row", "pulldown", "pullup", "press", "curl", "fly", "raise", "extension", "squat", "deadlift", "shrug", "rotation", "pushdown", "pullover")
        val EQUIPMENT = setOf("barbell", "dumbbell", "cable", "machine", "smith", "kettlebell", "band")
        val SAME = mapOf(
            "pin loaded machine" to "machine", "pin loaded" to "machine", "plate loaded" to "plate loaded", "iso lateral" to "plate loaded",
            "hamstring curl" to "leg curl", "pec deck fly" to "machine chest fly", "pec deck" to "machine chest fly", "pull up" to "pullup", "chin up" to "chinup",
            "push up" to "pushup", "sit up" to "situp", "push down" to "pushdown", "pull down" to "pulldown", "step up" to "stepup",
            "flye" to "fly", "flie" to "fly", "db" to "dumbbell", "bb" to "barbell", "kb" to "kettlebell", "single" to "one", "1" to "one",
            "rdl" to "romanian deadlift", "ohp" to "overhead press", "pronated" to "overhand", "supinated" to "underhand",
        )
        val FILLER = setOf("the", "a", "with", "and", "on", "of", "at", "in", "bar", "grip", "45", "90")

        fun words(text: String): Set<String> {
            val plain = text.lowercase().replace("'", "").replace("’", "").replace('_', ' ').split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
                .joinToString(" ") { if (it.length > 3 && it.endsWith("s") && !it.endsWith("ss")) it.dropLast(1) else it }
            // Longer ones first, so that "pec deck fly" isn't taken apart.
            val shared = SAME.entries.sortedByDescending { it.key.length }.fold(" $plain ") { now, (from, to) -> now.replace(" $from ", " $to ") }
            return shared.trim().split(' ').filter { it.isNotEmpty() && it !in FILLER }.toSet()
        }

        /** The same for the same name, so that importing again finds the one that was added. */
        fun idOf(name: String) = "${IMPORTED}custom-" + MessageDigest.getInstance("SHA-256").digest(name.lowercase().toByteArray()).take(16).joinToString("") { "%02x".format(it) }
    }
}

/** `null` when it names no muscle the app knows. */
fun ownExercise(name: String, muscles: String, otherMuscles: String, equipment: String, metric: String): Exercise? {
    fun read(text: String) = text.split(',').mapNotNull { MUSCLES[it.trim().lowercase()] }
    // MacroFactor lists the main ones by the alphabet, so biceps come before lats. The largest is the main one.
    val main = read(muscles).minByOrNull { LARGEST_FIRST.indexOf(it) } ?: return null
    val uses = equipment.lowercase()
    val kind = EQUIPMENT_WORDS.firstOrNull { (word) -> word in uses }?.second ?: Equipment.OTHER
    val tracking = when {
        "distance" in metric.lowercase() -> Tracking.DISTANCE_TIME
        "duration" in metric.lowercase() -> Tracking.TIME
        kind == Equipment.BODYWEIGHT -> Tracking.BODYWEIGHT_REPS
        else -> Tracking.WEIGHT_REPS
    }
    return Exercise(name, main, (read(muscles) + read(otherMuscles)).distinct() - main, kind, tracking)
}

private val MUSCLES = Muscle.entries.associateBy { it.name.lowercase().replace('_', ' ') } + mapOf("upper traps" to Muscle.TRAPS, "tibialis" to Muscle.SHINS)

private val LARGEST_FIRST = listOf(
    Muscle.QUADS, Muscle.HAMSTRINGS, Muscle.GLUTES, Muscle.CHEST, Muscle.LATS, Muscle.UPPER_BACK, Muscle.LOWER_BACK, Muscle.TRAPS,
    Muscle.FRONT_DELTS, Muscle.SIDE_DELTS, Muscle.REAR_DELTS, Muscle.ABS, Muscle.OBLIQUES, Muscle.CALVES, Muscle.ADDUCTORS, Muscle.ABDUCTORS,
    Muscle.TRICEPS, Muscle.BICEPS, Muscle.FOREARMS, Muscle.HIP_FLEXORS, Muscle.SHINS, Muscle.NECK,
)

/** The first word that is in the text decides: a cable machine with loose plates is a cable. */
private val EQUIPMENT_WORDS = listOf(
    "cable" to Equipment.CABLE, "smith" to Equipment.SMITH_MACHINE, "trap bar" to Equipment.TRAP_BAR, "ez" to Equipment.EZ_BAR,
    "barbell" to Equipment.BARBELL, "dumbbell" to Equipment.DUMBBELL, "kettlebell" to Equipment.KETTLEBELL, "band" to Equipment.BAND,
    "plate" to Equipment.PLATE_LOADED, "machine" to Equipment.MACHINE, "pin-loaded" to Equipment.MACHINE, "bodyweight" to Equipment.BODYWEIGHT,
)

/**
 * MacroFactor adds up what both hands hold: two 50 lb dumbbells are 100. The Lab saves the number on one dumbbell or
 * stack. True when [name] is such an exercise, false when it could be but usually isn't, and `null` for all others.
 */
fun isForBothHands(name: String): Boolean? {
    val lower = name.lowercase().replace('-', ' ')
    return when {
        ONE_SIDE.containsMatchIn(lower) -> null
        "dumbbell" in lower -> !ONE_DUMBBELL.containsMatchIn(lower)
        TWO_CABLES.containsMatchIn(lower) -> true
        else -> null
    }
}

private val ONE_SIDE = Regex("\\b(single|one) (arm|hand)\\b")
private val ONE_DUMBBELL = Regex("\\b(goblet|concentration|pullover|overhead (triceps )?extension|sit up|crunch|twist|kickback|side bend)")
private val TWO_CABLES = Regex("\\bdual cable\\b|\\bcable (chest )?(fly|flye|crossover)")
