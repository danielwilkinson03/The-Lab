package com.thelab.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.Editor
import com.thelab.core.data.Experiment
import com.thelab.core.data.ExperimentAnswer
import com.thelab.core.data.ExperimentCount
import com.thelab.core.data.ExperimentPlan
import com.thelab.core.data.ExperimentWorkout
import com.thelab.core.data.LEAST_EACH_SIDE
import com.thelab.core.data.LabStore
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.addExperimentWeeks
import com.thelab.core.data.canAddWeeks
import com.thelab.core.data.canGoOn
import com.thelab.core.data.experimentAnswer
import com.thelab.core.data.experimentCount
import com.thelab.core.data.experimentPlan
import com.thelab.core.data.experiments
import com.thelab.core.data.goOnWithExperiment
import com.thelab.core.data.leaveOut
import com.thelab.core.data.runningExperiment
import com.thelab.core.data.stopExperiment
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabSwitchRow
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberNotificationPermission
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import java.time.LocalDate
import kotlin.math.abs
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** The experiment that is running, and those before it. */
@Serializable
data object Experiments : NavKey

/** What came out of one. */
@Serializable
data class ExperimentResult(val id: String) : NavKey

/** It covers food, sleep and lifting, and belongs to no tab, so Settings lists it by itself. */
val EXPERIMENTS_PART = FeaturePart("review.experiments", "Run an experiment", "Test one thing on yourself, in weeks with and without it")

/** Belongs to [EXPERIMENTS_PART], and does nothing while that is hidden. */
val EXPERIMENT_MORNING_PART = FeaturePart("review.experiments.morning", "Tell me what kind of day it is", "A notification at 8 each morning of an experiment")

/** The result is about lifting, so there is nothing to test without that tab. */
@Composable
internal fun experimentsShown() = isShown(EXPERIMENTS_PART) && Shown(LocalFeatureVisibility.current).workouts

/** For how many days the answer stays on Today. */
private const val DAYS_NEWS = 7L

/** @property plan the running one. @property done the newest answer, while it is news. Neither is there without an experiment. */
internal class ExperimentNow(val plan: ExperimentPlan?, val done: Pair<Experiment, ExperimentAnswer>?)

internal fun Reader.experimentNow(today: LocalDate): ExperimentNow {
    runningExperiment(today)?.let { return ExperimentNow(it.second, null) }
    val newest = experiments().lastOrNull()?.data
    val last = newest?.let { experimentPlan(it).lastDay }
    val isNews = newest != null && newest.lastDay == null && last != null && today <= last.plusDays(DAYS_NEWS)
    return ExperimentNow(null, if (isNews) newest!! to experimentAnswer(newest) else null)
}

/** On Today. @param always also shows the way in when there is no experiment. */
@Composable
internal fun ExperimentCard(navigator: Navigator, always: Boolean) {
    if (!experimentsShown()) return
    val today = rememberToday()
    val saved = rememberSaved(today) { experimentNow(today) }
    val now = saved.value
    val day = now?.plan?.textOn(today)
    val done = now?.done
    if (day == null && done == null && !always) return
    val title = if (day != null) day.title else if (done != null) "Your experiment is done" else "Run an experiment"
    LabCard(title = title, icon = LabIcons.test, onClick = { navigator.open(Experiments) }) {
        if (saved.unreadable) LabUnreadable()
        LabHint(if (day != null) day.details else if (done != null) done.first.headline(done.second) + "." else "Does caffeine help your lifts? Test it on yourself.")
    }
}

private class Past(val record: Record<Experiment>, val plan: ExperimentPlan, val answer: ExperimentAnswer?)

private class AllExperiments(val running: Pair<Record<Experiment>, ExperimentPlan>?, val count: ExperimentCount?, val past: List<Past>)

private fun Reader.pastExperiment(record: Record<Experiment>) =
    Past(record, experimentPlan(record.data), if (record.data.lastDay == null) experimentAnswer(record.data) else null)

private fun Reader.allExperiments(today: LocalDate): AllExperiments {
    val running = runningExperiment(today)
    val past = experiments().filter { it.id != running?.first?.id }.reversed().map { pastExperiment(it) }
    return AllExperiments(running, running?.let { experimentCount(it.first.data) }, past)
}

private class Saver(val message: String?, val save: (Editor.() -> Unit) -> Unit)

@Composable
private fun rememberSaver(): Saver {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    return Saver(message) { change ->
        scope.launch { message = if (runCatching { store.edit(change) }.isSuccess) null else "That didn't save. Nothing was changed. Try again." }
    }
}

@Composable
private fun Message(text: String?) {
    if (text != null) Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
internal fun ExperimentsScreen(navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { allExperiments(today) }
    val saver = rememberSaver()
    val all = saved.value
    LabScreen(
        title = "Experiments",
        onBack = navigator::back,
        bottom = {
            Message(saver.message)
            if (all != null && all.running == null) LabButton("New experiment", onClick = { navigator.open(NewExperiment) }, icon = LabIcons.test)
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (all == null) return@LabScreen
        val running = all.running
        if (running != null) Running(running.first, running.second, all.count!!, today, saver)
        else if (all.past.isEmpty()) {
            LabCard(title = "Does it work for you?", icon = LabIcons.test) {
                LabHint("Pick one thing to test, such as caffeine before lifting. The app mixes up the weeks, tells you each morning which kind it is, and says at the end if it made a difference.")
            }
        }
        if (all.past.isNotEmpty()) Text("Earlier", Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        for (past in all.past) {
            LabCard(title = past.record.data.title, onClick = { navigator.open(ExperimentResult(past.record.id)) }) {
                LabHint(past.answer?.let { past.record.data.headline(it) } ?: "Stopped early")
                LabHint(past.plan.dates())
            }
        }
        HowItWorks()
    }
}

@Composable
private fun HowItWorks() = LabCard(title = "How this works") { HOW_EXPERIMENTS_WORK.forEach { LabHint(it) } }

@Composable
private fun Running(record: Record<Experiment>, plan: ExperimentPlan, count: ExperimentCount, today: LocalDate, saver: Saver) {
    val experiment = record.data
    val text = plan.textOn(today) ?: return
    LabCard(title = text.title, icon = LabIcons.test) {
        LabHint(text.details)
        Weeks(plan, today)
        if (experiment.title != text.title) LabHint("You're testing: ${experiment.title}.")
    }
    LabCard(title = "So far", icon = LabIcons.lift) {
        Text(count.text, style = MaterialTheme.typography.bodyLarge)
        LabBar(count.each.toFloat() / LEAST_EACH_SIDE)
        LabHint(if (count.each < LEAST_EACH_SIDE) "It needs at least $LEAST_EACH_SIDE each way." else "That's enough each way. More makes the answer surer.")
        count.leftOutText?.let { LabHint(it) }
        LabHint(plan.lastDay?.let { "The answer comes after ${it.asDate()}." } ?: "The answer comes once every week is done.")
    }
    val days = listOf(today to "Today went differently", today.minusDays(1) to "Yesterday went differently").filter { (day) -> plan.on(day) != null }
    if (days.isNotEmpty()) {
        LabCard(title = "Didn't go to plan?", icon = LabIcons.missed) {
            LabHint("No problem. Its workout is left out, so the answer stays honest." + if (experiment.carbsMg != null) " Days when your food log says otherwise are left out by themselves." else "")
            for ((day, label) in days) LabSwitchRow(label, day in experiment.leftOut, { saver.save { leaveOut(record.id, day, it) } })
        }
    }
    if (isShown(EXPERIMENT_MORNING_PART)) {
        val permission = rememberNotificationPermission()
        if (!permission.allowed) {
            LabCard(title = "The morning message can't show", icon = LabIcons.warning) {
                LabHint("Android doesn't let The Lab show notifications yet.")
                LabSecondaryButton("Allow notifications", onClick = permission.ask)
            }
        }
    }
    // The day is asked again on a tap, in case midnight has passed since the screen opened.
    LabSecondaryButton("Stop this experiment", onClick = { saver.save { stopExperiment(record.id, LocalDate.now()) } })
}

/** Every week so far, and how many are left. The kind of a later week stays a secret, so that nobody can plan around it. */
@Composable
private fun Weeks(plan: ExperimentPlan, today: LocalDate) {
    val weeks = plan.experiment.weeks
    // On hold, it is still the week of the last day that had one.
    val now = plan.weekUpTo(today)
    val texts = weeks.mapIndexed { i, with -> if (now == null || i > now) "?" else if (with) "Yes" else "No" }
    val said = "Weeks so far: " + texts.filter { it != "?" }.ifEmpty { listOf("none") }.joinToString().lowercase() + ". ${texts.count { it == "?" }} to come."
    FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).clearAndSetSemantics { contentDescription = said },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        texts.forEachIndexed { i, text ->
            val colors = MaterialTheme.colorScheme
            val isYes = text == "Yes"
            Box(
                Modifier
                    .background(if (isYes) colors.primary else colors.surfaceContainerLowest, MaterialTheme.shapes.small)
                    .border(if (i == now) 2.dp else 1.dp, if (i == now) LabTheme.hue else colors.outline, MaterialTheme.shapes.small)
                    .widthIn(min = 38.dp).heightIn(min = 38.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text, Modifier.padding(4.dp), color = if (isYes) colors.onPrimary else if (text == "?") colors.onSurfaceVariant else colors.onSurface, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
internal fun ExperimentResultScreen(key: ExperimentResult, navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(key) { listOfNotNull(experiments().firstOrNull { it.id == key.id }?.let { pastExperiment(it) }) }
    val saver = rememberSaver()
    val past = saved.value?.firstOrNull()
    val experiment = past?.record?.data
    val answer = past?.answer
    LabScreen(
        title = "Experiment",
        onBack = navigator::back,
        actions = { AskClaudeButton(answer?.let { past.plan.forClaude(it) }) },
        bottom = {
            Message(saver.message)
            fun change(edit: Editor.() -> Unit) {
                saver.save(edit)
                navigator.close(key)
            }
            if (experiment != null && experiment.canGoOn(today)) LabButton("Go on with it", onClick = { change { goOnWithExperiment(key.id, LocalDate.now()) } }, icon = LabIcons.start)
            if (answer != null && past.plan.canAddWeeks(answer, today)) LabButton("Add 2 more weeks", onClick = { change { addExperimentWeeks(key.id, LocalDate.now()) } }, icon = LabIcons.add)
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        if (past == null || experiment == null) return@LabScreen
        Column {
            Text(experiment.title, style = MaterialTheme.typography.titleLarge)
            LabHint("${past.plan.dates()}, ${experiment.weeks.size} weeks")
        }
        if (answer == null) {
            LabCard(title = "Stopped early", icon = LabIcons.test) { LabHint(experiment.stoppedText) }
        } else {
            LabCard(title = experiment.headline(answer), icon = LabIcons.test) { LabHint(answer.explanation()) }
            if (answer.workouts.isNotEmpty()) {
                LabCard(title = "Every workout", icon = LabIcons.bars) {
                    LabHint("Each dot is one workout. Further to the right is stronger than usual for you at the time.")
                    val far = answer.workouts.maxOf { abs(it.score) }.coerceAtLeast(0.03)
                    for (with in listOf(true, false)) {
                        val times = answer.times(with)
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(16.dp)) {
                            Text(experiment.side(with), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Text("${times.good} of ${times.of} better", style = MaterialTheme.typography.titleMedium)
                        }
                        Dots(answer.workouts.filter { it.with == with }, far, with)
                    }
                    Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, Arrangement.SpaceBetween) {
                        LabHint("Weaker")
                        LabHint("Usual")
                        LabHint("Stronger")
                    }
                    answer.count.leftOutText?.let { LabHint(it) }
                }
            }
        }
        HowItWorks()
    }
}

/** One row of dots around the middle, which is what was usual. [far] is at both edges. */
@Composable
private fun Dots(workouts: List<ExperimentWorkout>, far: Double, with: Boolean) {
    val color = if (with) LabTheme.hue else MaterialTheme.colorScheme.onSurface
    val line = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.fillMaxWidth().height(44.dp).clearAndSetSemantics {}) {
        val radius = 5.dp.toPx()
        drawLine(line, Offset(center.x, 0f), Offset(center.x, size.height), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        workouts.forEachIndexed { i, workout ->
            // Three heights in turn, so that workouts that went the same don't cover each other.
            val at = Offset(center.x + (workout.score / far).toFloat() * (center.x - 2 * radius), size.height * (1 + i % 3) / 4)
            if (with) drawCircle(color, radius, at) else drawCircle(color, radius, at, style = Stroke(2.dp.toPx()))
        }
    }
}
