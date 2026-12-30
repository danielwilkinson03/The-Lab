package com.thelab.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/** Turns around the body. The numbers for the first view and the close ones come from the clip. */
internal class Camera {
    private data class View(
        val x: Float, val y: Float, val z: Float,
        val yaw: Float, val pitch: Float,
        val height: Float, val width: Float,
        val zoom: Float = 1f,
    ) {
        constructor(f: Framing) : this(
            f.center[0], f.center[1], f.center[2],
            atan2(f.from[0], f.from[2]), atan2(f.from[1], hypot(f.from[0], f.from[2])),
            f.height, f.width,
        )

        fun toward(to: View, t: Float) = View(
            mix(x, to.x, t), mix(y, to.y, t), mix(z, to.z, t),
            yaw + atan2(sin(to.yaw - yaw), cos(to.yaw - yaw)) * t, mix(pitch, to.pitch, t),
            mix(height, to.height, t), mix(width, to.width, t), mix(zoom, to.zoom, t),
        )
    }

    private class Move(val from: View, val to: View, var time: Float = 0f)

    private var view: View? = null
    private var first: View? = null
    private var overview: View? = null
    private var bounds: List<FloatArray>? = null
    private var move: Move? = null
    private var close = false
    val moving get() = move != null

    /** From the target to the camera, one unit long. */
    val direction = floatArrayOf(0f, 0f, 1f)
    val right = floatArrayOf(1f, 0f, 0f)
    var up = floatArrayOf(0f, 1f, 0f)
        private set
    val target = FloatArray(3)
    val eye = FloatArray(3)
    var distance = 1f
        private set

    fun show(framing: Framing, bounds: List<FloatArray>?) {
        view = View(framing)
        first = view
        overview = view
        this.bounds = bounds
        move = null
        close = false
    }

    /** Looks at one part of the body, or at all of it again. */
    fun look(guide: Framing?, mistake: Boolean, jump: Boolean) {
        val now = view ?: return
        if (!close) overview = now
        close = mistake
        val to = guide?.let(::View) ?: overview ?: return
        move = if (jump) null else Move(now, to)
        if (jump) view = to
    }

    fun drag(yaw: Float, pitch: Float) {
        move = null
        view = view?.let { it.copy(yaw = it.yaw - yaw, pitch = (it.pitch + pitch).coerceIn(-1.56f, 1.56f)) }
    }

    fun zoom(by: Float) {
        move = null
        view = view?.let { it.copy(zoom = (it.zoom * by).coerceIn(0.4f, 4f)) }
    }

    fun tick(dt: Float) {
        val move = move ?: return
        move.time += dt
        val t = min(1f, move.time / 0.44f)
        view = move.from.toward(move.to, ease(t))
        if (t == 1f) this.move = null
    }

    /** Works out the place of the camera for a picture that is [ratio] times as high as it is wide. */
    fun place(ratio: Float) {
        val v = view ?: return
        direction[0] = sin(v.yaw) * cos(v.pitch)
        direction[1] = sin(v.pitch)
        direction[2] = cos(v.yaw) * cos(v.pitch)
        right[0] = cos(v.yaw)
        right[2] = -sin(v.yaw)
        up = cross(direction, right)
        target[0] = v.x
        target[1] = v.y
        target[2] = v.z
        var height = max(v.height, v.width * ratio)
        // The first view was framed by hand. After a turn, the whole exercise has to fit.
        val bounds = bounds
        val first = first
        if (!close && bounds != null && first != null) {
            fun extent(axis: FloatArray) = (0..2).sumOf { abs(axis[it]) * (bounds[1][it] - bounds[0][it]).toDouble() }.toFloat()
            val turn = ease(min(1f, 3 * hypot(sin((v.yaw - first.yaw) / 2), sin((v.pitch - first.pitch) / 2))))
            for (i in 0..2) target[i] = mix(target[i], (bounds[0][i] + bounds[1][i]) / 2, turn)
            height += max(0f, max(extent(right) * ratio, extent(up)) + 0.18f - height) * turn
        }
        distance = height / (2 * SLOPE * v.zoom)
        for (i in 0..2) eye[i] = target[i] + direction[i] * distance
    }

    companion object {
        /** Half of the height of the picture, one metre away. The camera sees six degrees. */
        val SLOPE = tan(PI.toFloat() / 60)
    }
}
