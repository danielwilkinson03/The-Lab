package com.thelab.workouts.easeback

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.thelab.core.data.AutoMode
import com.thelab.core.data.EASE_BACK_IN
import com.thelab.core.data.EASE_STEP_PERCENT
import com.thelab.core.data.EaseBack
import com.thelab.core.data.Reader
import com.thelab.core.data.TimeOff
import com.thelab.core.data.easeBack
import com.thelab.core.data.modeOf
import com.thelab.core.data.timeOff
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.Saved
import com.thelab.core.ui.inFull
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.workouts.session.rememberWorkoutLog
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * What to say about time off. At most one of them is there.
 *
 * @property off a break the owner is about to come back from.
 * @property byItself the next workout starts lighter without asking.
 * @property back they are easing back in.
 */
internal data class EaseBackNews(val off: TimeOff? = null, val byItself: Boolean = false, val back: EaseBack? = null)

internal fun Reader.easeBackNews(today: LocalDate): EaseBackNews {
    val mode = modeOf(EASE_BACK_IN)
    // One that is going on always shows, because it explains the lower weights.
    easeBack(today)?.let { return EaseBackNews(back = it.data) }
    return EaseBackNews(off = if (mode == AutoMode.OFF) null else timeOff(today), byItself = mode == AutoMode.DO_IT)
}

@Composable
internal fun rememberEaseBackNews(): Saved<EaseBackNews> {
    val today = rememberToday()
    return rememberSaved(today) { easeBackNews(today) }
}

/** Such as "3 weeks". */
private fun length(days: Long): String {
    val (count, unit) = if (days < 12 * 7) days / 7 to "week" else days / 30 to "month"
    return "$count $unit" + if (count == 1L) "" else "s"
}

internal fun Easing.lengthText(today: LocalDate) = length(ChronoUnit.DAYS.between(offSince, today))

/** What the list of automatic changes says: what changed, and why. */
internal fun TimeOff.describe(): Pair<String, String> =
    "Weights start about ${steps * EASE_STEP_PERCENT}% lighter and build back up" to "Your last workout was ${length(days)} ago, on ${since.inFull()}."

private fun TimeOff.plan() =
    "Weights start about ${steps * EASE_STEP_PERCENT}% lighter. Each lift goes up a step every time you do it, and is back at its usual weight after $steps workouts."

/** On the Workouts tab, only when there is something to say. */
@Composable
internal fun EaseBackCard(news: EaseBackNews) {
    val log = rememberWorkoutLog()
    val today = rememberToday()
    if (news.off != null) {
        LabCard(title = "Welcome back", icon = LabIcons.restart) {
            Text("Your last workout was ${length(news.off.days)} ago.")
            LabHint(news.off.plan() + " Your program stays as you wrote it.")
            if (!news.byItself) LabSecondaryButton("Ease back in", onClick = { log.easeBackIn() })
            LabSecondaryButton("Use my usual weights", onClick = { log.useUsualWeights() })
        }
    } else if (news.back != null) {
        LabCard(title = "Easing back in", icon = LabIcons.restart) {
            LabHint("Each lift is a little lighter than usual, and goes up a step every time you do it. Everything is back to usual after ${news.back.lastDay.text(today)} at the latest.")
            LabSecondaryButton("Use my usual weights", onClick = { log.useUsualWeights() })
        }
    }
}

/** At the top of a workout until its first set is done. After that its numbers stay as they are. */
@Composable
internal fun EaseBackLine(news: EaseBackNews) {
    val log = rememberWorkoutLog()
    if (news.off != null) {
        LabHint("Your last workout was ${length(news.off.days)} ago. ${news.off.plan()}")
        LabSecondaryButton("Ease back in", onClick = { log.easeBackIn() })
    } else if (news.back != null) {
        LabHint("Easing back in after time off, so the weights are lighter than usual.")
        LabSecondaryButton("Use my usual weights", onClick = { log.useUsualWeights() })
    }
}
