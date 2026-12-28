package com.thelab.food.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.DayStatus
import com.thelab.core.data.FoodDay
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PastChange
import com.thelab.core.data.TargetCheck
import com.thelab.core.data.checkTargets
import com.thelab.core.data.preferences
import com.thelab.core.data.updatedByItself
import com.thelab.core.isShown
import com.thelab.core.ui.LabBar
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabRing
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.LabUnreadable
import com.thelab.food.AddFood
import com.thelab.food.FinishDay
import com.thelab.food.FoodHome
import com.thelab.food.R
import com.thelab.food.log.DayTotals
import com.thelab.food.log.Watched
import com.thelab.food.log.rememberNow
import com.thelab.food.log.watch
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.targets.TargetsHome
import com.thelab.food.targets.explained
import com.thelab.food.targets.shiftText
import java.time.LocalDate

/** The weekly update, as far as the Today screen shows it: waiting for a yes, or just applied by itself. */
private data class WeekUpdate(val waits: TargetCheck.Waits?, val done: PastChange?)

/** What [FoodTodayCards] reads. */
@Composable
private fun rememberTodaysFood(today: LocalDate): Watched<Pair<DayFood, WeekUpdate?>> =
    watch("today-$today", {
        // Trouble with the estimates must not hide what was eaten.
        dayFood(today) to runCatching {
            val weekStartsOn = preferences().weekStartsOn
            WeekUpdate(
                waits = (checkTargets(today, weekStartsOn) as? TargetCheck.Update)?.waits,
                // For two days. After that it is on the Targets page.
                done = updatedByItself(today, weekStartsOn)?.takeIf { it.data.day >= today.minusDays(1) },
            )
        }.getOrNull()
    })

/** What is left to eat today, and the weekly target update when there is one. */
@Composable
internal fun FoodTodayCards(navigator: Navigator) {
    val targetsShown = isShown(TARGETS_PART)
    val today = rememberNow().toLocalDate()
    val (shown, failed) = rememberTodaysFood(today)
    LabCard(title = "Food", icon = R.drawable.ic_food, onClick = { navigator.open(FoodHome) }, wide = true) {
        if (failed) LabUnreadable()
        when {
            shown != null -> WhatsLeft(if (targetsShown) shown.first else shown.first.copy(targets = null))
            // Keeps the space while loading, so that the cards below don't move away from under a tap.
            !failed -> Column(Modifier.alpha(0f).clearAndSetSemantics {}, Arrangement.spacedBy(4.dp)) { WhatsLeft(loading(today)) }
        }
        if (targetsShown && shown != null && shown.first.targets == null) LabHint("Choose a phase in the Food tab to see what's left each day.")
        // The food log goes underneath, because that is where a new entry shows up and can be undone.
        fun openOnLog(screen: NavKey) {
            navigator.open(FoodHome)
            navigator.openFresh(screen)
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            LabSecondaryButton("Add food", { openOnLog(AddFood.now()) }, Modifier.weight(1f), icon = LabIcons.add)
            if (shown != null && canFinish(shown.first)) LabSecondaryButton("Finish my day", { openOnLog(FinishDay.now()) }, Modifier.weight(1f), icon = LabIcons.dinner)
        }
    }
    shown?.second?.let { UpdateCards(it, navigator) }
}

/** Only the weekly target update. It must not go unseen because the owner took the card above off Today. */
@Composable
internal fun FoodNews(navigator: Navigator) {
    rememberTodaysFood(rememberNow().toLocalDate()).value?.second?.let { UpdateCards(it, navigator) }
}

@Composable
private fun UpdateCards(update: WeekUpdate, navigator: Navigator) {
    if (!isShown(TARGETS_PART)) return
    if (update.done != null) {
        LabCard(title = "Your targets were updated", icon = LabIcons.target, onClick = { navigator.open(TargetsHome) }) {
            Text(update.done.data.title, style = MaterialTheme.typography.bodyLarge)
            LabHint(update.done.data.why)
            LabHint("Tap to see them, or to undo it.")
        }
    }
    if (update.waits != null) {
        val asks = update.waits == TargetCheck.Waits.LOW_DAYS
        LabCard(title = if (asks) "A question about last week" else "This week's update is ready", icon = if (asks) LabIcons.question else LabIcons.target, onClick = { navigator.open(TargetsHome) }) {
            LabHint(if (asks) "Some of it looks low. Say whether you logged everything, so that your new calories are right." else "See the new daily targets, and decide whether to use them.")
        }
    }
}

private fun loading(day: LocalDate) = DayFood(FoodDay(day, DayStatus.MISSING, 0, Nutrients.UNKNOWN, emptyMap()), Nutrients(0, 0, 0, 0, 0))

@Composable
private fun WhatsLeft(day: DayFood) {
    val lines = day.left()
    if (lines.all { it.target == null }) return DayTotals(day.food, null)
    day.type?.let { LabHint(it.explained(isToday = true)) }
    shiftText(day.shiftCal)?.let { LabHint(it) }
    if (day.food.status == DayStatus.MISSING) LabHint("Nothing logged yet.")
    if (day.food.status == DayStatus.FASTED) LabHint("Fasted")
    val macros = LabTheme.macros
    val calories = lines.first()
    val others: @Composable () -> Unit = {
        lines.drop(1).zip(listOf(macros.protein, macros.carbs, macros.fat)).forEach { (line, color) -> Line(line, color) }
    }
    if (calories.left == null) {
        Line(calories, macros.calories)
        others()
    } else {
        // Decided by the room there is and never by the numbers, so that nothing moves once they have loaded.
        BoxWithConstraints {
            if (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.1f) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Ring(calories, macros.calories, Modifier.fillMaxWidth().wrapContentWidth())
                    others()
                }
            } else {
                Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    Ring(calories, macros.calories)
                    Column(Modifier.weight(1f)) { others() }
                }
            }
        }
    }
    calories.eatenText?.let { LabHint(it) }
    if (lines.any { it.isLeast }) {
        LabHint(if (day.food.status == DayStatus.PARTIAL) "Not everything was logged today." else "Some food has numbers missing, so you may have eaten more.")
    }
}

/** Read out as one sentence, such as "850 kcal left". */
@Composable
private fun Ring(line: Left, color: Color, modifier: Modifier = Modifier) {
    LabRing(line.share, modifier.clearAndSetSemantics { text = AnnotatedString(line.text.replaceFirstChar(Char::uppercase)) }, color) {
        val style = MaterialTheme.typography.displaySmall
        Text(line.short, style = style, autoSize = TextAutoSize.StepBased(16.sp, style.fontSize), maxLines = 1)
        Text(
            line.meaning, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            autoSize = TextAutoSize.StepBased(10.sp, MaterialTheme.typography.bodyMedium.fontSize), maxLines = 1,
        )
    }
}

@Composable
private fun Line(line: Left, color: Color) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(line.label, style = MaterialTheme.typography.bodyLarge)
            // Shrinks a little for longer words, such as "up to 182.3 g left".
            val style = MaterialTheme.typography.titleMedium.copy(textAlign = TextAlign.End)
            Text(line.text, Modifier.weight(1f), style = style, autoSize = TextAutoSize.StepBased(12.sp, style.fontSize), maxLines = 1)
        }
        if (line.left != null) LabBar(line.share, color)
    }
}
