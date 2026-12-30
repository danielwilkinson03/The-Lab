package com.thelab.app

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.thelab.core.FeatureVisibility
import com.thelab.core.LabFeature
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.TodayCard
import com.thelab.core.TodayCard.Type
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabIcons

/** The cards that are on Today, in order, and the others. Those of hidden features are in neither. */
class ArrangedCards(val on: List<TodayCard>, val off: List<TodayCard>)

/**
 * What the owner chose for Today. Kept in the app's display settings, and no part of the history.
 *
 * [order] has the cards that were on Today at the last change, and [off] those that were taken off. A card in neither is
 * new since then: it comes last if it starts on Today, and otherwise waits to be chosen.
 */
class TodayLayout(chosen: Choice = Choice(), private val save: (Choice) -> Unit = {}) {
    data class Choice(val order: List<String> = emptyList(), val off: Set<String> = emptySet())

    var choice by mutableStateOf(chosen)
        private set

    /** Also brings back an earlier choice. */
    fun choose(choice: Choice) {
        this.choice = choice
        save(choice)
    }

    private fun placed(all: List<TodayCard>): List<TodayCard> {
        val byId = all.associateBy { it.id }
        return choice.order.mapNotNull(byId::get) + all.filter { it.startsOn && it.id !in choice.order && it.id !in choice.off }
    }

    fun arrange(features: List<LabFeature>, visibility: FeatureVisibility): ArrangedCards {
        val shown = cardsOf(features.filter { visibility.isShown(it.id) }).map { it.id }.toSet()
        val all = cardsOf(features)
        val on = placed(all).filter { it.id in shown && it.part?.let { part -> visibility.isShown(part.id) } != false }
        return ArrangedCards(on, all.filter { it.id in shown && it !in on })
    }

    /** Puts [card] last on Today, or back where it was when only its part was hidden. */
    fun turnOn(card: TodayCard, features: List<LabFeature>, visibility: FeatureVisibility) {
        val now = placed(cardsOf(features)).map { it.id }
        choose(Choice(if (card.id in now) now else now + card.id, choice.off - card.id))
        card.part?.let { visibility.setShown(it.id, true) }
    }

    fun turnOff(card: TodayCard, features: List<LabFeature>, visibility: FeatureVisibility) {
        // The same switch as in Settings, so that the two can't disagree.
        if (card.part?.id == card.id) return visibility.setShown(card.id, false)
        choose(Choice(placed(cardsOf(features)).map { it.id } - card.id, choice.off + card.id))
    }

    /** Moves a card to the place of another that is on Today. Cards that are hidden now keep their own places. */
    fun move(card: TodayCard, to: TodayCard, features: List<LabFeature>, visibility: FeatureVisibility) {
        val on = arrange(features, visibility).on.map { it.id }
        val moved = (on - card.id).toMutableList().apply { add(on.indexOf(to.id), card.id) }.iterator()
        choose(choice.copy(order = placed(cardsOf(features)).map { if (it.id in on) moved.next() else it.id }))
    }

    companion object {
        /** The choice saved on this phone. */
        fun load(context: Context): TodayLayout {
            val settings = context.getSharedPreferences("today_layout", Context.MODE_PRIVATE)
            val order = settings.getString("order", null).orEmpty().split(' ').filter { it.isNotEmpty() }
            return TodayLayout(Choice(order, settings.getStringSet("off", null).orEmpty().toSet())) {
                settings.edit().putString("order", it.order.joinToString(" ")).putStringSet("off", it.off).apply()
            }
        }
    }
}

@Composable
internal fun rememberTodayLayout(): TodayLayout {
    val app = LocalContext.current.applicationContext
    return remember(app) { TodayLayout.load(app) }
}

@Composable
internal fun arrangedCards(features: List<LabFeature>): ArrangedCards = rememberTodayLayout().arrange(features, LocalFeatureVisibility.current)

/** The color of the tab that the card is from. The app's own cards have the one of Today. */
internal fun TodayCard.hueIn(features: List<LabFeature>): LabHue =
    features.firstOrNull { feature -> feature.todayCards.any { it.id == id } }?.hue ?: LabHue.SKY

/** Everything that [features] and the app itself have for Today, in the order it starts with. */
internal fun cardsOf(features: List<LabFeature>): List<TodayCard> = buildList {
    add(TodayCard(NEXT_PART.id, "What's next", "Your most likely next step, one tap away", Type.TRACKER, LabIcons.next, startsOn = true, part = NEXT_PART) { navigator ->
        val visibility = LocalFeatureVisibility.current
        NextCard(features.filter { visibility.isShown(it.id) }, navigator)
    })
    features.forEach { addAll(it.todayCards) }
    add(TodayCard("review.recap.today", "Your year in The Lab", "Your year or month to look back on. It shows when one just ended", Type.TRACKER, LabIcons.record, startsOn = true, part = RECAP_PART) { RecapTodayCard(it) })
    add(TodayCard("review.weekly.today", "Weekly review", "Your last week, and what to change", Type.TRACKER, R.drawable.ic_review, startsOn = true, part = WEEKLY_REVIEW_PART) { WeeklyReviewCard(it) })
    add(TodayCard(PATTERNS_PART.id, "What works for me", "What your better workouts and days have in common", Type.TRACKER, R.drawable.ic_patterns, startsOn = true, part = PATTERNS_PART) { PatternsCard(it) })
    // What kind of day it is has to be seen, so a running experiment is there without the card too.
    add(TodayCard("review.experiments.today", "Experiments", "Test one thing on yourself. One that is running always shows", Type.TOOL, LabIcons.test, part = EXPERIMENTS_PART, whenOff = { ExperimentCard(it, always = false) }) { ExperimentCard(it, always = true) })
    add(TodayCard(LIFE_PAUSE_PART.id, "Sick, traveling or swamped", "The way to put everything on hold. It shows while nothing is", Type.TOOL, LabIcons.hold, startsOn = true, part = LIFE_PAUSE_PART) { PutOnHoldCard(it) })
}
