package com.thelab.habits

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thelab.core.data.DayCalendar
import com.thelab.core.data.DayMark
import com.thelab.core.data.WeekStart
import com.thelab.core.data.daysThrough
import com.thelab.core.data.weekStart
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabTurn
import com.thelab.core.ui.changing
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** What a tap on a day does. */
internal sealed interface DayTap {
    class Tick(val onChange: (Boolean) -> Unit) : DayTap
    class Open(val onOpen: () -> Unit) : DayTap
}

/** Says for screen readers what a day was, and what a tap on it does, if anything. */
internal class DayOnCalendar(val state: String, val tap: DayTap?)

/**
 * The streaks above a calendar of one month, or of a year at a glance.
 *
 * @param everyDay it belongs to every day, so the days without it are worth counting too.
 * @param partHint explains a faded day, while there is one in view.
 */
@Composable
internal fun CalendarCard(title: String, calendar: DayCalendar, weekStartsOn: WeekStart, hint: String, partHint: String, everyDay: Boolean, on: (LocalDate) -> DayOnCalendar) {
    val now = YearMonth.from(calendar.today)
    // Saved as text, and null for this month, so that a page left open overnight moves on to a new one.
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var byYear by rememberSaveable { mutableStateOf(false) }
    val month = chosen?.let(YearMonth::parse) ?: now
    fun show(other: YearMonth) {
        chosen = minOf(other, now).takeIf { it != now }?.toString()
    }
    LabCard(title, icon = LabIcons.calendar) {
        Streaks(calendar)
        LabChoice(listOf(false, true), byYear, { if (it) "Year" else "Month" }, { byYear = it }, Modifier.padding(vertical = 8.dp))
        val from = if (byYear) month.atDay(1).withDayOfYear(1) else month.atDay(1)
        val to = if (byYear) from.plusYears(1).minusDays(1) else month.atEndOfMonth()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LabIconButton(R.drawable.ic_earlier, if (byYear) "Year before" else "Month before") { show(if (byYear) month.minusYears(1) else month.minusMonths(1)) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (byYear) "${month.year}" else month.name(), style = MaterialTheme.typography.titleLarge)
                LabHint(calendar.countText(from, to, everyDay))
            }
            if (to < calendar.today) LabIconButton(R.drawable.ic_later, if (byYear) "Year after" else "Month after") { show(if (byYear) month.plusYears(1) else month.plusMonths(1)) }
            else Spacer(Modifier.size(48.dp))
        }
        if (byYear) {
            LabTurn(month.year) { year ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    YearGrid(year, calendar, weekStartsOn) {
                        show(it)
                        byYear = false
                    }
                }
            }
            LabHint("Tap a month to open it.", Modifier.padding(top = 4.dp))
        } else {
            LabTurn(month) { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { MonthGrid(it, calendar, weekStartsOn, on) } }
            LabHint(hint, Modifier.padding(top = 4.dp))
        }
        val inView = calendar.marks.filterKeys { it in from..to }.values
        if (DayMark.PART in inView) LabHint(partHint)
        if (DayMark.MISSED in inView && !byYear) LabHint("An empty box is a planned day that was missed.")
    }
}

@Composable
private fun Streaks(calendar: DayCalendar) {
    val streak = calendar.streak
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        for ((label, value) in listOf("Streak" to streak.text(streak.current), "Longest" to streak.text(streak.longest), "In all" to days(calendar.total))) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                LabHint(label)
                Text(value, style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}

/** One month in whole weeks. This month also has the last seven days, so that yesterday is always in reach. */
@Composable
private fun MonthGrid(month: YearMonth, calendar: DayCalendar, weekStartsOn: WeekStart, on: (LocalDate) -> DayOnCalendar) {
    val today = calendar.today
    val isNow = month == YearMonth.from(today)
    val first = (if (isNow) minOf(month.atDay(1), today.minusDays(6)) else month.atDay(1)).weekStart(weekStartsOn)
    Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
        for (day in first.daysThrough(first.plusDays(6))) {
            Box(Modifier.weight(1f), Alignment.Center) { LabHint(day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.US)) }
        }
    }
    for (week in generateSequence(first) { it.plusWeeks(1) }.takeWhile { it <= month.atEndOfMonth() }) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
            for (day in week.daysThrough(week.plusDays(6))) {
                // Days of the next month only show up in their own.
                if (day > month.atEndOfMonth()) Spacer(Modifier.weight(1f))
                else DayCell(day, showMonth = day == first || day.dayOfMonth == 1, calendar.marks[day], today, on(day), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DayCell(day: LocalDate, showMonth: Boolean, mark: DayMark?, today: LocalDate, on: DayOnCalendar, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val isAhead = day > today
    val done = mark == DayMark.DONE
    val tap = on.tap.takeUnless { isAhead }
    Box(
        modifier = modifier
            .height(48.dp)
            .then(
                when (tap) {
                    is DayTap.Tick -> Modifier.toggleable(value = done, role = Role.Checkbox, onValueChange = tap.onChange)
                    is DayTap.Open -> Modifier.clickable(role = Role.Button, onClick = tap.onOpen)
                    null -> Modifier
                },
            )
            .then(
                if (isAhead) Modifier.clearAndSetSemantics {}
                else Modifier.semantics(mergeDescendants = true) {
                    contentDescription = if (day == today) "Today" else day.text(today)
                    stateDescription = on.state
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().height(40.dp),
            shape = MaterialTheme.shapes.small,
            color = changing(mark.color() ?: colors.primary.copy(alpha = 0f)),
            contentColor = when {
                done -> colors.onPrimary
                mark == DayMark.PART -> colors.onSecondaryContainer
                isAhead -> colors.outline
                else -> colors.onSurface
            },
            border = if (mark == DayMark.MISSED) BorderStroke(2.dp, colors.outlineVariant) else null,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    // The month shows where it changes, because the numbers start over there.
                    text = if (showMonth) "${day.month.getDisplayName(TextStyle.SHORT, Locale.US)} ${day.dayOfMonth}" else "${day.dayOfMonth}",
                    modifier = Modifier.clearAndSetSemantics {},
                    style = if (day == today) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                    // Shrinks a month to fit at large text sizes.
                    autoSize = TextAutoSize.StepBased(8.sp, MaterialTheme.typography.bodyMedium.fontSize),
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun YearGrid(year: Int, calendar: DayCalendar, weekStartsOn: WeekStart, onOpen: (YearMonth) -> Unit) {
    val now = YearMonth.from(calendar.today)
    for (row in (1..12).map { YearMonth.of(year, it) }.chunked(3)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (month in row) {
                val done = calendar.done(month.atDay(1), month.atEndOfMonth())
                val name = month.month.getDisplayName(TextStyle.SHORT, Locale.US)
                Column(
                    Modifier.weight(1f)
                        .then(
                            if (month > now) Modifier.clearAndSetSemantics {}
                            else Modifier.clickable(role = Role.Button) { onOpen(month) }.semantics(mergeDescendants = true) { stateDescription = days(done) },
                        )
                        .padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        LabHint(name, Modifier.weight(1f))
                        if (month <= now && calendar.since?.let { YearMonth.from(it) <= month } == true) Text("$done", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleSmall)
                    }
                    val first = month.atDay(1).weekStart(weekStartsOn)
                    Squares(first, weeks = 6, calendar) { it in month.atDay(1)..month.atEndOfMonth() }
                }
            }
        }
    }
}

/** The [weeks] weeks from [first] on as small squares. Screen readers skip it, so say the same in words next to it. */
@Composable
internal fun Squares(first: LocalDate, weeks: Int, calendar: DayCalendar, shows: (LocalDate) -> Boolean) {
    val solid = DayMark.DONE.color()!!
    val faded = DayMark.PART.color()!!
    val edge = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().aspectRatio(7f / weeks).clearAndSetSemantics {}) {
        val gap = 2.dp.toPx()
        val thin = 1.dp.toPx()
        val step = (size.width + gap) / 7
        val side = step - gap
        for ((n, day) in first.daysThrough(first.plusDays(7L * weeks - 1)).withIndex()) {
            if (!shows(day)) continue
            val at = Offset(n % 7 * step, n / 7 * step)
            when (calendar.marks[day]) {
                DayMark.DONE -> drawRect(solid, at, Size(side, side))
                DayMark.PART -> drawRect(faded, at, Size(side, side))
                // Too small for a missed day to look different from a blank one.
                else -> if (day <= calendar.today) drawRect(edge, at + Offset(thin / 2, thin / 2), Size(side - thin, side - thin), style = Stroke(thin))
                else drawRect(edge, at + Offset(side / 2 - thin, side / 2 - thin), Size(2 * thin, 2 * thin))
            }
        }
    }
}

@Composable
private fun DayMark?.color(): Color? = when (this) {
    DayMark.DONE -> MaterialTheme.colorScheme.primary
    DayMark.PART -> MaterialTheme.colorScheme.outlineVariant
    else -> null
}

internal fun YearMonth.name(): String = format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US))
