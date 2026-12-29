package com.thelab.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.Voice
import com.thelab.core.data.HabitWeek
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Reader
import com.thelab.core.data.WeekFood
import com.thelab.core.data.WeekLifting
import com.thelab.core.data.WeekReview
import com.thelab.core.data.WeekWeight
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.weekReview
import com.thelab.core.isShown
import com.thelab.core.ui.AskClaudeButton
import com.thelab.core.ui.BuildWithClaudeButton
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabProgress
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberNotificationPermission
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.food.FoodFeature
import com.thelab.food.targets.LowDaysCard
import com.thelab.food.targets.text
import com.thelab.habits.HabitsFeature
import com.thelab.weight.WeightFeature
import com.thelab.workouts.WorkoutsFeature
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** A week of food, weight, lifting and habits on one page. [withClaude] opens it with the request to Claude ready to share. */
@Serializable
data class WeeklyReview(val withClaude: Boolean = false) : NavKey

/** It covers every tab and belongs to none, so Settings lists it by itself. */
val WEEKLY_REVIEW_PART = FeaturePart("review.weekly", "Weekly review", "Your week of food, weight, lifting and habits on one page")

/** @property words what stood out, only for a week that was just over. */
private class Loaded(val weeksAgo: Long, val review: WeekReview, val checkIn: CheckIn, val words: String? = null)

/** The week that is worth looking back on: the last full one, or this one when nothing was logged before it. */
private fun Reader.newestReview(today: LocalDate, app: Context, visibility: FeatureVisibility): Loaded {
    val last = weekReview(today, 1)
    val (weeksAgo, review) = if (last.isEmpty) 0L to weekReview(today, 0) else 1L to last
    val checkIn = checkIn(review, LocalDateTime.of(today, LocalTime.now()).atZone(ZoneId.systemDefault()).toOffsetDateTime(), app, visibility)
    val words = if (weeksAgo == 1L) weekWords(review, checkIn, Shown(visibility)).inVoice(Voice.of(app), review.turn()) else null
    return Loaded(weeksAgo, review, checkIn, words)
}

/** Any other week only looks back. What to do next is on the newest one, but a low day can still be answered. */
private fun Reader.olderReview(weeksAgo: Long, today: LocalDate, visibility: FeatureVisibility): Loaded {
    val review = weekReview(today, weeksAgo)
    return Loaded(weeksAgo, review, CheckIn(lowDays(review, today, visibility), emptyList(), isAsked = false))
}

/** On Today, below the cards of the tabs. */
@Composable
fun WeeklyReviewCard(navigator: Navigator) {
    if (!isShown(WEEKLY_REVIEW_PART)) return
    val today = rememberToday()
    val app = LocalContext.current.applicationContext
    val visibility = LocalFeatureVisibility.current
    val saved = rememberSaved(today, visibility.isShown(WEEK_TIPS_PART.id)) { newestReview(today, app, visibility) }
    LabCard(title = "Weekly review", icon = R.drawable.ic_review, onClick = { navigator.open(WeeklyReview()) }) {
        if (saved.unreadable) LabUnreadable()
        val loaded = saved.value ?: return@LabCard
        Text(loaded.review.title(loaded.weeksAgo, today))
        loaded.checkIn.summary()?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
        LabHint(loaded.review.highlights(Shown(LocalFeatureVisibility.current)).ifEmpty { "Nothing to look back on yet." })
    }
}

@Composable
internal fun WeeklyReviewScreen(key: WeeklyReview, navigator: Navigator) {
    val today = rememberToday()
    // Null until the owner picks another week.
    var chosen by rememberSaveable { mutableStateOf<Long?>(null) }
    val app = LocalContext.current.applicationContext
    val visibility = LocalFeatureVisibility.current
    val saved = rememberSaved(today, chosen) {
        val newest = newestReview(today, app, visibility)
        chosen?.takeIf { it != newest.weeksAgo }?.let { olderReview(it, today, visibility) } ?: newest
    }
    val loaded = saved.value
    val shown = Shown(visibility)
    LaunchedEffect(loaded) { if (loaded?.weeksAgo == 1L) WeekReady.seen(app, loaded.review) }
    LabScreen(
        title = "Weekly review",
        onBack = navigator::back,
        actions = { AskClaudeButton(loaded?.let { askAbout(it.review, today, shown, it.checkIn) }) },
        bottom = {
            // What was picked last, so that two quick taps go two weeks even while the first is still loading.
            val weeksAgo = chosen ?: loaded?.weeksAgo ?: 0
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LabSecondaryButton("Week before", { chosen = weeksAgo + 1 }, Modifier.weight(1f), enabled = loaded != null)
                LabSecondaryButton("Week after", { chosen = weeksAgo - 1 }, Modifier.weight(1f), enabled = weeksAgo > 0)
            }
        },
    ) {
        if (saved.unreadable) LabUnreadable()
        val review = loaded?.review ?: return@LabScreen
        Text(review.title(loaded.weeksAgo, today), style = MaterialTheme.typography.titleLarge)
        loaded.words?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
        // Answers and what was just changed belong to the week they were given in.
        key(review.from) {
            LowDaysCard(loaded.checkIn.lowDays, today, navigator)
            WeekAheadCard(loaded.checkIn, review, navigator)
        }
        // Only for the week it was asked for, not again for every other week that is looked at.
        BuildWithClaudeButton("Review with Claude", askForCoaching(review, today, shown, loaded.checkIn), startOpen = key.withClaude && chosen == null)
        if (shown.food) LabHued(FoodFeature.hue) { FoodCard(review.food, shown, onClick = { navigator.open(FoodFeature.home) }) }
        if (shown.weight) LabHued(WeightFeature.hue) { WeightCard(review.weight, review.unit, today, shown, onClick = { navigator.open(WeightFeature.home) }) }
        if (shown.workouts) LabHued(WorkoutsFeature.hue) { LiftingCard(review.lifting, review.setGoals(shown), shown, onClick = { navigator.open(WorkoutsFeature.home) }) }
        if (shown.habits) LabHued(HabitsFeature.hue) { HabitsCard(review.habits, shown, onClick = { navigator.open(HabitsFeature.home) }) }
        RecapListCard(navigator)
        WeekReadyBlockedCard()
    }
}

/** While Android keeps the notification from showing. */
@Composable
private fun WeekReadyBlockedCard() {
    if (!isShown(WEEK_READY_PART)) return
    val permission = rememberNotificationPermission()
    if (permission.allowed) return
    LabCard(title = "Know when your week is ready", icon = LabIcons.reminder) {
        LabHint("The app can tell you on the first morning of each week. Android doesn't let The Lab show notifications yet.")
        TextButton(onClick = permission.ask) { Text("Allow notifications") }
    }
}

@Composable
private fun FoodCard(food: WeekFood, shown: Shown, onClick: () -> Unit) = LabCard(title = "Food", icon = FoodFeature.icon, onClick = onClick, wide = true) {
    LabHint(food.basis())
    val macros = LabTheme.macros
    for (average in food.averages(shown.targets)) {
        val color = when (average.nutrient) {
            Nutrient.PROTEIN -> macros.protein
            Nutrient.CARBS -> macros.carbs
            Nutrient.FAT -> macros.fat
            else -> macros.calories
        }
        LabProgress(average.label, average.amount, average.target, average.unit, average.decimals, color = color)
    }
    if (shown.targets) food.burned?.let { Line("Calories burned", it.text(), "An estimate from the weeks up to then") }
    food.notes(shown.targets).forEach { LabHint(it) }
}

@Composable
private fun WeightCard(weight: WeekWeight, unit: WeightUnit, today: LocalDate, shown: Shown, onClick: () -> Unit) = LabCard(title = "Weight", icon = WeightFeature.icon, onClick = onClick, wide = true) {
    weight.facts(unit, today).forEach { Line(it.label, it.value) }
    if (shown.targets) weight.plan(unit)?.let { LabHint(it) }
}

@Composable
private fun LiftingCard(lifting: WeekLifting, setGoals: String?, shown: Shown, onClick: () -> Unit) = LabCard(title = "Lifting", icon = WorkoutsFeature.icon, onClick = onClick, wide = true) {
    lifting.facts(shown.estimatedMax).forEach { Line(it.label, it.value) }
    if (shown.weeklySets) lifting.perMuscle()?.let { LabHint(it) }
    if (setGoals != null) LabHint(setGoals)
}

@Composable
private fun HabitsCard(habits: List<HabitWeek>, shown: Shown, onClick: () -> Unit) = LabCard(title = "Habits", icon = HabitsFeature.icon, onClick = onClick, wide = true) {
    if (habits.isEmpty()) LabHint("No habits in this week.")
    for (week in habits) {
        val fact = week.fact()
        Line(fact.label, fact.value, week.note(shown.strength))
        if (week.planned > 0) LabBar(week.done.toFloat() / week.planned)
    }
}

/** A label with its number at the end of the line, and an optional [hint] below. */
@Composable
private fun Line(label: String, value: String, hint: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) LabHint(hint)
        }
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}
