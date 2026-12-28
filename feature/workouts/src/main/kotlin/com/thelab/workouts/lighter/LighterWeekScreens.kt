package com.thelab.workouts.lighter

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.Editor
import com.thelab.core.data.LabStore
import com.thelab.core.data.endLighterWeek
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.Saved
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.core.ui.textWithin
import com.thelab.workouts.history.Line
import com.thelab.workouts.session.now
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** Why a lighter week could help now, what it changes, and starting or ending one. */
@Serializable
internal data object LighterWeekInfo : NavKey

internal fun EntryProviderScope<NavKey>.lighterScreens(navigator: Navigator) {
    entry<LighterWeekInfo> { LighterWeekScreen(navigator) }
}

@Composable
internal fun rememberLighterNews(): Saved<LighterNews> {
    val today = rememberToday()
    return rememberSaved(today) { lighterNews(today) }
}

/** Saves right away, and has a sentence to show when that didn't work. */
internal class Saver(val problem: String?, val save: (Editor.() -> Unit) -> Unit)

@Composable
internal fun rememberSaver(): Saver {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    return Saver(problem) { change ->
        scope.launch { problem = if (runCatching { store.edit(change) }.isSuccess) null else "That didn't save. Nothing was changed. Try again." }
    }
}

@Composable
internal fun Problem(text: String?) {
    if (text != null) Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

/** Several stuck lifts point to being tired. Then a lighter week comes before changing any of them. */
internal fun LighterNews.isBroughtUp(notNow: NotNow, today: LocalDate) = suggest && !notNow.isQuiet(today)

/**
 * Only there when there is something to say. One that is going on always shows, also when the owner turned
 * suggestions off, because it explains why there are fewer sets.
 */
@Composable
internal fun LighterWeekCard(news: LighterNews, navigator: Navigator) {
    val today = rememberToday()
    val saver = rememberSaver()
    val context = LocalContext.current
    val notNow = remember(context) { NotNow(context) }
    val open = { navigator.open(LighterWeekInfo) }
    if (news.week != null) {
        return LabCard(title = "Lighter week", icon = LabIcons.lighter, onClick = open) { LabHint("${news.week.text(today)} Half the sets.") }
    }
    if (!news.isBroughtUp(notNow, today)) return
    LabCard(title = "Consider a lighter week", icon = LabIcons.lighter, wide = true, onClick = open) {
        LabHint("${news.check.stuck.reason()} A week with half the sets can help you recover.")
        Problem(saver.problem)
        LabSecondaryButton("Use it next week", onClick = { saver.save { takeLighterWeek(news.nextWeek, today, now()) } })
    }
}

@Composable
private fun LighterWeekScreen(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberLighterNews()
    val saver = rememberSaver()
    val context = LocalContext.current
    val notNow = remember(context) { NotNow(context) }
    val news = saved.value
    val week = news?.week
    LabScreen(
        title = "Lighter week",
        onBack = navigator::back,
        actions = { AskClaudeButton(news?.forClaude(today)) },
        bottom = {
            Problem(saver.problem)
            when {
                news == null -> {}
                // On its last day there is nothing left to end.
                week != null -> if (today < week.lastDay) LabSecondaryButton(if (today < week.day) "Call it off" else "End it now", onClick = { saver.save { endLighterWeek(today) } })
                else -> {
                    LabButton("Use it next week", onClick = { saver.save { takeLighterWeek(news.nextWeek, today, now()) } })
                    // Tomorrow can already be next week.
                    if (news.soonest != news.nextWeek) {
                        LabSecondaryButton("Start ${if (news.soonest == today) "today" else "tomorrow"}", onClick = { saver.save { takeLighterWeek(news.soonest, today, now()) } })
                    }
                }
            }
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (news == null) return@LabScreen
        if (week != null) {
            LabCard(title = if (today < week.day) "Planned" else "Going on now") {
                Text(week.text(today))
                if (today in week.day..<week.lastDay) LabHint("If you end it now, the workouts you did in it still count as lighter ones.")
            }
        } else {
            LabCard(title = if (news.check.suggestsLighterWeek) "Why now" else "Your lifts now") {
                when {
                    news.check.compared == 0 -> LabHint("There aren't enough workouts yet to compare. It takes at least 3 with the same exercise.")
                    news.check.stuck.isEmpty() -> LabHint("None of your lifts are stuck, so nothing points to a lighter week. You can still take one.")
                    else -> LabHint("${news.check.countText()}." + if (news.check.suggestsLighterWeek) " When that many stall at once, being tired is often the reason." else " That is too few to point to a lighter week. You can still take one.")
                }
                for (lift in news.check.stuck) {
                    Line(lift.name, lift.now.text(lift.tracking, news.unit), hint = "${lift.trendText()}. Before, ${lift.beforeOn.textWithin(today)}: ${lift.before.text(lift.tracking, news.unit)}")
                }
            }
        }
        LabCard(title = "What changes", icon = LabIcons.adjust) { LabHint(WHAT_CHANGES) }
        LabCard(title = "What stays", icon = LabIcons.check) { LabHint(WHAT_STAYS) }
        if (week == null) {
            LabHint("Next week is ${news.nextWeek.text(today)} through ${news.nextWeek.plusDays(6).text(today)}.")
            if (news.isBroughtUp(notNow, today)) {
                LabSecondaryButton("Not now", onClick = {
                    notNow.say(today)
                    navigator.back()
                })
                LabHint("The app won't suggest it again for two weeks.")
            }
        }
    }
}
