package com.thelab.food.targets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.BigDayPlan
import com.thelab.core.data.LEAST_CAL
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Reader
import com.thelab.core.data.ShiftedWeek
import com.thelab.core.data.dropBigDay
import com.thelab.core.data.saveShifts
import com.thelab.core.data.shiftedWeek
import com.thelab.core.data.shown
import com.thelab.core.data.withBigDay
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/* Eating a little less on some days of a week, to make room for more on one of them. */

private const val TITLE = "Save for a big day"

/** This week and the next, which is as far ahead as a big day can be planned. */
internal fun Reader.bigDayWeeks(today: LocalDate) = listOf(shiftedWeek(today, today), shiftedWeek(today.plusWeeks(1), today))

/** On the Targets page: what is planned, and the way to plan it. */
@Composable
internal fun BigDayCard(weeks: List<ShiftedWeek>, today: LocalDate, navigator: Navigator) {
    val planned = weeks.filter { it.isPlanned }
    LabCard(title = TITLE, icon = LabIcons.savings) {
        if (planned.isEmpty()) LabHint("Eat a little less on some days to make room for a dinner out. The week's total stays the same.")
        for (week in planned) {
            val big = week.bigDay
            if (big != null) Text("${big.day.inWeek()}: ${kcal(big.energyCal ?: 0)}", style = MaterialTheme.typography.titleLarge)
            week.open.filter { it.shiftCal < 0 }.groupBy { it.shiftCal }.forEach { (shift, days) ->
                LabHint("${kcal(-shift)} less on ${days.joinToString(", ") { if (it.day == today) "today" else it.day.inWeek() }}")
            }
        }
        LabSecondaryButton(
            if (planned.isEmpty()) "Plan a big day" else "Change it",
            { navigator.open(PlanBigDay(planned.firstOrNull()?.bigDay?.day?.takeIf { it >= today }?.toString())) },
            Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
internal fun BigDayScreen(screen: PlanBigDay, navigator: Navigator) {
    val today = rememberToday()
    val saved = rememberSaved(today) { bigDayWeeks(today) }
    val weeks = saved.value
    if (weeks == null || weeks.first().open.first().usualCal == null) {
        LabScreen(TITLE, onBack = navigator::back) {
            if (saved.unreadable) LabUnreadable() else if (weeks != null) LabHint("Choose a phase first, to get daily targets.")
        }
        return
    }
    val wanted = screen.day?.let(LocalDate::parse)
    // The last day of a week has nothing left to save on, so then the next week comes first.
    var isNext by rememberSaveable { mutableStateOf(wanted?.let { it > weeks.first().days.last().day } ?: (weeks.first().open.size == 1 && !weeks.first().isPlanned)) }
    val week = weeks[if (isNext) 1 else 0]
    key(isNext) { BigDayForm(week, wanted, navigator) { LabChoice(listOf(false, true), isNext, { if (it) "Next week" else "This week" }, { isNext = it }) } }
}

@Composable
private fun BigDayForm(week: ShiftedWeek, wanted: LocalDate?, navigator: Navigator, chooseWeek: @Composable () -> Unit) {
    val open = week.open.map { it.day }
    val before = week.bigDay?.takeIf { it.day in open }
    // Kept as text, which Android can save. A day that is over by now falls back to one that isn't.
    var bigText by rememberSaveable { mutableStateOf((wanted?.takeIf { it in open } ?: before?.day ?: week.usualBigDay()).toString()) }
    val big = LocalDate.parse(bigText).takeIf { it in open } ?: week.usualBigDay()
    var fromText by rememberSaveable { mutableStateOf(ArrayList(week.payersFor(big).map { it.toString() })) }
    val from = open.filter { it != big && it.toString() in fromText }.toSet()
    val extra = rememberNumberEntry(Nutrient.ENERGY.shown(before?.takeIf { it.day == big }?.shiftCal ?: week.usualExtra(from)), maxDecimals = 0, maxDigits = 4)
    var tried by rememberSaveable { mutableStateOf(false) }
    val save = rememberSave()

    val extraCal = extra.value?.toLong()?.times(1000)?.takeIf { it > 0 }
    val plan = extraCal?.let { week.withBigDay(big, it, from) }
    val problem = when (plan) {
        is BigDayPlan.Fits -> null
        null -> "Type how much more than usual you want to eat that day."
        BigDayPlan.NoDays -> if (open.size == 1) "This week has no other day left to save on. Next week does." else "Pick at least one day to eat less on."
        is BigDayPlan.AlreadySaved -> "You've already saved ${kcal(plan.savedCal)} this week, so the big day needs at least that much extra."
        is BigDayPlan.TooLittleLeft ->
            "${plan.day.inWeek()} would go down to ${kcal(maxOf(0, plan.energyCal))}. The app doesn't go below ${kcal(LEAST_CAL)}. Pick more days, or save less."
    }

    LabScreen(
        title = TITLE,
        onBack = navigator::back,
        bottom = {
            (problem?.takeIf { tried || plan != null } ?: save.message)?.let { Message(it) }
            LabNumberPad(
                entry = extra,
                action = "Save",
                onAction = {
                    tried = true
                    if (problem == null && extraCal != null) save(onDone = navigator::back) {
                        // Worked out again from what is saved now, in case midnight has passed since the screen opened.
                        saveShifts((shiftedWeek(big, LocalDate.now()).withBigDay(big, extraCal, from) as BigDayPlan.Fits).week)
                    }
                },
                step = BigDecimal(50),
            )
        },
    ) {
        chooseWeek()
        Heading("Which day is the big one?")
        LabChips(open, listOf(big), { it.inWeek() }, { day ->
            bigText = day.toString()
            fromText = ArrayList(week.payersFor(day).map { it.toString() })
        })
        LabNumberField("More than usual that day", extra, true, { extra.select() }, unit = "kcal")
        if (open.size > 1) {
            Heading("Eat less on")
            LabChips(open - big, from, { it.inWeek() }, { day ->
                fromText = ArrayList((if (day in from) from - day else from + day).map { it.toString() })
            })
        }
        if (week.savedCal > 0) LabHint("Days that are over already saved ${kcal(week.savedCal)}, which counts.")
        if (week.savedCal < 0) LabHint("This week already had ${kcal(-week.savedCal)} more than usual. The days you pick make up for that too.")
        if (plan is BigDayPlan.Fits) WeekCard(plan.week)
        LabHint("Protein stays the same. Carbs change first, then fat. Past days keep the targets they had.")
        if (week.days.any { it.type != null }) LabHint("Training and rest days keep their own targets, and this is added to them.")
        if (week.isPlanned) {
            LabSecondaryButton("Go back to your usual targets", { save(onDone = navigator::back) { dropBigDay(shiftedWeek(week.days.first().day, LocalDate.now())) } }, enabled = !save.busy)
            if (week.savedCal != 0L) LabHint("The week then ends ${kcal(abs(week.savedCal))} ${if (week.savedCal > 0) "under" else "over"} its usual total, because past days stay as they were.")
        }
    }
}

/** Every day of the week with its new target. */
@Composable
private fun WeekCard(week: ShiftedWeek) = LabCard(title = "Your week", icon = LabIcons.season) {
    for (day in week.days) {
        val energy = day.energyCal ?: continue
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
            val style = if (day.shiftCal > 0) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge
            Text(day.day.inWeek(), Modifier.weight(1f).alignByBaseline(), style = style)
            if (day.shiftCal != 0L) LabHint("${if (day.shiftCal > 0) "+" else "−"}${"%,d".format(Locale.US, abs(day.shiftCal) / 1000)}", Modifier.alignByBaseline())
            Text(kcal(energy), Modifier.alignByBaseline(), style = style)
        }
    }
    val total = week.totalCal { it.energyCal } ?: return@LabCard
    val change = total - week.totalCal { it.usualCal }!!
    Text("Weekly total ${kcal(total)}", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
    LabHint(if (change == 0L) "No change" else "${kcal(abs(change))} ${if (change > 0) "more" else "less"} than usual")
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)

private fun ShiftedWeek.usualBigDay(): LocalDate = open.map { it.day }.let { days -> days.firstOrNull { it.dayOfWeek == DayOfWeek.SATURDAY } ?: days.last() }

/** The days that save for [big]: those planned now, else every day before it, else those after it. */
private fun ShiftedWeek.payersFor(big: LocalDate): List<LocalDate> {
    if (big == bigDay?.day) open.filter { it.shiftCal < 0 }.map { it.day }.ifEmpty { null }?.let { return it }
    val others = open.map { it.day } - big
    return others.filter { it < big }.ifEmpty { others }
}

/** 150 kcal from each day, or less when the targets are low. */
private fun ShiftedWeek.usualExtra(from: Set<LocalDate>): Long {
    val each = open.filter { it.day in from }.minOfOrNull { ((it.usualCal ?: 0) - LEAST_CAL) / 50_000 * 50_000 }?.coerceIn(50_000, 150_000) ?: return 500_000
    return maxOf(each * from.size + savedCal, each)
}

/** Such as "Sat 5". */
private fun LocalDate.inWeek(): String = format(DateTimeFormatter.ofPattern("EEE d", Locale.US))
