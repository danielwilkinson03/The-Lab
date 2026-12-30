package com.thelab.app

import androidx.compose.runtime.key
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.app.macrofactor.ImportScreen
import com.thelab.claude.ClaudeConnectionScreen
import com.thelab.core.LabFeature
import com.thelab.core.LabTool
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import kotlinx.serialization.Serializable

@Serializable
data object TodayHome : NavKey

/** The first tab: what needs an answer, then the cards that the owner put there in their own order, and the way into Settings. */
class TodayFeature(private val features: List<LabFeature>) : LabFeature {
    override val id = "today"
    override val home = TodayHome
    override val label = "Today"
    override val icon = R.drawable.ic_today
    override val hue = LabHue.SKY
    override val tools = listOf(
        LabTool("Weekly review", R.drawable.ic_review, WEEKLY_REVIEW_PART) { WeeklyReview() },
        LabTool("What works for me", R.drawable.ic_patterns, { it.isShown(PATTERNS_PART) && Shown(it).run { workouts || targets } }) { Patterns },
        LabTool("Experiments", LabIcons.test, { it.isShown(EXPERIMENTS_PART) && Shown(it).workouts }) { Experiments },
        LabTool("Look back", LabIcons.record, RECAP_PART) { RecapList },
        LabTool("Sick, traveling or swamped", LabIcons.hold, LIFE_PAUSE_PART) { LifePausePage },
        LabTool("Claude connection", LabIcons.link) { ClaudeConnection },
        LabTool("Automatic changes", LabIcons.automatic) { Automatic },
        LabTool("Customize Today", LabIcons.arrange) { ArrangeToday },
        LabTool("Settings", R.drawable.ic_settings) { Settings },
    )

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<TodayHome> {
            LabScreen(
                title = label,
                actions = {
                    LabIconButton(R.drawable.ic_arrange, "Customize Today") { navigator.open(ArrangeToday) }
                    LabIconButton(R.drawable.ic_settings, "Settings") { navigator.open(Settings) }
                },
            ) {
                OnHoldCard(navigator)
                BackupProblemCard(onOpen = { navigator.open(Settings) })
                ProposalsCard(onOpen = { navigator.open(Proposals) })
                val visibility = LocalFeatureVisibility.current
                if (features.none { visibility.isShown(it.id) }) return@LabScreen LabHint("Everything is hidden. Turn features back on in Settings, at the top right.")
                val cards = arrangedCards(features)
                cards.off.forEach { key(it.id) { LabHued(it.hueIn(features)) { it.whenOff(navigator) } } }
                if (cards.on.isEmpty()) LabHint("Nothing is on this page. Choose what you want here with the first button at the top right.")
                cards.on.forEach { key(it.id) { LabHued(it.hueIn(features)) { it.content(navigator) } } }
            }
        }
        entry<ArrangeToday> { ArrangeTodayScreen(features, onBack = navigator::back) }
        entry<Proposals> { LabHued(LabHue.PINK) { ProposalsScreen(onBack = navigator::back) } }
        entry<WeeklyReview> { WeeklyReviewScreen(it, navigator) }
        entry<Patterns> { PatternsScreen(navigator) }
        entry<Experiments> { ExperimentsScreen(navigator) }
        entry<NewExperiment> { NewExperimentScreen(navigator) }
        entry<ExperimentResult> { ExperimentResultScreen(it, navigator) }
        entry<RecapPage> { RecapScreen(it, navigator) }
        entry<RecapList> { RecapListScreen(navigator) }
        entry<ShareRecap> { ShareRecapScreen(it, navigator) }
        entry<LifePausePage> { LifePauseScreen(navigator) }
        entry<Settings> { SettingsScreen(features, navigator) }
        entry<Licenses> { LicensesScreen(onBack = navigator::back) }
        entry<ImportHistory> { ImportScreen(navigator) }
        entry<Automatic> { AutomaticScreen(features, onBack = navigator::back) }
        entry<ClaudeConnection> { LabHued(LabHue.PINK) { ClaudeConnectionScreen(onOpenSuggestions = { navigator.open(Proposals) }, onBack = navigator::back) } }
    }

    /** From the warning that a backup failed, the news that a week is ready, and the morning message of an experiment. */
    override fun screenAt(link: String): NavKey? = when (link) {
        BACKUP_LINK -> Settings
        REVIEW_LINK -> WeeklyReview()
        COACHING_LINK -> WeeklyReview(withClaude = true)
        EXPERIMENT_LINK -> Experiments
        else -> null
    }
}
