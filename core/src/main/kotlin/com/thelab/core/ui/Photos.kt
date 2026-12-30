package com.thelab.core.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

/**
 * The picture at [photo], turned upright, with its longest side at most [longest]. Saving it writes a new file, so
 * nothing that the camera wrote next to the picture comes along, such as the place and time.
 *
 * @throws IOException if it isn't a picture that this phone can read.
 */
suspend fun Context.readPhoto(photo: Uri, longest: Int): Bitmap = withContext(Dispatchers.IO) {
    val bitmap = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, photo)) { decoder, info, _ ->
            val scale = longest.toFloat() / maxOf(info.size.width, info.size.height)
            if (scale < 1) decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        }
    } catch (e: SecurityException) {
        throw IOException(e)
    }
    // The extra brightness of an HDR photo would travel as a second picture inside the first.
    bitmap.apply { gainmap = null }
}
