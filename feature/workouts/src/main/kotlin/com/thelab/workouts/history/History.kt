package com.thelab.workouts.history

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator

/** L7: past workouts and records. Not built yet. See docs/WORKOUTS.md. */
internal fun EntryProviderScope<NavKey>.historyScreens(navigator: Navigator) {}

/** Recent workouts and records. */
@Composable
internal fun HistoryCard(navigator: Navigator) {}

/** Past sets and records of one exercise, for the bottom of its page. */
@Composable
internal fun ExerciseHistory(exerciseId: String, navigator: Navigator) {}
