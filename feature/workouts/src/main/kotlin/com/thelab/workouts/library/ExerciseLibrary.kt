package com.thelab.workouts.library

import android.content.Context
import com.thelab.core.OnePerApp
import com.thelab.core.data.EXERCISE
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Muscle
import com.thelab.core.data.Reader
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.doneSets
import java.time.LocalDate

/** An exercise that can be picked. */
data class LibraryExercise(
    /** Never changes. The app's own exercises start with `std-`. */
    val id: String,
    val exercise: Exercise,
    val origin: Origin,
    /** Other names people use for it, in lower case. */
    val alsoCalled: List<String> = emptyList(),
    /** One of the most common ones, which come first. */
    val common: Boolean = false,
    /** In how many workouts it was done lately. */
    val uses: Int = 0,
) {
    enum class Origin {
        APP,
        /** One of the app's, changed by the owner. */
        CHANGED,
        OWN,
    }
}

/** Every exercise the app knows: the list it comes with, and the owner's own and changed ones. */
class ExerciseLibrary private constructor(private val context: Context) {
    private val standard: Map<String, LibraryExercise> by lazy {
        context.assets.open("exercises.txt").bufferedReader().useLines(::readExercises).associateBy { it.id }
    }

    /** The owner's own first, then the order of the list. [today] decides which workouts are recent. */
    fun all(reader: Reader, today: LocalDate): List<LibraryExercise> {
        val saved = reader.all(EXERCISE).associate { it.id to it.data }
        val uses = reader.between(WORKOUT, today.minusDays(RECENT_DAYS), today)
            .flatMap { workout -> workout.data.doneSets.map { (exercise, _) -> exercise.exerciseId }.distinct() }
            .groupingBy { it }.eachCount()
        return ((saved.keys - standard.keys) + standard.keys).map { merge(it, saved[it])!!.copy(uses = uses[it] ?: 0) }
    }

    /** The app's own version, or `null` for an exercise the owner made. */
    fun original(id: String): Exercise? = standard[id]?.exercise

    /** Another exercise that already has this name. Two with the same name would split their history. */
    internal fun otherNamed(reader: Reader, name: String, id: String): LibraryExercise? {
        val saved = reader.all(EXERCISE).associate { it.id to it.data }
        return (saved.keys + standard.keys).filter { it != id }.map { merge(it, saved[it])!! }.firstOrNull { it.exercise.name.equals(name, ignoreCase = true) }
    }

    /** `null` when it was deleted. Workouts and programs have their own copy for that. */
    fun find(reader: Reader, id: String): LibraryExercise? = merge(id, reader.get(EXERCISE, id)?.data)

    private fun merge(id: String, saved: Exercise?): LibraryExercise? {
        val original = standard[id]
        return when {
            saved == null -> original
            original == null -> LibraryExercise(id, saved, LibraryExercise.Origin.OWN)
            // Whether it is cardio isn't the owner's to change, and an older version of theirs doesn't say it.
            else -> original.copy(exercise = saved.copy(cardio = original.exercise.cardio), origin = LibraryExercise.Origin.CHANGED)
        }
    }

    companion object {
        internal const val RECENT_DAYS = 90L

        private val one = OnePerApp { ExerciseLibrary(it) }

        /** The app's one library. */
        fun of(context: Context): ExerciseLibrary = one.of(context)
    }
}

/** Reads `exercises.txt`. Its first lines say what the columns are. */
internal fun readExercises(lines: Sequence<String>): List<LibraryExercise> =
    lines.filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
        val (id, name, mainMuscle, otherMuscles, equipment, tracking, alsoCalled) = line.split('|').map(String::trim)
        LibraryExercise(
            id = id,
            exercise = Exercise(
                name = name.removePrefix("*"),
                mainMuscle = Muscle.valueOf(mainMuscle.uppercase()),
                otherMuscles = otherMuscles.items().map { Muscle.valueOf(it.uppercase()) },
                equipment = Equipment.valueOf(equipment.uppercase()),
                tracking = Tracking.valueOf(tracking.uppercase()),
                cardio = CARDIO in alsoCalled.items(),
            ),
            origin = LibraryExercise.Origin.APP,
            alsoCalled = alsoCalled.items(),
            common = name.startsWith("*"),
        )
    }.toList()

/** Among the other names of an exercise, this makes it cardio. */
private const val CARDIO = "cardio"

private fun String.items() = split(',').map(String::trim).filter(String::isNotEmpty)

private operator fun <T> List<T>.component6() = get(5)

private operator fun <T> List<T>.component7() = get(6)
