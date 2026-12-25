package com.thelab.app

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.app.macrofactor.ImportScreen
import com.thelab.claude.ClaudeConnectionScreen
import com.thelab.core.LabFeature
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabScreen
import kotlinx.serialization.Serializable

@Serializable
data object TodayHome : NavKey

/** The first tab: what is on hold, a failed backup, what's next, one card from each feature that isn't hidden, what Claude suggested, the weekly review, what works for the owner, the way to put things on hold, and the way into Settings. */
class TodayFeature(private val features: List<LabFeature>) : LabFeature {
    override val id = "today"
    override val home = TodayHome
    override val label = "Today"
    override val icon = R.drawable.ic_today

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<TodayHome> {
            LabScreen(
                title = label,
                actions = { LabIconButton(R.drawable.ic_settings, "Settings") { navigator.open(Settings) } },
            ) {
                OnHoldCard(navigator)
                BackupProblemCard(onOpen = { navigator.open(Settings) })
                val visibility = LocalFeatureVisibility.current
                val shown = features.filter { visibility.isShown(it.id) }
                NextCard(shown, navigator)
                ProposalsCard(onOpen = { navigator.open(Proposals) })
                shown.forEach { it.TodayCard(navigator) }
                if (shown.isNotEmpty()) {
                    WeeklyReviewCard(navigator)
                    PatternsCard(navigator)
                    PutOnHoldCard(navigator)
                }
                if (shown.isEmpty()) LabHint("Everything is hidden. Turn features back on in Settings, at the top right.")
            }
        }
        entry<Proposals> { ProposalsScreen(onBack = navigator::back) }
        entry<WeeklyReview> { WeeklyReviewScreen(it, navigator) }
        entry<Patterns> { PatternsScreen(navigator) }
        entry<LifePausePage> { LifePauseScreen(navigator) }
        entry<Settings> { SettingsScreen(features, navigator) }
        entry<ImportHistory> { ImportScreen(navigator) }
        entry<Automatic> { AutomaticScreen(features, onBack = navigator::back) }
        entry<ClaudeConnection> { ClaudeConnectionScreen(onOpenSuggestions = { navigator.open(Proposals) }, onBack = navigator::back) }
    }

    /** From the warning that a backup failed, and the news that a week is ready. */
    override fun screenAt(link: String): NavKey? = when (link) {
        BACKUP_LINK -> Settings
        REVIEW_LINK -> WeeklyReview()
        COACHING_LINK -> WeeklyReview(withClaude = true)
        else -> null
    }

    @Composable
    override fun TodayCard(navigator: Navigator) = Unit
}
