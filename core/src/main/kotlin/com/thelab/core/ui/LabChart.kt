package com.thelab.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** For the end of a chart that looks ahead, which is never exact to the day. */
private val MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.US)

data class ChartPoint(val day: LocalDate, val value: Double)

/** A day where something else begins, with a short name such as "Cut". */
data class ChartMark(val day: LocalDate, val label: String)

/**
 * Something over time: [dots] for what was measured and [lines] for how it goes. Leave a day out when it has nothing,
 * and start a new line where one shouldn't cross a gap. The end of the last line is marked as where things are now.
 *
 * @param from must be before [today], which is where the chart ends unless [ahead] goes on.
 * @param description what a screen reader says.
 * @param picked the day to mark. Say its numbers in words above the chart.
 * @param onPick called with the day that was touched, which may have nothing on it.
 * @param goal draws a dashed line at this height.
 * @param ahead where things are expected to go, as a dashed line. The chart then ends on its last day.
 * @param marks in order. Each gets a line with its name at the top.
 * @param beside another way that things could go, as a thin line to compare [ahead] with.
 * @param arrival a point of [ahead] to put a dot on, such as where it gets to [goal].
 * @param fits values that always have room, so that the scale holds still while [ahead] is changed by hand.
 */
@Composable
fun LabChart(
    dots: List<ChartPoint>,
    lines: List<List<ChartPoint>>,
    from: LocalDate,
    today: LocalDate,
    description: String,
    picked: LocalDate?,
    onPick: (LocalDate) -> Unit,
    goal: Double? = null,
    ahead: List<ChartPoint> = emptyList(),
    marks: List<ChartMark> = emptyList(),
    beside: List<ChartPoint> = emptyList(),
    arrival: ChartPoint? = null,
    fits: List<Double> = emptyList(),
) {
    val end = maxOf(today, ahead.lastOrNull()?.day ?: today)
    val line = MaterialTheme.colorScheme.primary
    val dot = MaterialTheme.colorScheme.outline
    val grid = MaterialTheme.colorScheme.outlineVariant
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val labels = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val scale = remember(dots, lines, goal, ahead, beside, fits) { ChartScale.around((dots + lines.flatten() + ahead + beside).map { it.value } + listOfNotNull(goal) + fits) }
    val lastIndex = ChronoUnit.DAYS.between(from, end).toInt()
    val pickNow by rememberUpdatedState(onPick)
    // Drawn from left to right the first time, and again for another stretch of time.
    val drawn = key(from) { rememberMoving(1f) }

    // Room for the numbers on the left. Both the drawing and the finger use it, so it is set once here.
    val edge: Float
    val axis: Float
    with(LocalDensity.current) {
        edge = 5.dp.toPx()
        axis = scale.lines.maxOf { measurer.measure("${it.roundToInt()}", labels).size.width } + 8.dp.toPx()
    }
    fun pick(x: Float, width: Int) {
        val index = ((x - axis - edge) / (width - axis - 2 * edge) * lastIndex).roundToInt().coerceIn(0, lastIndex)
        pickNow(from.plusDays(index.toLong()))
    }

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(220.dp)
            .padding(top = 8.dp)
            .semantics { contentDescription = description }
            .pointerInput(from, end, axis) { detectTapGestures { pick(it.x, size.width) } }
            .pointerInput(from, end, axis) {
                detectHorizontalDragGestures { change, _ ->
                    pick(change.position.x, size.width)
                    change.consume()
                }
            },
    ) {
        val textHeight = measurer.measure("0", labels).size.height
        val top = textHeight / 2f
        val bottom = size.height - textHeight - 8.dp.toPx()
        val left = axis + edge
        val right = size.width - edge
        fun x(day: LocalDate) = left + (right - left) * ChronoUnit.DAYS.between(from, day) / lastIndex
        fun y(value: Double) = (bottom - (bottom - top) * (value - scale.low) / (scale.high - scale.low)).toFloat()
        fun place(point: ChartPoint) = Offset(x(point.day), y(point.value))

        for (value in scale.lines) {
            drawLine(grid, Offset(axis, y(value)), Offset(size.width, y(value)), 1.dp.toPx())
            val text = measurer.measure("${value.roundToInt()}", labels)
            drawText(text, topLeft = Offset(axis - 8.dp.toPx() - text.size.width, y(value) - textHeight / 2f))
        }
        val first = measurer.measure(from.text(today), labels)
        drawText(first, topLeft = Offset(axis, size.height - textHeight))
        val last = measurer.measure(if (end > today) end.format(MONTH) else end.text(today), labels)
        drawText(last, topLeft = Offset(size.width - last.size.width, size.height - textHeight))
        if (end > today) {
            drawLine(grid, Offset(x(today), top), Offset(x(today), bottom), 1.dp.toPx())
            val now = measurer.measure("Today", labels)
            val start = x(today) - now.size.width / 2f
            val gap = 8.dp.toPx()
            // Left out when there is no room between the two dates.
            if (start > axis + first.size.width + gap && start + now.size.width + gap < size.width - last.size.width) {
                drawText(now, topLeft = Offset(start, size.height - textHeight))
            }
        }

        for ((i, mark) in marks.withIndex()) {
            val place = x(mark.day)
            drawLine(grid, Offset(place, 0f), Offset(place, bottom), 1.dp.toPx())
            val room = (marks.getOrNull(i + 1)?.let { x(it.day) } ?: size.width) - place - 4.dp.toPx()
            val name = measurer.measure(mark.label, labels)
            if (name.size.width <= room) {
                val corner = Offset(place + 4.dp.toPx(), 0f)
                // Hides the line of the scale that can run behind it.
                drawRect(surface, corner, Size(name.size.width.toFloat(), textHeight.toFloat()))
                drawText(name, topLeft = corner)
            }
        }

        val dashes = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))
        goal?.let {
            drawLine(labels.color, Offset(axis, y(it)), Offset(size.width, y(it)), 1.5.dp.toPx(), pathEffect = dashes)
            // Above the line, or below it at the very top of the chart.
            val above = y(it) - textHeight - 2.dp.toPx()
            val text = measurer.measure("Goal", labels)
            val place = Offset(left, if (above >= 0) above else y(it) + 2.dp.toPx())
            // Hides the line of the scale that can run behind it.
            drawRect(surface, place, Size(text.size.width.toFloat(), textHeight.toFloat()))
            drawText(text, topLeft = place)
        }

        picked?.let { drawLine(dot, Offset(x(it), top), Offset(x(it), bottom), 1.dp.toPx()) }

        val radius = when {
            lastIndex <= 31 -> 4.dp
            lastIndex <= 100 -> 2.5.dp
            else -> 1.5.dp
        }.toPx()
        fun path(lines: List<List<ChartPoint>>) = Path().apply {
            for (points in lines) points.map(::place).forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) }
        }
        // Only cuts off what isn't drawn yet: the last dot reaches past the edges of the chart.
        clipRect(left = -size.width, top = -size.height, right = edge + size.width * drawn.value, bottom = 2 * size.height) {
            for (point in dots) drawCircle(dot, radius, place(point))
            drawPath(path(lines), line, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (beside.isNotEmpty()) drawPath(path(listOf(beside)), dot, style = Stroke(1.5.dp.toPx()))
            drawPath(path(listOf(ahead)), line, style = Stroke(2.dp.toPx(), pathEffect = dashes))
            arrival?.let { drawCircle(line, 6.dp.toPx(), place(it)) }
            // Also the only sign of the line on its first day, when there is nothing to draw it to.
            lines.lastOrNull()?.lastOrNull()?.let {
                drawCircle(surface, 6.dp.toPx(), place(it))
                drawCircle(line, 4.dp.toPx(), place(it))
            }
        }
    }
}

/** The numbers along the side of a chart: round ones, with a line at each. */
internal class ChartScale(val low: Double, val high: Double, step: Double) {
    val lines = generateSequence(low) { it + step }.takeWhile { it <= high + step / 2 }.toList()

    companion object {
        /** Never zooms in so far that an ordinary day to day change looks dramatic. */
        fun around(values: List<Double>): ChartScale {
            if (values.isEmpty()) return ChartScale(0.0, 1.0, 1.0)
            val step = STEPS.first { floor(values.min() / it) * it + 5 * it >= values.max() }
            val low = floor(values.min() / step) * step
            return ChartScale(low, maxOf(ceil(values.max() / step) * step, low + 2 * step), step)
        }

        /** 1, 2, 5, 10, 20, 50 and so on. */
        private val STEPS = generateSequence(1.0) { it * 10 }.flatMap { sequenceOf(it, it * 2, it * 5) }
    }
}
