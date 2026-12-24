package com.thelab.workouts.session

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint

/** L2: doing a workout. See docs/WORKOUTS.md. */
internal fun EntryProviderScope<NavKey>.sessionScreens(navigator: Navigator) {}

/** Continues the workout that is going on, or starts today's. */
@Composable
internal fun SessionCard(navigator: Navigator) {
    LabCard(title = "Workout") { LabHint("Workout logging isn't built yet.") }
}
