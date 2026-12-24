package com.thelab.workouts.gym

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.Record
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise

/** L6: gyms, plates and warm-ups. Not built yet. See docs/WORKOUTS.md. */
internal fun EntryProviderScope<NavKey>.gymScreens(navigator: Navigator) {}

/** Opens the list of gyms. */
@Composable
internal fun GymCard(navigator: Navigator) {}

/** Which gym [workout] is in, under its title. */
@Composable
internal fun GymLine(workout: Record<Workout>, navigator: Navigator) {}

/** What to put on the bar for the set that is next, or that is being typed. */
@Composable
internal fun PlatesLine(exercise: WorkoutExercise, weightG: Long?, gymId: String?) {}
