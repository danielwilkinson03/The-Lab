package com.thelab.workouts.stuck

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.PastChange
import com.thelab.core.data.undoAutomatic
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
import com.thelab.core.ui.textWithin
import com.thelab.workouts.history.Line
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.lighter.NotNow
import com.thelab.workouts.lighter.Problem
import com.thelab.workouts.lighter.Saver
import com.thelab.workouts.lighter.rememberSaver
import com.thelab.workouts.lighter.text
import com.thelab.workouts.session.now
import kotlinx.serialization.Serializable

/** Every lift that hasn't moved for weeks, and what could help. */
@Serializable
internal data object StuckLifts : NavKey

internal fun EntryProviderScope<NavKey>.stuckScreens(navigator: Navigator) {
    entry<StuckLifts> { StuckScreen(navigator) }
}

@Composable
internal fun rememberStuck(): Saved<AllStuck> {
    val library = ExerciseLibrary.of(LocalContext.current)
    val today = rememberToday()
    return rememberSaved(today) { stuckNews(today, now(), library) }
}

/** Only there when a lift is stuck, or was changed today. */
@Composable
internal fun StuckCard(all: AllStuck, navigator: Navigator) {
    val today = rememberToday()
    val saver = rememberSaver()
    val context = LocalContext.current
    all.justChanged?.let { ChangedCard(it, saver) }
    val lifts = all.lifts.filterNot { notNow(context, it).isQuiet(today) }
    val first = lifts.firstOrNull() ?: return
    val fix = first.fixes.first()
    LabCard(title = "${first.name} is stuck", icon = LabIcons.stuck, wide = true, onClick = { navigator.open(StuckLifts) }) {
        val others = if (lifts.size > 1) " ${lifts.size - 1} more ${if (lifts.size == 2) "is" else "are"} stuck too." else ""
        LabHint("${first.lift.sinceText(today)}. ${fix.why}$others")
        Problem(saver.problem)
        LabSecondaryButton(fix.button, onClick = { saver.save { take(first, fix, today, now()) } })
    }
}

/** What was said yes to today. After that, Undo is on the page for automatic changes. */
@Composable
private fun ChangedCard(change: PastChange, saver: Saver) = LabCard(title = "Your program was changed", icon = LabIcons.program) {
    LabHint(change.data.title)
    LabSecondaryButton("Undo", onClick = { saver.save { undoAutomatic(change.id, now()) } })
}

internal fun notNow(context: Context, news: StuckNews) = NotNow(context, "stuck_lifts", news.lift.exerciseId)

@Composable
private fun StuckScreen(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberStuck()
    val saver = rememberSaver()
    val context = LocalContext.current
    // "Not now" is no saved data, so this draws the page again after one.
    var turnedDown by remember { mutableIntStateOf(0) }
    val all = saved.value
    val lifts = remember(all, turnedDown, today) { all?.lifts.orEmpty().filterNot { notNow(context, it).isQuiet(today) } }
    LabScreen(
        title = "Stuck lifts",
        onBack = navigator::back,
        actions = { AskClaudeButton(all?.copy(lifts = lifts)?.forClaude(today)) },
        bottom = saver.problem?.let { { Problem(it) } },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (all == null) return@LabScreen
        all.justChanged?.let { ChangedCard(it, saver) }
        if (lifts.isEmpty()) LabHint("No lift needs a change now.")
        for (news in lifts) {
            val lift = news.lift
            LabCard(title = news.name) {
                LabHint("${lift.sinceText(today)}.")
                Line("Best, ${lift.beforeOn.textWithin(today)}", lift.before.text(lift.tracking, all.unit))
                Line("Last, ${lift.nowOn.textWithin(today)}", lift.now.text(lift.tracking, all.unit))
                news.fixes.forEachIndexed { i, fix ->
                    LabHint(fix.why)
                    val onClick = { saver.save { take(news, fix, today, now()) } }
                    if (i == 0) LabButton(fix.button, onClick = onClick) else LabSecondaryButton(fix.button, onClick = onClick)
                }
                LabSecondaryButton("Not now", onClick = {
                    notNow(context, news).say(today)
                    turnedDown++
                })
            }
        }
        if (lifts.isNotEmpty()) {
            LabHint("After \"Not now\", the app won't bring that lift up for two weeks.")
            LabCard(title = "What stays", icon = LabIcons.check) { LabHint(WHAT_STAYS) }
        }
    }
}
