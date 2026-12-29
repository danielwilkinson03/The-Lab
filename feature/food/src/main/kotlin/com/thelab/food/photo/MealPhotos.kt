package com.thelab.food.photo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.roundToInt

/** Lends out single files of [MealPhotos]. A class of its own, so that another provider can't clash with it. */
class MealPhotoProvider : FileProvider()

/**
 * Photos of meals and menus on their way to Claude. They sit in the app's cache, which is never backed up, and are gone about
 * an hour later. The food log never holds one.
 */
object MealPhotos {
    private const val KEEP_MS = 60 * 60 * 1000L
    /** Plenty to recognize food by, and quick to send. */
    internal const val LONGEST_SIDE = 1568
    /** For the small print on a menu. */
    internal const val LONGEST_SIDE_TO_READ = 2576
    private const val JPEG_QUALITY = 85

    private fun folder(context: Context) = File(context.cacheDir, "meal-photos").apply { mkdirs() }

    internal fun newFile(context: Context) = File(folder(context), "${UUID.randomUUID()}.jpg")

    internal fun uriOf(context: Context, photo: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.meal-photos", photo)

    /**
     * A smaller copy of [photo], turned upright. It is drawn anew, so nothing that the camera wrote next to the
     * picture comes along, such as the place and time.
     *
     * @throws IOException if it isn't a picture that this phone can read.
     */
    internal suspend fun prepare(context: Context, photo: Uri, longest: Int = LONGEST_SIDE): File = withContext(Dispatchers.IO) {
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, photo)) { decoder, info, _ ->
                val scale = longest.toFloat() / maxOf(info.size.width, info.size.height)
                if (scale < 1) decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            }
        } catch (e: SecurityException) {
            throw IOException(e)
        }
        // The extra brightness of an HDR photo would travel as a second picture inside the first.
        bitmap.gainmap = null
        newFile(context).also { file -> file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) } }
    }

    /** Not right after sharing, because the other app may still be reading. */
    fun deleteOld(context: Context, now: Long = System.currentTimeMillis()) {
        folder(context).listFiles().orEmpty().filter { now - it.lastModified() > KEEP_MS }.forEach { it.delete() }
    }
}
