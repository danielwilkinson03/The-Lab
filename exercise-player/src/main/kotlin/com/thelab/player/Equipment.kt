package com.thelab.player

import android.opengl.GLES30.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Where a solid thing is. */
internal class Place {
    val move = FloatArray(3)
    val turn = Quaternion()
    val scale = floatArrayOf(1f, 1f, 1f)
    var visible = true

    /** Position and turn, seven numbers. */
    fun set(values: FloatArray, at: Int = 0) {
        for (i in 0..2) move[i] = values[at + i]
        turn.set(values[at + 3], values[at + 4], values[at + 5], values[at + 6]).normalize()
    }

    /** Stretches a part of one metre from one end to the other. */
    fun stretch(ends: FloatArray, at: Int) {
        val x = ends[at + 3] - ends[at]
        val y = ends[at + 4] - ends[at + 1]
        val z = ends[at + 5] - ends[at + 2]
        val length = sqrt(x * x + y * y + z * z)
        visible = length > 0.0001f
        if (!visible) return
        for (i in 0..2) move[i] = (ends[at + i] + ends[at + i + 3]) / 2
        scale[1] = length
        turn.fromUp(x / length, y / length, z / length)
    }

    /** True if this thing is between [point] and a camera in that [direction]. */
    fun hides(point: FloatArray, direction: FloatArray): Boolean {
        val back = Quaternion().set(turn).conjugate()
        val a = FloatArray(3) { point[it] + 0.1f * direction[it] - move[it] }.also { back.turn(it) }
        val d = direction.copyOf().also { back.turn(it) }
        var start = 0f
        var end = 6f
        for (i in 0..2) {
            val extent = scale[i] / 2 + 0.105f
            if (abs(d[i]) < 1e-5f) {
                if (abs(a[i]) > extent) return false
            } else {
                val u = (-extent - a[i]) / d[i]
                val v = (extent - a[i]) / d[i]
                start = max(start, min(u, v))
                end = min(end, max(u, v))
            }
        }
        return start < end
    }
}

/** Something that does not bend. */
internal class Solid(points: FloatArray, normals: FloatArray, indices: IntArray) {
    private val count = indices.size
    private val buffers = IntArray(3)
    private val shape = vertexArray {
        listOf(points, normals).forEachIndexed { i, data ->
            buffers[i] = buffer(GL_ARRAY_BUFFER, direct(data), 4 * data.size)
            glVertexAttribPointer(i, 3, GL_FLOAT, false, 0, 0)
            glEnableVertexAttribArray(i)
        }
        buffers[2] = buffer(GL_ELEMENT_ARRAY_BUFFER, shorts(indices), 2 * indices.size)
    }

    fun draw(program: Program, place: Place, start: Int = 0, count: Int = this.count) {
        glUniform3fv(program["uMove"], 1, place.move, 0)
        glUniform4f(program["uTurn"], place.turn.x, place.turn.y, place.turn.z, place.turn.w)
        glUniform3fv(program["uScale"], 1, place.scale, 0)
        glBindVertexArray(shape)
        glDrawElements(GL_TRIANGLES, count, GL_UNSIGNED_SHORT, 2 * start)
    }

    fun release() {
        glDeleteBuffers(3, buffers, 0)
        glDeleteVertexArrays(1, intArrayOf(shape), 0)
    }
}

/** A barbell, a bench or a part of a machine from the equipment folder. */
internal class Equipment(asset: Asset) {
    private val header = asset.header
    private val solid = Solid(asset.floats("positions"), asset.floats("normals"), asset.shorts("indices"))

    fun draw(program: Program, place: Place) {
        var start = 0
        glUniform1f(program["uRough"], 0.6f)
        for ((i, count) in header.counts.withIndex()) {
            program.color("uColor", header.colors[i])
            solid.draw(program, place, start, count)
            start += count
        }
    }

    fun release() = solid.release()
}

/** Cables, bands and simple benches are made of cylinders, boxes and balls. */
internal class Parts(private val header: Header) {
    private val shapes = header.parts.map { it[0].toInt() }.toSet().associateWith {
        when (it) {
            0 -> cylinder(32)
            1 -> box()
            else -> ball(24, 16)
        }
    }
    private val places = header.parts.map { part ->
        Place().apply {
            scale[0] = part[1]
            scale[2] = part[2]
            if (part.size == 10) stretch(part, 4)
        }
    }

    fun update(ends: FloatArray) {
        var at = 0
        for ((i, part) in header.parts.withIndex()) if (part.size == 4) {
            places[i].stretch(ends, at)
            at += 6
        }
    }

    /** Parts in front of [focus] become transparent, so call this after everything else is drawn. */
    fun draw(program: Program, focus: FloatArray?, direction: FloatArray) {
        val hiding = places.indices.filter { focus != null && places[it].visible && places[it].hides(focus, direction) }
        for (i in places.indices) if (i !in hiding) draw(program, i)
        if (hiding.isEmpty()) return
        glUniform1f(program["uAlpha"], 0.2f)
        glDepthMask(false)
        for (i in hiding) draw(program, i)
        glDepthMask(true)
        glUniform1f(program["uAlpha"], 1f)
    }

    private fun draw(program: Program, i: Int) {
        if (!places[i].visible) return
        val (shape, _, _, color) = header.parts[i]
        program.color("uColor", color.toInt())
        glUniform1f(program["uRough"], if (color.toInt() in STEEL) 0.35f else 0.72f)
        shapes.getValue(shape.toInt()).draw(program, places[i])
    }

    fun release() = shapes.values.forEach(Solid::release)

    private companion object {
        val STEEL = listOf(0xd4dcde, 0xbac1c2)

        fun solid(points: List<Float>, normals: List<Float>, indices: List<Int>) =
            Solid(points.toFloatArray(), normals.toFloatArray(), indices.toIntArray())

        fun box(): Solid {
            val points = ArrayList<Float>()
            val normals = ArrayList<Float>()
            val indices = ArrayList<Int>()
            for (axis in 0..2) for (side in listOf(-0.5f, 0.5f)) {
                val first = points.size / 3
                for ((u, v) in listOf(-0.5f to -0.5f, 0.5f to -0.5f, 0.5f to 0.5f, -0.5f to 0.5f)) {
                    val p = FloatArray(3)
                    p[axis] = side
                    p[(axis + 1) % 3] = u * 2 * side
                    p[(axis + 2) % 3] = v
                    points += p.asList()
                    normals += List(3) { if (it == axis) 2 * side else 0f }
                }
                indices += listOf(0, 1, 2, 0, 2, 3).map { first + it }
            }
            return solid(points, normals, indices)
        }

        fun cylinder(sides: Int): Solid {
            val points = ArrayList<Float>()
            val normals = ArrayList<Float>()
            val indices = ArrayList<Int>()
            fun corner(i: Int) = (2 * PI.toFloat() * i / sides).let { sin(it) to cos(it) }
            for (i in 0..sides) {
                val (x, z) = corner(i)
                points += listOf(x / 2, -0.5f, z / 2, x / 2, 0.5f, z / 2)
                normals += listOf(x, 0f, z, x, 0f, z)
                if (i < sides) indices += listOf(0, 2, 3, 0, 3, 1).map { 2 * i + it }
            }
            for (y in listOf(-0.5f, 0.5f)) {
                val first = points.size / 3
                points += listOf(0f, y, 0f)
                normals += listOf(0f, 2 * y, 0f)
                for (i in 0..sides) {
                    val (x, z) = corner(i)
                    points += listOf(x / 2, y, z / 2)
                    normals += listOf(0f, 2 * y, 0f)
                    if (i < sides) indices += if (y > 0) listOf(first, first + i + 1, first + i + 2) else listOf(first, first + i + 2, first + i + 1)
                }
            }
            return solid(points, normals, indices)
        }

        fun ball(sides: Int, rows: Int): Solid {
            val normals = ArrayList<Float>()
            val indices = ArrayList<Int>()
            for (r in 0..rows) for (i in 0..sides) {
                val down = PI.toFloat() * r / rows
                val around = 2 * PI.toFloat() * i / sides
                normals += listOf(sin(down) * sin(around), cos(down), sin(down) * cos(around))
                if (r == rows || i == sides) continue
                val a = r * (sides + 1) + i
                val b = a + sides + 1
                indices += listOf(a, b, b + 1, a, b + 1, a + 1)
            }
            return solid(normals.map { it / 2 }, normals, indices)
        }
    }
}
