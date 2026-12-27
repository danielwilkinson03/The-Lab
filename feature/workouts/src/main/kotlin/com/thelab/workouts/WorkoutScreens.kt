package com.thelab.workouts

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/*
 * The keys that open the Workouts tab's screens from more than one place. Android saves them to reopen the app where
 * it was, so never rename one. New fields need a default. A screen only its own package opens keeps its key there.
 */

@Serializable
data object WorkoutsHome : NavKey

/** Every exercise, to look one up. To choose one for something, use `ExercisePicker` instead. */
@Serializable
data object Exercises : NavKey

/** One exercise: its muscles, the owner's note and its history. */
@Serializable
data class ExerciseInfo(val exerciseId: String) : NavKey

/**
 * Makes an exercise, or changes the one with [exerciseId].
 *
 * @property name to start a new one with, from what was typed in the search box.
 * @property cardio whether a new one starts as cardio.
 */
@Serializable
data class EditExercise(val exerciseId: String? = null, val name: String = "", val cardio: Boolean = false) : NavKey

/** Every finished workout, and the way to records and weekly sets. */
@Serializable
data object WorkoutHistory : NavKey

/** What was done in one finished workout. */
@Serializable
data class PastWorkout(val workoutId: String) : NavKey

/** The owner's gyms, to change or add one. */
@Serializable
data object Gyms : NavKey

/**
 * Works out plates and warm-ups for any weight. It only shows them, and changes nothing.
 *
 * @property gymId the usual gym when left out.
 * @property exerciseId a bar can be chosen instead when left out.
 */
@Serializable
data class Plates(val gymId: String? = null, val exerciseId: String? = null, val weightG: Long? = null) : NavKey

/** Does the workout with [workoutId], or corrects it once it is finished. */
@Serializable
data class DoWorkout(val workoutId: String) : NavKey

/** Every program, to switch between them or start a new one. */
@Serializable
data object Programs : NavKey

/** One program, written out. */
@Serializable
data class ProgramInfo(val programId: String) : NavKey
