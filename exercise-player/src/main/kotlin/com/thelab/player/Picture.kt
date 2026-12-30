package com.thelab.player

import android.graphics.BitmapFactory
import android.opengl.GLES30.*
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.hypot

/** A picture with one byte per pixel: a skin, which is grey, or the shadows on the floor. */
internal class Picture(private val width: Int, private val height: Int, private val pixels: ByteBuffer) {
    fun upload(): Int {
        val id = IntArray(1).also { glGenTextures(1, it, 0) }[0]
        glBindTexture(GL_TEXTURE_2D, id)
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, width, height, 0, GL_RED, GL_UNSIGNED_BYTE, pixels)
        for (wrap in listOf(GL_TEXTURE_WRAP_S, GL_TEXTURE_WRAP_T)) glTexParameteri(GL_TEXTURE_2D, wrap, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glGenerateMipmap(GL_TEXTURE_2D)
        return id
    }

    companion object {
        /** The soft spots on the floor, drawn once. Each is x, z, radius, opacity, on a square of 2.5 metres. */
        fun shadows(spots: List<FloatArray>): Picture {
            val size = 128
            val pixels = direct(size * size)
            for (row in 0..<size) for (column in 0..<size) {
                val x = 2.5f * (column + 0.5f) / size - 1.25f
                val z = 2.5f * (row + 0.5f) / size - 1.25f
                var light = 1f
                for (spot in spots) light *= 1 - spot[3] * (1 - hypot(x - spot[0], z - spot[1]) / spot[2]).coerceAtLeast(0f)
                pixels.put((255 * (1 - light) + 0.5f).toInt().toByte())
            }
            pixels.rewind()
            return Picture(size, size, pixels)
        }

        fun decode(jpeg: ByteArray): Picture {
            val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: throw IOException("Damaged picture")
            val pixels = direct(bitmap.width * bitmap.height)
            val row = IntArray(bitmap.width)
            for (y in 0..<bitmap.height) {
                bitmap.getPixels(row, 0, row.size, 0, y, row.size, 1)
                for (pixel in row) pixels.put((pixel shr 8).toByte())
            }
            pixels.rewind()
            return Picture(bitmap.width, bitmap.height, pixels).also { bitmap.recycle() }
        }
    }
}
