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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

data class ChartPoint(val day: LocalDate, val value: Double)

/**
 * Something over time: [dots] for what was measured and [lines] for how it goes. Leave a day out when it has nothing,
 * and start a new line where one shouldn't cross a gap. The end of the last line is marked as where things are now.
 *
 * @param from must be before [today], which is where the chart ends.
 * @param description what a screen reader says.
 * @param picked the day to mark. Say its numbers in words above the chart.
 * @param onPick called with the day that was touched, which may have nothing on it.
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
) {
    val line = MaterialTheme.colorScheme.primary
    val dot = MaterialTheme.colorScheme.outline
    val grid = MaterialTheme.colorScheme.outlineVariant
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val labels = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val scale = remember(dots, lines) { ChartScale.around((dots + lines.flatten()).map { it.value }) }
    val lastIndex = ChronoUnit.DAYS.between(from, today).toInt()
    val pickNow by rememberUpdatedState(onPick)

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
            .pointerInput(from, today, axis) { detectTapGestures { pick(it.x, size.width) } }
            .pointerInput(from, today, axis) {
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
        drawText(measurer.measure(from.text(today), labels), topLeft = Offset(axis, size.height - textHeight))
        val end = measurer.measure("Today", labels)
        drawText(end, topLeft = Offset(size.width - end.size.width, size.height - textHeight))

        picked?.let { drawLine(dot, Offset(x(it), top), Offset(x(it), bottom), 1.dp.toPx()) }

        val radius = when {
            lastIndex <= 31 -> 4.dp
            lastIndex <= 100 -> 2.5.dp
            else -> 1.5.dp
        }.toPx()
        for (point in dots) drawCircle(dot, radius, place(point))

        val path = Path()
        for (points in lines) points.map(::place).forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
        drawPath(path, line, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        // Also the only sign of the line on its first day, when there is nothing to draw it to.
        lines.lastOrNull()?.lastOrNull()?.let {
            drawCircle(surface, 6.dp.toPx(), place(it))
            drawCircle(line, 4.dp.toPx(), place(it))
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
