package com.thelab.player

import android.opengl.GLES30.*
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * The skin of one clip on the graphics card.
 *
 * The processor moves the vertices, with [Skin.bend]. The player this comes from lets the graphics card do that, by
 * drawing into textures of floats, and the simulated phone tore the body apart. This way the tests check exactly what
 * is drawn, and it takes only a few milliseconds.
 */
internal class Body(private val skin: Skin, picture: Picture) {
    private val picture = picture.upload()
    private val moving = direct(STRIDE * skin.weld.size)
    private val movingBuffer = buffer(GL_ARRAY_BUFFER, moving, moving.capacity(), GL_STREAM_DRAW)
    private val paint = direct(skin.weld.size)
    private val paintBuffer = buffer(GL_ARRAY_BUFFER, paint, paint.capacity(), GL_DYNAMIC_DRAW)
    private val uvBuffer = shorts(skin.uv).let { buffer(GL_ARRAY_BUFFER, it, it.capacity()) }
    private var indexBuffer = 0
    private val shape = vertexArray {
        glBindBuffer(GL_ARRAY_BUFFER, movingBuffer)
        glVertexAttribPointer(0, 3, GL_FLOAT, false, STRIDE, 0)
        glVertexAttribPointer(1, 3, GL_BYTE, true, STRIDE, 12)
        glBindBuffer(GL_ARRAY_BUFFER, uvBuffer)
        glVertexAttribPointer(2, 2, GL_UNSIGNED_SHORT, true, 0, 0)
        glBindBuffer(GL_ARRAY_BUFFER, paintBuffer)
        glVertexAttribPointer(3, 1, GL_UNSIGNED_BYTE, true, 0, 0)
        for (i in 0..3) glEnableVertexAttribArray(i)
        indexBuffer = shorts(skin.indices).let { buffer(GL_ELEMENT_ARRAY_BUFFER, it, it.capacity()) }
    }

    fun paint(weights: FloatArray) {
        for (i in skin.weld.indices) paint.put(i, (255 * weights[skin.weld[i]] + 0.5f).toInt().toByte())
        glBindBuffer(GL_ARRAY_BUFFER, paintBuffer)
        glBufferSubData(GL_ARRAY_BUFFER, 0, paint.capacity(), paint)
    }

    /** Moves the vertices to the pose of the skin. */
    fun update() {
        skin.bend()
        skin.fill(moving)
        glBindBuffer(GL_ARRAY_BUFFER, movingBuffer)
        // A new buffer each time, so the card can still draw the frame before from the old one.
        glBufferData(GL_ARRAY_BUFFER, moving.capacity(), moving, GL_STREAM_DRAW)
    }

    fun draw(program: Program) {
        program.texture("uPicture", 0, picture)
        glBindVertexArray(shape)
        glDrawElements(GL_TRIANGLES, skin.indices.size, GL_UNSIGNED_SHORT, 0)
    }

    fun release() {
        glDeleteTextures(1, intArrayOf(picture), 0)
        glDeleteBuffers(4, intArrayOf(movingBuffer, paintBuffer, uvBuffer, indexBuffer), 0)
        glDeleteVertexArrays(1, intArrayOf(shape), 0)
    }

    companion object {
        /** Bytes per drawn vertex: its place as three floats, then its normal as three bytes and an empty one. */
        const val STRIDE = 16

        /** Writes every drawn vertex, right after [Skin.bend]. */
        fun Skin.fill(out: ByteBuffer) {
            for (i in weld.indices) {
                val from = 3 * weld[i]
                val to = STRIDE * i
                for (c in 0..2) {
                    out.putFloat(to + 4 * c, points[from + c])
                    out.put(to + 12 + c, (127 * normals[from + c]).roundToInt().toByte())
                }
            }
        }
    }
}
