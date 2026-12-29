package com.thelab.player

import android.opengl.GLES30.*

/** The skin of one clip on the graphics card. */
internal class Body(private val skin: Skin, picture: Picture, private val kit: Kit) {
    /** Programs and abilities that all clips share. */
    class Kit {
        val points = Program(Shaders.COVER, Shaders.POINTS)
        val normals = Program(Shaders.COVER, Shaders.NORMALS)
        val empty = vertexArray {}

        /** Phones that cannot draw into textures of floats move the vertices on the processor. */
        val floats: Boolean

        init {
            val probe = table(1, 1, GL_RGBA32F, GL_RGBA, GL_FLOAT, null)
            val target = target(probe)
            floats = glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glDeleteFramebuffers(1, intArrayOf(target), 0)
            glDeleteTextures(1, intArrayOf(probe), 0)
        }
    }

    private val height = rows(skin.spans.size, Shaders.SKIN_WIDTH)
    private val rest: Int
    private val spans: Int
    private val bind: Int
    private val bones: Int
    private val ring: Int
    private val pairs: Int
    val points = table(Shaders.SKIN_WIDTH, height, GL_RGBA32F, GL_RGBA, GL_FLOAT, null)
    val normals = table(Shaders.SKIN_WIDTH, height, GL_RGBA16F, GL_RGBA, GL_FLOAT, null)
    private val picture = picture.upload()
    private val pointsTarget: Int
    private val normalsTarget: Int
    private val paint = direct(skin.weld.size)
    private val paintBuffer = buffer(GL_ARRAY_BUFFER, paint, paint.capacity(), GL_DYNAMIC_DRAW)
    private val weldBuffer = shorts(skin.weld).let { buffer(GL_ARRAY_BUFFER, it, it.capacity()) }
    private val uvBuffer = shorts(skin.uv).let { buffer(GL_ARRAY_BUFFER, it, it.capacity()) }
    private var indexBuffer = 0
    private val shape: Int

    /** True to move the vertices on the processor, see [Kit.floats]. */
    var slow = !kit.floats

    init {
        require(skin.jointCount <= Shaders.MAX_JOINTS) { "The rig has too many joints" }
        val count = Shaders.SKIN_WIDTH * height
        val restData = direct(16 * count)
        val spanData = direct(4 * count)
        val ringData = direct(4 * count)
        val around = Ring(skin)
        var start = 0
        for (i in skin.spans.indices) {
            for (c in 0..2) restData.putFloat(16 * i + 4 * c, skin.rest[3 * i + c])
            spanData.putInt(4 * i, start or (skin.spans[i].toInt() shl 20) or (if (skin.arm[i]) 1 shl 31 else 0))
            ringData.putInt(4 * i, around.start[i] or (around.start[i + 1] - around.start[i] shl 20))
            start += skin.spans[i]
        }
        rest = table(Shaders.SKIN_WIDTH, height, GL_RGBA32F, GL_RGBA, GL_FLOAT, restData)
        spans = table(Shaders.SKIN_WIDTH, height, GL_R32UI, GL_RED_INTEGER, GL_UNSIGNED_INT, spanData)
        ring = table(Shaders.SKIN_WIDTH, height, GL_R32UI, GL_RED_INTEGER, GL_UNSIGNED_INT, ringData)
        val bindRows = rows(skin.bones.size, Shaders.BIND_WIDTH)
        bind = table(Shaders.BIND_WIDTH, bindRows, GL_RGBA32F, GL_RGBA, GL_FLOAT, direct(skin.bind.copyOf(4 * Shaders.BIND_WIDTH * bindRows)))
        bones = table(
            Shaders.BIND_WIDTH, bindRows, GL_R8UI, GL_RED_INTEGER, GL_UNSIGNED_BYTE,
            direct(Shaders.BIND_WIDTH * bindRows).also { it.put(skin.bones).rewind() },
        )
        val pairRows = rows(around.pairs.size / 2, Shaders.PAIR_WIDTH)
        pairs = table(
            Shaders.PAIR_WIDTH, pairRows, GL_RG16UI, GL_RG_INTEGER, GL_UNSIGNED_SHORT,
            shorts(around.pairs.copyOf(2 * Shaders.PAIR_WIDTH * pairRows)),
        )
        pointsTarget = target(points)
        normalsTarget = target(normals)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        shape = vertexArray {
            glBindBuffer(GL_ARRAY_BUFFER, weldBuffer)
            glVertexAttribIPointer(0, 1, GL_UNSIGNED_SHORT, 0, 0)
            glBindBuffer(GL_ARRAY_BUFFER, uvBuffer)
            glVertexAttribPointer(1, 2, GL_UNSIGNED_SHORT, true, 0, 0)
            glBindBuffer(GL_ARRAY_BUFFER, paintBuffer)
            glVertexAttribPointer(2, 1, GL_UNSIGNED_BYTE, true, 0, 0)
            for (i in 0..2) glEnableVertexAttribArray(i)
            indexBuffer = shorts(skin.indices).let { buffer(GL_ELEMENT_ARRAY_BUFFER, it, it.capacity()) }
        }
    }

    fun paint(weights: FloatArray) {
        for (i in skin.weld.indices) paint.put(i, (255 * weights[skin.weld[i]] + 0.5f).toInt().toByte())
        glBindBuffer(GL_ARRAY_BUFFER, paintBuffer)
        glBufferSubData(GL_ARRAY_BUFFER, 0, paint.capacity(), paint)
    }

    /** Moves the vertices to the pose of the skin. */
    fun update() {
        if (slow) return updateSlowly()
        glDisable(GL_DEPTH_TEST)
        glDisable(GL_BLEND)
        glViewport(0, 0, Shaders.SKIN_WIDTH, height)
        glBindVertexArray(kit.empty)
        glUseProgram(kit.points.id)
        kit.points.texture("uRest", 0, rest)
        kit.points.texture("uBind", 1, bind)
        kit.points.texture("uBones", 2, bones)
        kit.points.texture("uSpans", 3, spans)
        glUniform4fv(kit.points["uRows"], 3 * skin.jointCount, skin.now, 0)
        glUniform4fv(kit.points["uReal"], skin.jointCount, skin.real, 0)
        glUniform4fv(kit.points["uDual"], skin.jointCount, skin.dual, 0)
        cover(pointsTarget)
        glUseProgram(kit.normals.id)
        kit.normals.texture("uPoints", 0, points)
        kit.normals.texture("uRing", 1, ring)
        kit.normals.texture("uPairs", 2, pairs)
        cover(normalsTarget)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
    }

    private fun cover(target: Int) {
        glBindFramebuffer(GL_FRAMEBUFFER, target)
        glInvalidateFramebuffer(GL_FRAMEBUFFER, 1, intArrayOf(GL_COLOR_ATTACHMENT0), 0)
        glDrawArrays(GL_TRIANGLES, 0, 3)
    }

    private fun updateSlowly() {
        skin.bend()
        for ((texture, data) in listOf(points to skin.points, normals to skin.normals)) {
            val texels = direct(16 * Shaders.SKIN_WIDTH * height)
            for (i in data.indices) texels.putFloat(16 * (i / 3) + 4 * (i % 3), data[i])
            glBindTexture(GL_TEXTURE_2D, texture)
            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, Shaders.SKIN_WIDTH, height, GL_RGBA, GL_FLOAT, texels)
        }
    }

    fun draw(program: Program) {
        program.texture("uPoints", 0, points)
        program.texture("uNormals", 1, normals)
        program.texture("uPicture", 2, picture)
        glBindVertexArray(shape)
        glDrawElements(GL_TRIANGLES, skin.indices.size, GL_UNSIGNED_SHORT, 0)
    }

    fun release() {
        val textures = intArrayOf(rest, spans, bind, bones, ring, pairs, points, normals, picture)
        val buffers = intArrayOf(paintBuffer, weldBuffer, uvBuffer, indexBuffer)
        glDeleteTextures(textures.size, textures, 0)
        glDeleteBuffers(buffers.size, buffers, 0)
        glDeleteFramebuffers(2, intArrayOf(pointsTarget, normalsTarget), 0)
        glDeleteVertexArrays(1, intArrayOf(shape), 0)
    }

    private fun rows(count: Int, width: Int) = (count + width - 1) / width
}
