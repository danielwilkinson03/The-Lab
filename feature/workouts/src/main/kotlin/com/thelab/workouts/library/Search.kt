package com.thelab.workouts.library

import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise

/** What to show: everything, only cardio, or the lifts for one group of muscles. Runs would only get in the way there. */
internal sealed interface Area {
    val label: String

    data object Cardio : Area {
        override val label = "Cardio"
    }

    data class Lifts(val group: MuscleGroup) : Area {
        override val label get() = group.label
    }

    companion object {
        val ALL = listOf(Cardio) + MuscleGroup.entries.map(::Lifts)
    }
}

private fun Exercise.isIn(area: Area?) = when (area) {
    null -> true
    Area.Cardio -> cardio
    is Area.Lifts -> !cardio && mainMuscle in area.group.muscles
}

/** @property exact false when nothing had every word, and these leave one out. */
internal class Matches(val exercises: List<LibraryExercise>, val exact: Boolean = true)

/**
 * What to show for what was typed and tapped, best first. Without words, that is what the owner does most, then
 * the most common exercises.
 */
internal fun List<LibraryExercise>.matching(query: String, area: Area?, equipment: Equipment?): Matches {
    val possible = filter { it.exercise.isIn(area) && (equipment == null || it.exercise.equipment == equipment) }
    val words = words(query)
    if (words.isEmpty()) return Matches(possible.sortedWith(usualFirst))
    val found = possible.ranked(words)
    if (found.isNotEmpty() || words.size == 1) return Matches(found)
    // One word too many or misspelled.
    return Matches(words.map { left -> possible.ranked(words - left) }.maxBy { it.size }, exact = false)
}

/** Where these are the same, exercises stay in the order they were given. */
private val usualFirst = compareByDescending<LibraryExercise> { it.uses }
    .thenByDescending { it.common || it.origin == LibraryExercise.Origin.OWN }

private fun List<LibraryExercise>.ranked(typed: List<String>): List<LibraryExercise> =
    mapNotNull { exercise -> exercise.score(typed)?.let { exercise to it } }
        .sortedWith(compareByDescending<Pair<LibraryExercise, Double>> { it.second }.thenBy(usualFirst) { it.first })
        .map { it.first }

/** `null` when one of the words doesn't fit at all. */
private fun LibraryExercise.score(typed: List<String>): Double? {
    val name = words(exercise.name)
    val places = listOf(
        10.0 to name + name.joined(),
        8.0 to alsoCalled.flatMap { called -> words(called).let { it + it.joined() } },
        3.0 to (listOf(exercise.mainMuscle) + exercise.otherMuscles).flatMap { words(it.label) } + words(exercise.equipment.label),
    )
    var score = 0.0
    for (word in typed) {
        val best = places.maxOf { (worth, own) -> worth * (own.maxOfOrNull { likeness(it, word) } ?: 0.0) }
        if (best == 0.0) return null
        score += best
    }
    // Every word nobody asked for makes it a little less likely.
    score -= 0.8 * name.count { own -> typed.none { likeness(own, it) > 0 } }
    if (common || origin == LibraryExercise.Origin.OWN) score += 3
    return score + minOf(uses, 6)
}

/** 1 for the same word, almost that for its plural, and less when [typed] is only the start of it. */
private fun likeness(word: String, typed: String): Double = when {
    word == typed -> 1.0
    word + "s" == typed || word + "es" == typed || word == typed + "s" -> 0.95
    word.dropLast(1) + "ies" == typed && word.endsWith("y") -> 0.95
    word.startsWith(typed) -> 0.7
    else -> 0.0
}

/** Used for what was typed and for names alike, so that an exercise is always found by its own name. */
private fun words(text: String) = text.lowercase().replace("'", "").replace("’", "").split(NOT_A_WORD)
    .filter { it.isNotEmpty() && it !in FILLER }.map { SHORT[it] ?: it }

/** Neighbors as one word, so that "pullup" finds "Pull-up". */
private fun List<String>.joined() = zipWithNext { a, b -> a + b }

private val NOT_A_WORD = Regex("[^\\p{L}\\p{N}]+")
private val SHORT = mapOf("db" to "dumbbell", "dbs" to "dumbbell", "bb" to "barbell", "kb" to "kettlebell", "bw" to "bodyweight", "1" to "one")
private val FILLER = setOf("the", "a", "with", "and", "on")
