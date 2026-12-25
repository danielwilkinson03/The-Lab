package com.thelab.app.macrofactor

import com.thelab.workouts.library.LibraryExercise

/* Finds MacroFactor's exercises in the app's own list. Only a name that means the same is matched without asking. */

/** @property exercise `null` when nothing comes close. */
data class NameMatch(val exercise: LibraryExercise?, val isSure: Boolean)

class ExerciseNames(library: List<LibraryExercise>) {
    private class Known(val exercise: LibraryExercise, val name: Set<String>, val names: Set<Set<String>>, val described: Set<String>)

    private val known = library.map { item ->
        val name = words(item.exercise.name)
        Known(item, name, setOf(name) + item.alsoCalled.map(::words), name + words(item.exercise.equipment.name))
    }

    fun match(name: String): NameMatch {
        val wanted = words(name)
        if (wanted.isEmpty()) return NameMatch(null, false)
        // Another name, such as "flye", can belong to several exercises. Then it says too little.
        // Written the same comes first, because "low to high" and "high to low" have the same words.
        val same = known.filter { it.exercise.exercise.name.equals(name.trim(), ignoreCase = true) }.ifEmpty { known.filter { it.name == wanted } }.ifEmpty { known.filter { wanted in it.names } }
        if (same.size == 1) return NameMatch(same.single().exercise, true)
        val best = known.maxByOrNull { it.likeness(wanted) }?.takeIf { it.likeness(wanted) >= CLOSE_ENOUGH }
        return NameMatch(best?.exercise, false)
    }

    /** How many of all words the two share. The equipment counts as part of a name that leaves it out. */
    private fun Known.likeness(wanted: Set<String>): Double {
        val shared = (wanted intersect described).size.toDouble()
        val all = (wanted union name).size
        return shared / all + if (exercise.common) 0.01 else 0.0
    }

    private companion object {
        const val CLOSE_ENOUGH = 0.5
        val JOINED = mapOf("pullup" to "pull up", "chinup" to "chin up", "pushup" to "push up", "situp" to "sit up", "pushdown" to "push down", "pulldown" to "pull down", "stepup" to "step up")
        val SAME = mapOf(
            "flye" to "fly", "flie" to "fly", "db" to "dumbbell", "bb" to "barbell", "kb" to "kettlebell", "single" to "one", "1" to "one",
            "rdl" to "romanian deadlift", "ohp" to "overhead press",
        )
        val FILLER = setOf("the", "a", "with", "and", "on", "of", "bar")

        fun words(text: String): Set<String> = text.lowercase().replace("'", "").replace("’", "").split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }
            .flatMap { (JOINED[it] ?: JOINED[it.removeSuffix("s")] ?: it).split(" ") }
            .map { if (it.length > 3 && it.endsWith("s") && !it.endsWith("ss")) it.dropLast(1) else it }
            .flatMap { (SAME[it] ?: it).split(" ") }
            .filter { it !in FILLER }.toSet()
    }
}
