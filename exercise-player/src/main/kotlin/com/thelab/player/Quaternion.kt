package com.thelab.player

import kotlin.math.acos
import kotlin.math.sin
import kotlin.math.sqrt

/** Changed in place, because the player makes many of them for every frame. */
internal class Quaternion(var x: Float = 0f, var y: Float = 0f, var z: Float = 0f, var w: Float = 1f) {
    fun set(x: Float, y: Float, z: Float, w: Float) = apply {
        this.x = x
        this.y = y
        this.z = z
        this.w = w
    }

    fun set(q: Quaternion) = set(q.x, q.y, q.z, q.w)

    /** From the 3x4 matrix at [k], stored row by row. */
    fun fromMatrix(m: FloatArray, k: Int): Quaternion {
        val a = m[k]
        val b = m[k + 5]
        val c = m[k + 10]
        val trace = a + b + c
        if (trace > 0) {
            val s = 0.5f / sqrt(trace + 1)
            set((m[k + 9] - m[k + 6]) * s, (m[k + 2] - m[k + 8]) * s, (m[k + 4] - m[k + 1]) * s, 0.25f / s)
        } else if (a > b && a > c) {
            val s = 2 * sqrt(1 + a - b - c)
            set(0.25f * s, (m[k + 1] + m[k + 4]) / s, (m[k + 2] + m[k + 8]) / s, (m[k + 9] - m[k + 6]) / s)
        } else if (b > c) {
            val s = 2 * sqrt(1 + b - a - c)
            set((m[k + 1] + m[k + 4]) / s, 0.25f * s, (m[k + 6] + m[k + 9]) / s, (m[k + 2] - m[k + 8]) / s)
        } else {
            val s = 2 * sqrt(1 + c - a - b)
            set((m[k + 2] + m[k + 8]) / s, (m[k + 6] + m[k + 9]) / s, 0.25f * s, (m[k + 4] - m[k + 1]) / s)
        }
        return normalize()
    }

    /** The shortest turn from straight up to the direction ([x], [y], [z]), which is one unit long. */
    fun fromUp(x: Float, y: Float, z: Float) =
        if (y < -0.999999f) set(1f, 0f, 0f, 0f) else set(z, 0f, -x, 1 + y).normalize()

    fun normalize(): Quaternion {
        val s = 1 / sqrt(x * x + y * y + z * z + w * w).coerceAtLeast(1e-12f)
        return set(x * s, y * s, z * s, w * s)
    }

    fun conjugate() = set(-x, -y, -z, w)

    /** This turn after [q]. */
    fun multiply(q: Quaternion) = set(
        w * q.x + x * q.w + y * q.z - z * q.y,
        w * q.y - x * q.z + y * q.w + z * q.x,
        w * q.z + x * q.y - y * q.x + z * q.w,
        w * q.w - x * q.x - y * q.y - z * q.z,
    )

    fun slerp(q: Quaternion, t: Float): Quaternion {
        var cos = x * q.x + y * q.y + z * q.z + w * q.w
        val sign = if (cos < 0) -1f else 1f
        cos *= sign
        var a = 1 - t
        var b = t
        if (cos < 0.9995f) {
            val angle = acos(cos)
            val sin = sin(angle)
            a = sin(a * angle) / sin
            b = sin(b * angle) / sin
        }
        b *= sign
        return set(a * x + b * q.x, a * y + b * q.y, a * z + b * q.z, a * w + b * q.w).normalize()
    }

    /** Turns the point at [k]. */
    fun turn(p: FloatArray, k: Int = 0) {
        val px = p[k]
        val py = p[k + 1]
        val pz = p[k + 2]
        val tx = 2 * (y * pz - z * py)
        val ty = 2 * (z * px - x * pz)
        val tz = 2 * (x * py - y * px)
        p[k] = px + w * tx + y * tz - z * ty
        p[k + 1] = py + w * ty + z * tx - x * tz
        p[k + 2] = pz + w * tz + x * ty - y * tx
    }
}
