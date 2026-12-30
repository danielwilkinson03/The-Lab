package com.thelab.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.Reader
import com.thelab.core.data.Recap
import com.thelab.core.data.monthRecap
import com.thelab.core.data.recapMonths
import com.thelab.core.data.yearRecap
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.LabTurn
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.SEND_TO_FRIENDS
import com.thelab.core.ui.SHARE_CARDS_PART
import com.thelab.core.ui.ShareCardScreen
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.YearMonth

/** A year, or one [month] of it from 1, as cards to tap through. */
@Serializable
data class RecapPage(val year: Int, val month: Int? = null) : NavKey

/** One card of a [page] as a picture for friends, by its [title]. */
@Serializable
data class ShareRecap(val page: RecapPage, val title: String) : NavKey

/** Every year and month there is something to look back on. */
@Serializable
data object RecapList : NavKey

/** It covers every tab and belongs to none, so Settings lists it by itself. */
val RECAP_PART = FeaturePart("review.recap", "Your year in The Lab", "Your year or month as cards to tap through. On Today around New Year and in the first week of each month")

/** On Today, only while there is something new to look back on. Its height is the same before and after reading. */
@Composable
fun RecapTodayCard(navigator: Navigator, today: LocalDate = rememberToday()) {
    if (!isShown(RECAP_PART)) return
    val page = recapFor(today) ?: return
    val saved = rememberSaved(today) { recapMonths(today) }
    // Damaged data is already mentioned on the other cards.
    if (saved.value?.none { it.year == page.year && (page.month == null || it.monthValue == page.month) } ?: saved.unreadable) return
    LabCard(title = "${page.title(today)} in The Lab", icon = LabIcons.record, onClick = { navigator.open(page) }) {
        LabHint(if (page.month == null) "Your year as cards to tap through." else "Your month as cards to tap through.")
    }
}

/** At the end of the weekly review: the way in on every other day. */
@Composable
internal fun RecapListCard(navigator: Navigator) {
    if (!isShown(RECAP_PART)) return
    LabCard(title = "Look back further", icon = LabIcons.record, onClick = { navigator.open(RecapList) }) {
        LabHint("A whole year or month, as cards to tap through.")
    }
}

@Composable
internal fun RecapListScreen(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { recapMonths(today) }
    LabScreen(title = "Look back", onBack = navigator::back) {
        if (saved.unreadable) LabUnreadable()
        val months = saved.value ?: return@LabScreen
        if (months.isEmpty()) LabHint("Nothing to look back on yet. Once you have logged something, its month and year show up here.")
        for ((year, inYear) in months.groupBy { it.year }) {
            LabCard(title = if (year == today.year) "$year so far" else "$year", icon = LabIcons.calendar) {
                LabButton("Look back on $year", { navigator.open(RecapPage(year)) }, Modifier.padding(vertical = 8.dp))
                LabChips(inYear.sorted(), emptyList(), { it.name() }, { navigator.open(RecapPage(year, it.monthValue)) })
            }
        }
    }
}

private fun YearMonth.name() = RecapPage(year, monthValue).title(atDay(1))

@Composable
internal fun RecapScreen(page: RecapPage, navigator: Navigator) {
    val today = rememberToday()
    val shown = Shown(LocalFeatureVisibility.current)
    val saved = rememberSaved(today, page) { recapOf(page, today) }
    val recap = saved.value
    val cards = recap?.cards(shown)
    var picked by rememberSaveable { mutableIntStateOf(0) }
    // Something can have been hidden or deleted meanwhile.
    val at = picked.coerceIn(0, cards?.lastIndex?.coerceAtLeast(0) ?: picked)
    val isLast = cards != null && at >= cards.lastIndex
    val next = { if (isLast) navigator.close(page) else picked = at + 1 }
    val canShare = isShown(SHARE_CARDS_PART)
    LabScreen(
        title = page.title(today),
        onBack = navigator::back,
        actions = {
            LabIconButton(LabIcons.calendar, "Other years and months") { navigator.openFresh(RecapList) }
            AskClaudeButton(recap?.askAbout(shown))
        },
        bottom = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                LabSecondaryButton("Card before", { picked = at - 1 }, Modifier.weight(1f), enabled = at > 0)
                LabSecondaryButton(if (isLast) "Done" else "Next card", next, Modifier.weight(1f), enabled = cards != null)
            }
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (cards == null) return@LabScreen
        if (cards.isEmpty()) return@LabScreen LabHint("Nothing was logged in ${page.title(today)}.")
        Places(at, cards.size)
        if (!recap.isOver) LabHint("It isn't over yet, so these numbers still grow.")
        LabTurn(at) { place ->
            // While the old card leaves, there can be fewer cards than it knew.
            cards.getOrNull(place)?.let { card -> LabHued(card.hue) { 
                    StoryCard(
                        card, onTap = { if (place == at) next() }, onImport = { navigator.open(ImportHistory) },
                        onShare = if (canShare && card.toShare("") != null) ({ navigator.open(ShareRecap(page, card.title)) }) else null,
                    )
                } }
        }
    }
}

/** The numbers are worked out again, so a picture never says something else than the card. */
@Composable
internal fun ShareRecapScreen(key: ShareRecap, navigator: Navigator) {
    val today = rememberToday()
    val shown = Shown(LocalFeatureVisibility.current)
    val saved = rememberSaved(today, key.page) { recapOf(key.page, today) }
    val card = saved.value?.cards(shown)?.firstOrNull { it.title == key.title }
    val subjects = saved.value?.let { listOfNotNull(card?.toShare(key.page.title(LocalDate.of(key.page.year + 1, 1, 1)))) }
    LabHued(card?.hue ?: LabHue.PLAIN) { ShareCardScreen(subjects, key.title, navigator::back, saved.unreadable) }
}

private fun Reader.recapOf(page: RecapPage, today: LocalDate): Recap = page.month?.let { monthRecap(YearMonth.of(page.year, it), today) } ?: yearRecap(page.year, today)

/** One mark for each card, filled up to the one that is open. */
@Composable
private fun Places(at: Int, count: Int) = Row(
    Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Card ${at + 1} of $count" },
    Arrangement.spacedBy(4.dp),
) {
    for (n in 0 until count) {
        Box(Modifier.weight(1f).height(6.dp).background(if (n <= at) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest))
    }
}

/** Fills most of the page, and grows with large text. A tap anywhere goes on. */
@Composable
private fun StoryCard(card: RecapCard, onTap: () -> Unit, onImport: () -> Unit, onShare: (() -> Unit)?) = LabCard(
    title = card.title, icon = card.icon, onClick = onTap, wide = true,
    actions = onShare?.let { { LabIconButton(LabIcons.share, SEND_TO_FRIENDS, it) } },
) {
    Column(Modifier.fillMaxWidth().heightIn(min = 540.dp).padding(vertical = 16.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        // A name is longer than a number.
        Text(card.big, style = if (card.big.length <= 13) MaterialTheme.typography.displayLarge else MaterialTheme.typography.displaySmall)
        card.unit?.let { Text(it, style = MaterialTheme.typography.headlineSmall) }
        if (card.bars.any { it.second > 0 }) Bars(card.bars)
        card.lines.forEach { Text(it, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge) }
        if (card.offersImport) LabSecondaryButton("Bring over MacroFactor history", onImport, Modifier.padding(top = 8.dp), icon = LabIcons.bringIn)
    }
}

/** Month by month, in the color of the tab. */
@Composable
private fun Bars(bars: List<Pair<String, Int>>) {
    val most = bars.maxOf { it.second }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).clearAndSetSemantics { contentDescription = "Month by month: ${bars.joinToString { "${it.second}" }}" },
        Arrangement.spacedBy(6.dp),
    ) {
        for ((label, count) in bars) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height(88.dp), contentAlignment = Alignment.BottomCenter) {
                Box(Modifier.fillMaxWidth().fillMaxHeight(maxOf(0.02f, count.toFloat() / most)).background(LabTheme.hue))
            }
            LabHint(label)
        }
    }
}
