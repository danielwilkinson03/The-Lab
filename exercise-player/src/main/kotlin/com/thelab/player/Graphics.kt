package com.thelab.player

import android.opengl.GLES30.*
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Short names for the few things this player needs from OpenGL ES 3. */
internal class Program(vertex: String, fragment: String) {
    val id = glCreateProgram()
    private val places = HashMap<String, Int>()

    init {
        val shaders = listOf(GL_VERTEX_SHADER to vertex, GL_FRAGMENT_SHADER to fragment).map { (type, source) ->
            glCreateShader(type).also {
                glShaderSource(it, source)
                glCompileShader(it)
                val ok = IntArray(1)
                glGetShaderiv(it, GL_COMPILE_STATUS, ok, 0)
                check(ok[0] == GL_TRUE) { "Shader: ${glGetShaderInfoLog(it)}" }
                glAttachShader(id, it)
            }
        }
        glLinkProgram(id)
        val ok = IntArray(1)
        glGetProgramiv(id, GL_LINK_STATUS, ok, 0)
        check(ok[0] == GL_TRUE) { "Program: ${glGetProgramInfoLog(id)}" }
        shaders.forEach(::glDeleteShader)
    }

    operator fun get(name: String) = places.getOrPut(name) { glGetUniformLocation(id, name) }

    fun texture(name: String, unit: Int, texture: Int) {
        glActiveTexture(GL_TEXTURE0 + unit)
        glBindTexture(GL_TEXTURE_2D, texture)
        glUniform1i(this[name], unit)
    }

    /** A colour as 0xRRGGBB. The lights need it [linear]. */
    fun color(name: String, rgb: Int, linear: Boolean = true) {
        val (r, g, b) = List(3) { shift ->
            val c = (rgb shr (16 - 8 * shift) and 255) / 255f
            if (!linear) c else if (c <= 0.04045f) c / 12.92f else Math.pow((c + 0.055) / 1.055, 2.4).toFloat()
        }
        glUniform3f(this[name], r, g, b)
    }
}

internal fun buffer(target: Int, data: Buffer, bytes: Int, usage: Int = GL_STATIC_DRAW): Int {
    val id = IntArray(1).also { glGenBuffers(1, it, 0) }[0]
    glBindBuffer(target, id)
    glBufferData(target, bytes, data, usage)
    return id
}

internal fun vertexArray(describe: () -> Unit): Int {
    val id = IntArray(1).also { glGenVertexArrays(1, it, 0) }[0]
    glBindVertexArray(id)
    describe()
    glBindVertexArray(0)
    return id
}

/** A texture that is used as a table. */
internal fun table(width: Int, height: Int, format: Int, layout: Int, type: Int, data: Buffer?): Int {
    val id = IntArray(1).also { glGenTextures(1, it, 0) }[0]
    glBindTexture(GL_TEXTURE_2D, id)
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
    glTexImage2D(GL_TEXTURE_2D, 0, format, width, height, 0, layout, type, data)
    for (filter in listOf(GL_TEXTURE_MIN_FILTER, GL_TEXTURE_MAG_FILTER)) glTexParameteri(GL_TEXTURE_2D, filter, GL_NEAREST)
    for (wrap in listOf(GL_TEXTURE_WRAP_S, GL_TEXTURE_WRAP_T)) glTexParameteri(GL_TEXTURE_2D, wrap, GL_CLAMP_TO_EDGE)
    return id
}

internal fun target(texture: Int): Int {
    val id = IntArray(1).also { glGenFramebuffers(1, it, 0) }[0]
    glBindFramebuffer(GL_FRAMEBUFFER, id)
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0)
    return id
}

internal fun direct(bytes: Int): ByteBuffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
internal fun direct(data: FloatArray): ByteBuffer = direct(4 * data.size).also { it.asFloatBuffer().put(data) }
internal fun shorts(data: IntArray): ByteBuffer = direct(2 * data.size).also { for (i in data.indices) it.putShort(2 * i, data[i].toShort()) }
