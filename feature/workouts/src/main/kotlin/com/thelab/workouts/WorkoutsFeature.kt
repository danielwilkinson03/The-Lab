package com.thelab.workouts

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.LabFeature
import com.thelab.core.Navigator
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabScreen
import com.thelab.workouts.advice.adviceScreens
import com.thelab.workouts.gym.GymCard
import com.thelab.workouts.gym.gymScreens
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import com.thelab.workouts.history.HistoryCard
import com.thelab.workouts.history.WEEKLY_SETS_PART
import com.thelab.workouts.history.historyScreens
import com.thelab.workouts.library.LibraryCard
import com.thelab.workouts.library.libraryScreens
import com.thelab.workouts.program.ProgramCard
import com.thelab.workouts.program.programScreens
import com.thelab.workouts.session.SessionCard
import com.thelab.workouts.session.sessionScreens

object WorkoutsFeature : LabFeature {
    override val id = "workouts"
    override val home = WorkoutsHome
    override val label = "Workouts"
    override val icon = R.drawable.ic_workouts
    override val parts = listOf(ESTIMATED_MAX_PART, WEEKLY_SETS_PART)

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<WorkoutsHome> { WorkoutsHomeScreen(navigator) }
        sessionScreens(navigator)
        programScreens(navigator)
        historyScreens(navigator)
        gymScreens(navigator)
        libraryScreens(navigator)
        adviceScreens(navigator)
    }

    @Composable
    override fun TodayCard(navigator: Navigator) {
        LabCard(title = label, icon = icon, onClick = { navigator.open(WorkoutsHome) }) { Text("Workout logging isn't built yet.") }
    }
}

/** One card for each piece, most needed first. A piece fills in its own card, so this rarely changes. */
@Composable
internal fun WorkoutsHomeScreen(navigator: Navigator) {
    LabScreen(title = WorkoutsFeature.label) {
        SessionCard(navigator)
        ProgramCard(navigator)
        HistoryCard(navigator)
        GymCard(navigator)
        LibraryCard(navigator)
    }
}
