package com.thelab.workouts.clubs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.preferences
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.core.ui.textWithin
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.gym.PlatePicture
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import com.thelab.workouts.history.Line
import com.thelab.workouts.history.from
import com.thelab.workouts.history.label
import com.thelab.workouts.history.valueText
import kotlinx.serialization.Serializable
import java.time.LocalDate

val CLUBS_PART = FeaturePart("workouts.clubs", "Plate clubs", "One plate, two plates, three: where each big lift is, and how far the next one is")

/** Every lift with its club. */
@Serializable
internal data object PlateClubs : NavKey

internal fun EntryProviderScope<NavKey>.clubScreens(navigator: Navigator) {
    entry<PlateClubs> { PlateClubsScreen(navigator) }
}

@Composable
private fun PlateClubsScreen(navigator: Navigator) {
    val today = rememberToday()
    val withMax = isShown(ESTIMATED_MAX_PART)
    val saved = rememberSaved(withMax) { preferences().weightUnit to standings(withMax) }
    LabScreen(
        title = "Plate clubs",
        onBack = navigator::back,
        actions = { AskClaudeButton(saved.value?.let { (_, standings) -> askAbout(standings, today) }) },
    ) {
        if (saved.unreadable) LabUnreadable()
        val (unit, standings) = saved.value ?: return@LabScreen
        LabHint(unit.clubRule)
        for (standing in standings) {
            ClubCard(standing, today, standing.lift.label, onClick = { navigator.open(ExerciseInfo(standing.exerciseId)) })
        }
        val missing = ClubLift.entries.filter { lift -> lift.big && standings.none { it.lift == lift } }
        if (missing.isNotEmpty()) LabHint("Once you log a set with a barbell, these show up here too: ${missing.joinToString { it.label.lowercase() }}.")
    }
}

/** One lift: its club, the bar for it, and what is left to the next. */
@Composable
internal fun ClubCard(standing: Standing, today: LocalDate, title: String, onClick: () -> Unit) {
    LabCard(title = title, onClick = onClick) {
        Text(clubName(standing.plates), style = MaterialTheme.typography.headlineSmall)
        // An empty bar is no picture worth the room.
        if (standing.plates > 0) Box(Modifier.padding(vertical = 4.dp)) { PlatePicture(standing.setup) }
        val best = standing.best
        Line(best.label(), best.valueText(standing.unit), hint = listOfNotNull(best.from(standing.unit), best.day.text(today)).joinToString(" · "))
        LabBar(standing.share)
        Text(standing.nextText())
        standing.since?.let { LabHint(listOfNotNull("There since ${it.textWithin(today)}.", standing.estimateText()).joinToString(" ")) }
    }
}

/** For the page that ends a workout. */
@Composable
internal fun NewClubsCard(clubs: List<Standing>) {
    LabCard(title = if (clubs.size == 1) "New plate club" else "New plate clubs", icon = LabIcons.lift) {
        for (standing in clubs) {
            Text("${standing.lift.label}: ${clubName(standing.plates)}", style = MaterialTheme.typography.headlineSmall)
            Box(Modifier.padding(vertical = 4.dp)) { PlatePicture(standing.setup) }
            Line(standing.best.label(), standing.best.valueText(standing.unit), hint = standing.best.from(standing.unit))
            standing.estimateText()?.let { LabHint(it) }
        }
    }
}

/** Every lift in two lines, for Today. */
@Composable
internal fun ClubsTodayCard(navigator: Navigator) {
    val withMax = isShown(ESTIMATED_MAX_PART)
    val saved = rememberSaved(withMax) { standings(withMax) }
    LabCard(title = "Plate clubs", icon = LabIcons.lift, wide = true, onClick = { navigator.open(PlateClubs) }) {
        if (saved.unreadable) LabUnreadable()
        val standings = saved.value ?: return@LabCard
        if (standings.isEmpty()) LabHint("Your clubs show up here after a finished workout with a barbell lift.")
        for (standing in standings) {
            Line(standing.lift.label, clubName(standing.plates), hint = standing.nextText())
            LabBar(standing.share)
        }
    }
}
