package com.thelab.workouts.body

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.data.Muscle
import com.thelab.core.ui.LabTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One side of the body. The picture has no colors: red is how light a pixel is, green which muscle it is (its place in
 * [Muscle], from 1), and blue how much of it the body covers. `body-map/make_pictures.mjs` draws them.
 */
internal class Figure(val width: Int, private val height: Int, private val pixels: IntArray) {
    /** The muscle at a place, or the nearest one no more than [within] pixels away. */
    fun muscleAt(x: Int, y: Int, within: Int): Muscle? {
        var nearest = within * within + 1
        var found = 0
        for (row in maxOf(y - within, 0)..minOf(y + within, height - 1)) for (column in maxOf(x - within, 0)..minOf(x + within, width - 1)) {
            val away = (row - y) * (row - y) + (column - x) * (column - x)
            val muscle = pixels[row * width + column].muscle
            if (muscle != 0 && away < nearest) {
                nearest = away
                found = muscle
            }
        }
        return Muscle.entries.getOrNull(found - 1)
    }

    /** @param colors by the number of the muscle, where 0 is the rest of the body. */
    fun painted(colors: IntArray, outlined: Muscle?, outline: Int): ImageBitmap {
        val marked = outlined?.let { it.ordinal + 1 } ?: -1
        val out = IntArray(pixels.size) { i ->
            val pixel = pixels[i]
            val covered = pixel and 0xFF
            if (covered == 0) return@IntArray 0
            val muscle = pixel.muscle
            if (muscle == marked && isEdge(i, marked)) return@IntArray outline
            val light = pixel shr 16 and 0xFF
            val color = colors[muscle]
            fun part(shift: Int) = (color shr shift and 0xFF) * light / 255 shl shift
            covered shl 24 or part(16) or part(8) or part(0)
        }
        return Bitmap.createBitmap(out, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    private fun isEdge(i: Int, muscle: Int) =
        EDGES.any { (dx, dy) -> pixels.getOrElse(i + dy * width + dx) { 0 }.muscle != muscle }

    private val Int.muscle: Int get() = this shr 8 and 0xFF

    companion object {
        /** Width by height of each picture, known before they are read, so that nothing moves once they are. */
        const val SHAPE = 530f / 1400f

        private val EDGES = listOf(-3 to 0, 3 to 0, 0 to -3, 0 to 3, -2 to -2, 2 to 2, -2 to 2, 2 to -2)

        fun read(context: Context, side: String): Figure = context.assets.open("body/$side.png").use { file ->
            val bitmap = BitmapFactory.decodeStream(file)!!
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            Figure(bitmap.width, bitmap.height, pixels)
        }
    }
}

/**
 * The body from the front and the back, in the color of the tab.
 *
 * @param shares how much color each muscle gets, from 0 to 1.
 * @param description what a screen reader says for the whole picture.
 * @param onTap leave it out where the whole card opens something.
 */
@Composable
internal fun BodyFigure(shares: Map<Muscle, Float>, description: String, modifier: Modifier = Modifier, selected: Muscle? = null, onTap: ((Muscle) -> Unit)? = null) {
    val app = LocalContext.current.applicationContext
    val full = LabTheme.hue
    val rest = MaterialTheme.colorScheme.run { lerp(outlineVariant, outline, 0.4f) }
    val outline = MaterialTheme.colorScheme.onSurface.toArgb()
    val figures by produceState<List<Figure>?>(null) { value = withContext(Dispatchers.Default) { SIDES.map { Figure.read(app, it) } } }
    val pictures by produceState<List<ImageBitmap>?>(null, figures, shares, selected, full, rest, outline) {
        val colors = IntArray(Muscle.entries.size + 1) { i -> colorOf(Muscle.entries.getOrNull(i - 1)?.let(shares::get) ?: 0f, rest, full).toArgb() }
        value = figures?.let { withContext(Dispatchers.Default) { it.map { figure -> figure.painted(colors, selected, outline) } } }
    }
    val tapped by rememberUpdatedState(onTap)
    Row(modifier.widthIn(max = 480.dp).semantics { contentDescription = description; role = Role.Image }) {
        SIDES.indices.forEach { side ->
            val taps = if (onTap == null) Modifier else Modifier.pointerInput(figures) {
                detectTapGestures { at ->
                    val figure = figures?.get(side) ?: return@detectTapGestures
                    val scale = figure.width.toFloat() / size.width
                    figure.muscleAt((at.x * scale).toInt(), (at.y * scale).toInt(), (NEAR.toPx() * scale).toInt())?.let { tapped?.invoke(it) }
                }
            }
            val place = Modifier.weight(1f).aspectRatio(Figure.SHAPE).then(taps)
            val picture = pictures?.get(side)
            if (picture == null) Row(place) {} else Image(picture, contentDescription = null, place, contentScale = ContentScale.Fit)
        }
    }
}

private val SIDES = listOf("front", "back")

/** How far next to a small muscle a tap still counts for it. */
private val NEAR = 20.dp

/** A muscle with only one set still looks different from one with none. */
private fun colorOf(share: Float, rest: Color, full: Color) = if (share <= 0f) rest else lerp(rest, full, 0.2f + 0.8f * share.coerceAtMost(1f))
