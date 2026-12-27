package com.thelab.weight

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.AppShortcut
import com.thelab.core.FeatureVisibility
import com.thelab.core.LabFeature
import com.thelab.core.Navigator
import com.thelab.core.WEIGH_IN_ON
import com.thelab.core.WeekTip
import com.thelab.core.data.LoggedWeek
import com.thelab.core.data.Reader
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeekReview
import com.thelab.core.data.preferences
import com.thelab.core.data.trendNow
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZonedDateTime

private const val WEIGH_IN_LINK = "the-lab:weight/log"

@Serializable
data object WeightHome : NavKey

/** Adds a weigh-in for [day], such as 2031-04-05, or corrects the one with this [id]. */
@Serializable
data class LogWeight(val day: String, val id: String? = null) : NavKey

object WeightFeature : LabFeature {
    override val id = "weight"
    override val home = WeightHome
    override val label = "Weight"
    override val icon = R.drawable.ic_weight
    override val shortcuts = listOf(AppShortcut("weight.log", "Weigh in", R.drawable.ic_weight, WEIGH_IN_LINK))

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<WeightHome> { WeightScreen(navigator) }
        entry<LogWeight> { LogWeightScreen(it, onDone = navigator::back) }
    }

    override fun screenAt(link: String): NavKey? = when {
        link == WEIGH_IN_LINK -> LogWeight(LocalDate.now().toString())
        link.startsWith(WEIGH_IN_ON) -> LogWeight(link.removePrefix(WEIGH_IN_ON))
        else -> null
    }

    /** Before today's weigh-in, one tap opens the number pad. After it, the card opens the trend. */
    @Composable
    override fun TodayCard(navigator: Navigator) {
        val today = rememberToday()
        val saved = rememberSaved(today) {
            Triple(preferences().weightUnit, trendNow(today), between(WEIGH_IN, today, today).firstOrNull()?.data)
        }
        val (unit, trend, weighIn) = saved.value ?: Triple(null, null, null)
        val open = if (saved.value == null || weighIn != null) WeightHome else LogWeight(today.toString())
        LabCard(title = label, icon = icon, onClick = { navigator.open(open) }) {
            if (saved.unreadable) LabUnreadable()
            if (unit == null) return@LabCard
            if (trend != null) Text("${unit.text(trend.weightG)} trend", style = MaterialTheme.typography.titleLarge)
            LabHint(if (weighIn == null) "No weigh-in yet today. Tap to log it." else "Weighed in at ${unit.text(weighIn.weightG)} today")
        }
    }

    @Composable
    override fun nextSteps(navigator: Navigator, now: ZonedDateTime) = weightNextSteps(navigator, now)

    /** Only for someone who weighs in already and has a phase, because its calories go by the trend. */
    override fun Reader.weekTips(week: WeekReview, now: OffsetDateTime, context: Context, visibility: FeatureVisibility): List<WeekTip> {
        val today = now.toLocalDate()
        val done = week.weight.weighInDays
        if (!week.isOver(today) || done >= LoggedWeek.WEIGH_IN_DAYS_NEEDED || week.weight.goal == null || latest(WEIGH_IN, week.from.minusDays(1)) == null) return emptyList()
        val before = when (done) {
            0 -> "There was no weigh-in"
            1 -> "There was 1 weigh-in"
            else -> "There were $done weigh-ins"
        }
        return listOf(
            WeekTip(
                "weight.weigh-ins", "Weigh in on at least ${LoggedWeek.WEIGH_IN_DAYS_NEEDED} days",
                "$before last week. The app needs ${LoggedWeek.WEIGH_IN_DAYS_NEEDED} a week to work out what you burn and keep your calories right.", LogWeight(today.toString()),
            ),
        )
    }
}
