package com.thelab.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.navigation3.runtime.NavKey
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.Experiment
import com.thelab.core.data.Experiment.What
import com.thelab.core.data.LEAST_EACH_SIDE
import com.thelab.core.data.LabStore
import com.thelab.core.data.Reader
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.drawWeeks
import com.thelab.core.data.experimentStart
import com.thelab.core.data.hasLifting
import com.thelab.core.data.startExperiment
import com.thelab.core.isShown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.confirmLeaving
import com.thelab.core.ui.rememberNotificationPermission
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Choosing what to test. */
@Serializable
data object NewExperiment : NavKey

private val What.label
    get() = when (this) {
        What.CAFFEINE -> "Caffeine before lifting"
        What.CARBS -> "Carbs the day before"
        What.BEDTIME -> "Bedtime"
        What.SOMETHING_ELSE -> "Something else"
    }

private val BEDTIMES = listOf(21 to 30, 22 to 0, 22 to 30, 23 to 0, 23 to 30, 0 to 0).map { (hour, minute) -> LocalTime.of(hour, minute) }

private val LENGTHS = listOf(6, 8, 10, 12)

private const val MOST_NAME = 60

/** @property lastFourWeeks how many workouts there were, to say how many an experiment will have. */
private class Before(val lastFourWeeks: Int, val start: LocalDate)

private fun Reader.before(today: LocalDate) =
    Before(between(WORKOUT, today.minusDays(28), today.minusDays(1)).count { it.data.endedAt != null && it.data.hasLifting }, experimentStart(today))

@Composable
internal fun NewExperimentScreen(navigator: Navigator) {
    val today = rememberToday()
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    val permission = rememberNotificationPermission()
    val saved = rememberSaved(today) { before(today) }
    val food = Shown(LocalFeatureVisibility.current).food
    val morning = isShown(EXPERIMENT_MORNING_PART)
    var what by rememberSaveable { mutableStateOf(What.CAFFEINE) }
    var grams by rememberSaveable { mutableStateOf("300") }
    var bedBy by rememberSaveable { mutableStateOf(LocalTime.of(23, 0)) }
    var name by rememberSaveable { mutableStateOf("") }
    var dayBefore by rememberSaveable { mutableStateOf(false) }
    var weeks by rememberSaveable { mutableIntStateOf(8) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    fun start() {
        val amount = grams.toLongOrNull() ?: 0
        message = when {
            what == What.CARBS && amount !in 50..999 -> "Type an amount between 50 and 999 g."
            what == What.SOMETHING_ELSE && name.isBlank() -> "Type what you want to test."
            what == What.SOMETHING_ELSE && wearsOffTooSlowly(name) -> "That builds up over weeks and takes weeks to wear off. The weeks without it would still have it, so this can't test it."
            else -> null
        }
        if (message != null || saving) return
        saving = true
        scope.launch {
            try {
                store.edit {
                    val now = LocalDate.now()
                    val experiment = Experiment(
                        day = experimentStart(now),
                        what = what,
                        name = name.trim().takeIf { what == What.SOMETHING_ELSE },
                        dayBefore = if (what == What.SOMETHING_ELSE) dayBefore else what != What.CAFFEINE,
                        carbsMg = (amount * 1000).takeIf { what == What.CARBS },
                        bedBy = bedBy.takeIf { what == What.BEDTIME },
                        weeks = drawWeeks(weeks),
                    )
                    // With one already running, as after a double tap, the page behind this one shows it.
                    startExperiment(experiment, now)
                }
                if (morning && !permission.allowed) permission.ask()
                navigator.close(NewExperiment)
            } catch (_: Exception) {
                message = "That didn't save. Nothing was changed. Try again."
                saving = false
            }
        }
    }

    val leave = confirmLeaving(changed = name.isNotBlank(), onLeave = navigator::back)
    LabScreen(
        title = "New experiment",
        onBack = leave,
        bottom = {
            message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
            LabButton(if (saved.value?.start == today.plusDays(1)) "Start tomorrow" else "Start today", onClick = { start() }, enabled = !saving && saved.value != null, icon = LabIcons.start)
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        LabCard(title = "What do you want to test?", icon = LabIcons.test) {
            LabChips(What.entries.filter { it != What.CARBS || food }, setOf(what), { it.label }, {
                what = it
                message = null
            })
            when (what) {
                What.CAFFEINE -> LabHint("Take the same amount each time, whatever you're used to. In the weeks without, have none before you lift.")
                What.CARBS -> {
                    OutlinedTextField(
                        value = grams,
                        onValueChange = { typed ->
                            grams = typed.filter { it in '0'..'9' }.take(3)
                            message = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("At least this many grams") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                    )
                    LabHint("In the other weeks you stay under it. Pick an amount you reach on some days and not on others. The app checks your food log.")
                }
                What.BEDTIME -> {
                    LabChips(BEDTIMES, setOf(bedBy), { it.short }, { bedBy = it })
                    LabHint("In the other weeks you go to bed later, as you do now. If you're already in bed by then most nights, pick an earlier time.")
                }
                What.SOMETHING_ELSE -> {
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it.take(MOST_NAME)
                            message = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("What is it?") },
                        placeholder = { Text("20 minute nap") },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        singleLine = true,
                    )
                    LabChoice(listOf(false, true), dayBefore, { if (it) "The day before" else "Before lifting" }, { dayBefore = it })
                    LabHint("Only something that wears off within a day and is safe to start and stop. Never medicine.")
                }
            }
        }
        LabCard(title = "How many weeks?", icon = LabIcons.calendar) {
            LabChoice(LENGTHS, weeks, { "$it" }, { weeks = it })
            saved.value?.let { LabHint(it.expect(weeks)) }
            LabHint(if (weeks < 8) "6 weeks can only say \"maybe\". From 8 on it can say that a difference looks real." else "Half with it and half without, in an order drawn by chance.")
        }
        LabCard(title = "What it measures", icon = LabIcons.strength) {
            LabHint("How strong your lifts are, next to what is usual for you at the time. Train as you always do.")
        }
    }
}

/** Such as "About 16 workouts each way, going by your last 4 weeks." */
private fun Before.expect(weeks: Int): String {
    val each = lastFourWeeks * weeks / 8
    return when {
        lastFourWeeks == 0 -> "It needs at least $LEAST_EACH_SIDE workouts each way."
        each < LEAST_EACH_SIDE -> "About $each workouts each way, going by your last 4 weeks. That's too few: it needs at least $LEAST_EACH_SIDE."
        else -> "About $each workouts each way, going by your last 4 weeks. It needs at least $LEAST_EACH_SIDE."
    }
}
