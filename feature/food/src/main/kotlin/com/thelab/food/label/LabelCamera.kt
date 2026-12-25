package com.thelab.food.label

import android.content.Context
import android.util.Size
import androidx.camera.core.ImageProxy
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.thelab.food.PictureReader
import com.thelab.food.ReadingCamera

/** A [ReadingCamera] that sees the numbers on a nutrition label. */
@Composable
internal fun LabelCamera(isLit: Boolean, onSee: (LabelNumbers) -> Unit, onFail: () -> Unit, modifier: Modifier = Modifier) =
    ReadingCamera(SMALL_PRINT, zoom = 1f, ::LabelPictures, isLit, onSee, onFail, modifier)

private class LabelPictures(context: Context) : PictureReader<LabelNumbers> {
    private val reader = openTextReader(context)

    override fun read(image: ImageProxy) = readLabel(reader.read(image.toPicture()))

    override fun close() = reader.close()
}

/** The reader's models come with the app. */
internal fun openTextReader(context: Context): TextReader {
    fun file(name: String) = context.assets.open("label-reader/$name").use { it.readBytes() }
    return TextReader(finder = file("lines.onnx"), reader = file("text.onnx"), letters = file("letters.txt").decodeToString())
}

/** Copies the picture, turned the way the phone is held. */
private fun ImageProxy.toPicture(): Picture {
    val bitmap = toBitmap()
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val picture = Picture(pixels, bitmap.width, bitmap.height)
    bitmap.recycle()
    return picture.turned(imageInfo.rotationDegrees)
}

/** Turns it clockwise by a quarter, a half or three quarters. */
internal fun Picture.turned(degrees: Int): Picture {
    if (degrees == 0) return this
    val isOnItsSide = degrees != 180
    val newWidth = if (isOnItsSide) height else width
    val newHeight = if (isOnItsSide) width else height
    val turned = IntArray(pixels.size)
    for (y in 0 until height) for (x in 0 until width) {
        val at = when (degrees) {
            90 -> x * newWidth + (height - 1 - y)
            180 -> (height - 1 - y) * width + (width - 1 - x)
            else -> (width - 1 - x) * newWidth + y
        }
        turned[at] = pixels[y * width + x]
    }
    return Picture(turned, newWidth, newHeight)
}

private val SMALL_PRINT = Size(1920, 1440)
