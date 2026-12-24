package com.thelab.weight

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.thelab.core.data.WeightDay
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.shown
import com.thelab.core.ui.LabHint
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Weigh-ins as dots and the trend as a line. A day without a weigh-in has no dot, and a long gap breaks the line. [from] must be before [today]. */
@Composable
internal fun WeightChart(days: List<WeightDay>, from: LocalDate, today: LocalDate, unit: WeightUnit) {
    var picked by remember(from, today) { mutableStateOf<LocalDate?>(null) }
    LabHint(picked?.let { describe(it, days, today, unit) } ?: "Dots are weigh-ins and the line is the trend. Touch a day to read it.")

    val line = MaterialTheme.colorScheme.primary
    val dot = MaterialTheme.colorScheme.outline
    val grid = MaterialTheme.colorScheme.outlineVariant
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val labels = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val scale = remember(days, unit) { Scale.around(days.flatMap { day -> day.weighIns.map { it.weightG } + listOfNotNull(day.trendG) }.map(unit::number)) }
    val lastIndex = ChronoUnit.DAYS.between(from, today).toInt()
    val summary = "Chart of ${days.count { it.weighIns.isNotEmpty() }} days with a weigh-in, from ${from.textWithin(today)} to today"

    // Room for the weights on the left. Both the drawing and the finger use it, so it is set once here.
    val edge: Float
    val axis: Float
    with(LocalDensity.current) {
        edge = 5.dp.toPx()
        axis = scale.lines.maxOf { measurer.measure(scale.label(it), labels).size.width } + 8.dp.toPx()
    }
    fun pick(x: Float, width: Int) {
        val index = ((x - axis - edge) / (width - axis - 2 * edge) * lastIndex).roundToInt().coerceIn(0, lastIndex)
        picked = from.plusDays(index.toLong())
    }

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(220.dp)
            .padding(top = 8.dp)
            .semantics { contentDescription = summary }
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

        for (value in scale.lines) {
            drawLine(grid, Offset(axis, y(value)), Offset(size.width, y(value)), 1.dp.toPx())
            val text = measurer.measure(scale.label(value), labels)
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
        for (day in days) for (weighIn in day.weighIns) drawCircle(dot, radius, Offset(x(day.day), y(unit.number(weighIn.weightG))))

        val path = Path()
        var before: LocalDate? = null
        for (day in days) {
            val trend = day.trendG ?: continue
            val point = Offset(x(day.day), y(unit.number(trend)))
            if (before == day.day.minusDays(1)) path.lineTo(point.x, point.y) else path.moveTo(point.x, point.y)
            before = day.day
        }
        drawPath(path, line, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        // Marks where the trend is now. Also the only sign of it on the first day, when there is no line yet.
        days.lastOrNull { it.trendG != null }?.let {
            val point = Offset(x(it.day), y(unit.number(it.trendG!!)))
            drawCircle(surface, 6.dp.toPx(), point)
            drawCircle(line, 4.dp.toPx(), point)
        }
    }
}

private fun describe(picked: LocalDate, days: List<WeightDay>, today: LocalDate, unit: WeightUnit): String {
    val day = days.firstOrNull { it.day == picked }
    val weighIns = day?.weighIns.orEmpty().joinToString(" and ") { unit.text(it.weightG) }.ifEmpty { "no weigh-in" }
    val trend = day?.trendG?.let { ", trend ${unit.text(it)}" }.orEmpty()
    return "${picked.text(today)}: $weighIns$trend"
}

private fun WeightUnit.number(grams: Long) = shown(grams).toDouble()

/** The weights along the side of the chart: round numbers, with a line at each. */
internal class Scale(val low: Double, val high: Double, private val step: Double) {
    val lines = generateSequence(low) { it + step }.takeWhile { it <= high + step / 2 }.toList()

    fun label(value: Double) = if (step < 1) "%.1f".format(Locale.US, value) else "${value.roundToInt()}"

    companion object {
        /** Never zooms in so far that an ordinary day to day change looks dramatic. */
        fun around(values: List<Double>): Scale {
            if (values.isEmpty()) return Scale(0.0, 1.0, 1.0)
            val step = STEPS.first { floor(values.min() / it) * it + 5 * it >= values.max() }
            val low = floor(values.min() / step) * step
            return Scale(low, maxOf(ceil(values.max() / step) * step, low + 2 * step), step)
        }

        private val STEPS = listOf(1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0, 500.0)
    }
}
