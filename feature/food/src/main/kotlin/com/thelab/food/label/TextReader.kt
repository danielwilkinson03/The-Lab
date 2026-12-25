package com.thelab.food.label

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A picture, with one ARGB number for each pixel, row by row. */
internal class Picture(val pixels: IntArray, val width: Int, val height: Int)

internal data class Point(val x: Float, val y: Float)

/**
 * One line of text in a picture.
 *
 * @property left the middle of its left edge, and [right] of its right edge, as the text runs.
 * @property ends how far along the line each character ends, from 0 to 1.
 */
internal class TextLine(val text: String, val sureness: Float, val left: Point, val right: Point, val height: Float, val ends: List<Float>) {
    /** The part of the line from character [from] up to [to]. */
    fun part(from: Int, to: Int): TextLine {
        val start = if (from == 0) 0f else ends[from - 1]
        val end = ends[to - 1]
        fun at(share: Float) = Point(left.x + (right.x - left.x) * share, left.y + (right.y - left.y) * share)
        val span = max(end - start, 0.001f)
        return TextLine(text.substring(from, to), sureness, at(start), at(end), height, ends.subList(from, to).map { (it - start) / span })
    }
}

/**
 * Reads printed text in a picture, on this phone and without a connection.
 *
 * It runs two small models from PaddleOCR: one finds the lines of text, and one reads each line. docs/LABELS.md says
 * where they come from and how well they read.
 *
 * Not safe to use from two threads at once.
 */
internal class TextReader(finder: ByteArray, reader: ByteArray, private val letters: String) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val finder = open(finder)
    private val reader = open(reader)

    private fun open(model: ByteArray): OrtSession = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(THREADS)
        environment.createSession(model, options)
    }

    override fun close() {
        finder.close()
        reader.close()
    }

    fun read(picture: Picture): List<TextLine> {
        val strips = find(picture)
        val texts = strips.sortedByDescending { it.width }
        // A package is often held sideways or upside down. The longest lines tell which way the text runs.
        val sample = texts.take(SAMPLE)
        val upright = sample.map { read(picture, it) }
        val turned = sample.map { read(picture, it.turned()) }
        val isTurned = turned.sureness() > upright.sureness()
        return (if (isTurned) turned else upright).filterNotNull() +
            texts.drop(SAMPLE).mapNotNull { read(picture, if (isTurned) it.turned() else it) }
    }

    private fun List<TextLine?>.sureness() = sumOf { ((it?.sureness ?: 0f) * (it?.text?.length ?: 0)).toDouble() }

    /** A tilted rectangle around a line of text: its middle, the direction the text runs in, and its size. */
    internal class Strip(val x: Float, val y: Float, val dx: Float, val dy: Float, val width: Float, val height: Float) {
        fun turned() = Strip(x, y, -dx, -dy, width, height)
    }

    private fun find(picture: Picture): List<Strip> {
        val shrink = min(1f, LONGEST_SIDE / max(picture.width, picture.height))
        val width = roundUp(picture.width * shrink)
        val height = roundUp(picture.height * shrink)
        val stepX = picture.width / width.toFloat()
        val stepY = picture.height / height.toFloat()
        val input = floats(3 * width * height)
        val color = FloatArray(3)
        for (y in 0 until height) for (x in 0 until width) {
            picture.average((x + 0.5f) * stepX, (y + 0.5f) * stepY, max(stepX, stepY), color)
            for (c in 0..2) input.put((2 - c) * width * height + y * width + x, (color[c] / 255f - MEAN[2 - c]) / SPREAD[2 - c])
        }
        val likely = FloatArray(width * height)
        run(finder, input, longArrayOf(1, 3, height.toLong(), width.toLong())) { it.get(likely) }
        return patches(likely, width, height).map { strip ->
            // Back to the size of the picture. Both directions shrink by almost the same amount.
            val dx = strip.dx * stepX
            val dy = strip.dy * stepY
            val stretch = hypot(dx, dy)
            Strip(strip.x * stepX, strip.y * stepY, dx / stretch, dy / stretch, strip.width * stretch, strip.height * (stepX + stepY) / 2)
        }.sortedWith(compareBy({ it.y }, { it.x }))
    }

    private fun read(picture: Picture, strip: Strip): TextLine? {
        val width = (strip.width / strip.height * LINE_HEIGHT).roundToInt().coerceIn(16, 2400)
        val padded = roundUp(width.toFloat(), 8)
        val step = strip.height / LINE_HEIGHT
        val stepAlong = strip.width / width
        val input = floats(3 * LINE_HEIGHT * padded)
        val color = FloatArray(3)
        for (row in 0 until LINE_HEIGHT) for (column in 0 until width) {
            val along = (column + 0.5f) * stepAlong - strip.width / 2
            val down = (row + 0.5f) * step - strip.height / 2
            picture.average(strip.x + along * strip.dx - down * strip.dy, strip.y + along * strip.dy + down * strip.dx, step, color)
            for (c in 0..2) input.put((2 - c) * LINE_HEIGHT * padded + row * padded + column, color[c] / 127.5f - 1f)
        }
        val text = StringBuilder()
        val ends = ArrayList<Float>()
        var sureness = 0f
        run(reader, input, longArrayOf(1, 3, LINE_HEIGHT.toLong(), padded.toLong())) { scores ->
            val choices = letters.length + 1
            val steps = scores.remaining() / choices
            var before = 0
            for (i in 0 until steps) {
                var best = 0
                for (c in 1 until choices) if (scores.get(i * choices + c) > scores.get(i * choices + best)) best = c
                val end = min(1f, (i + 1f) / steps * padded / width)
                if (best != 0 && best != before) {
                    text.append(letters[best - 1])
                    sureness += scores.get(i * choices + best)
                    ends += end
                } else if (best != 0) {
                    ends[ends.lastIndex] = end
                }
                before = best
            }
        }
        if (text.isBlank()) return null
        val x = strip.dx * strip.width / 2
        val y = strip.dy * strip.width / 2
        return TextLine(text.toString(), sureness / text.length, Point(strip.x - x, strip.y - y), Point(strip.x + x, strip.y + y), strip.height, ends)
            .takeIf { it.sureness >= LEAST_SURE }
    }

    private fun run(model: OrtSession, input: FloatBuffer, shape: LongArray, use: (FloatBuffer) -> Unit) {
        OnnxTensor.createTensor(environment, input, shape).use { tensor ->
            model.run(mapOf(model.inputNames.first() to tensor)).use { use((it.get(0) as OnnxTensor).floatBuffer) }
        }
    }

    private companion object {
        val THREADS = 4
        const val SAMPLE = 4

        /** What the finder gets to see. Small print on a whole label needs this much. */
        const val LONGEST_SIDE = 960f
        const val LINE_HEIGHT = 48
        const val LEAST_SURE = 0.5f

        // How the finder's makers prepared the pictures it learned from, in the order blue, green, red.
        val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        val SPREAD = floatArrayOf(0.229f, 0.224f, 0.225f)

        fun roundUp(size: Float, step: Int = 32) = max(1, ceil(size / step).toInt()) * step

        fun floats(count: Int): FloatBuffer = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    }
}

/** Mixes the colors of a square with sides of [size] pixels around a spot into red, green and blue. */
private fun Picture.average(x: Float, y: Float, size: Float, into: FloatArray) {
    into.fill(0f)
    // One smooth sample is enough close up. Shrinking needs more, or thin strokes would fall between them.
    val samples = ceil(size - 0.25f).toInt().coerceIn(1, 6)
    for (i in 0 until samples) for (j in 0 until samples) {
        addSmoothly(x + size * ((i + 0.5f) / samples - 0.5f), y + size * ((j + 0.5f) / samples - 0.5f), into)
    }
    for (c in 0..2) into[c] /= (samples * samples).toFloat()
}

private fun Picture.addSmoothly(x: Float, y: Float, into: FloatArray) {
    val left = (x - 0.5f).coerceIn(0f, width - 1f)
    val top = (y - 0.5f).coerceIn(0f, height - 1f)
    val x0 = left.toInt()
    val y0 = top.toInt()
    val fx = left - x0
    val fy = top - y0
    val x1 = min(x0 + 1, width - 1)
    val y1 = min(y0 + 1, height - 1)
    add(pixels[y0 * width + x0], (1 - fx) * (1 - fy), into)
    add(pixels[y0 * width + x1], fx * (1 - fy), into)
    add(pixels[y1 * width + x0], (1 - fx) * fy, into)
    add(pixels[y1 * width + x1], fx * fy, into)
}

private fun add(color: Int, share: Float, into: FloatArray) {
    into[0] += (color shr 16 and 0xFF) * share
    into[1] += (color shr 8 and 0xFF) * share
    into[2] += (color and 0xFF) * share
}

/** Draws the tightest rectangle around each patch where text is [likely], then lets it out to the edges of the letters. */
private fun patches(likely: FloatArray, width: Int, height: Int): List<TextReader.Strip> {
    val seen = BooleanArray(likely.size)
    val queue = IntArray(likely.size)
    val found = ArrayList<TextReader.Strip>()
    for (start in likely.indices) {
        if (seen[start] || likely[start] <= LIKELY) continue
        var first = 0
        var last = 0
        queue[last++] = start
        seen[start] = true
        var total = 0f
        // The outermost pixels of each row are enough to draw around.
        val leftmost = HashMap<Int, Int>()
        val rightmost = HashMap<Int, Int>()
        while (first < last) {
            val at = queue[first++]
            val x = at % width
            val y = at / width
            total += likely[at]
            leftmost.merge(y, x, ::min)
            rightmost.merge(y, x, ::max)
            for (ny in max(0, y - 1)..min(height - 1, y + 1)) for (nx in max(0, x - 1)..min(width - 1, x + 1)) {
                val next = ny * width + nx
                if (!seen[next] && likely[next] > LIKELY) {
                    seen[next] = true
                    queue[last++] = next
                }
            }
        }
        if (last < 12 || total / last < LIKELY_ON_AVERAGE) continue
        val corners = leftmost.flatMap { (y, x) -> listOf(Point(x.toFloat(), y.toFloat()), Point(x.toFloat(), y + 1f)) } +
            rightmost.flatMap { (y, x) -> listOf(Point(x + 1f, y.toFloat()), Point(x + 1f, y + 1f)) }
        val strip = tightest(around(corners))
        if (min(strip.width, strip.height) < 3) continue
        val room = strip.width * strip.height * LET_OUT / (2 * (strip.width + strip.height)) * 2
        found += TextReader.Strip(strip.x, strip.y, strip.dx, strip.dy, strip.width + room, strip.height + room)
    }
    // Text that stands on its side in one direction only: a package held sideways, not a stray single letter.
    val long = found.filter { it.width > 2 * it.height }
    val isSideways = long.count { abs(it.dy) > abs(it.dx) } > long.size / 2
    return found.map { strip ->
        val square = strip.width < 1.5f * strip.height
        val isStanding = abs(strip.dy) > abs(strip.dx)
        if (square && isStanding != isSideways) TextReader.Strip(strip.x, strip.y, -strip.dy, strip.dx, strip.height, strip.width) else strip
    }.map { if (if (isSideways) it.dy < 0 else it.dx < 0) it.turned() else it }
}

/** The corners that a rubber band around [points] would touch, in order. */
private fun around(points: List<Point>): List<Point> {
    val sorted = points.distinct().sortedWith(compareBy({ it.x }, { it.y }))
    fun half(points: List<Point>): List<Point> {
        val kept = ArrayList<Point>()
        for (p in points) {
            while (kept.size >= 2) {
                val a = kept[kept.size - 2]
                val b = kept[kept.size - 1]
                if ((b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x) > 0) break
                kept.removeAt(kept.lastIndex)
            }
            kept += p
        }
        return kept.dropLast(1)
    }
    return half(sorted) + half(sorted.reversed())
}

/** The smallest rectangle around [corners]. One of its sides always lies along one of theirs. */
private fun tightest(corners: List<Point>): TextReader.Strip {
    var best: TextReader.Strip? = null
    for (i in corners.indices) {
        val a = corners[i]
        val b = corners[(i + 1) % corners.size]
        val length = hypot(b.x - a.x, b.y - a.y)
        val dx = (b.x - a.x) / length
        val dy = (b.y - a.y) / length
        val along = corners.map { it.x * dx + it.y * dy }
        val across = corners.map { it.y * dx - it.x * dy }
        val width = along.max() - along.min()
        val height = across.max() - across.min()
        if (best != null && width * height >= best.width * best.height) continue
        val u = (along.max() + along.min()) / 2
        val v = (across.max() + across.min()) / 2
        val x = u * dx - v * dy
        val y = u * dy + v * dx
        best = if (width >= height) TextReader.Strip(x, y, dx, dy, width, height) else TextReader.Strip(x, y, -dy, dx, height, width)
    }
    return best!!
}

private const val LIKELY = 0.2f
private const val LIKELY_ON_AVERAGE = 0.45f
private const val LET_OUT = 1.4f
