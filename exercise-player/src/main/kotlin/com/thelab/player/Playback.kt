package com.thelab.player

import kotlin.math.min

/** What is on the stage at this moment. It knows nothing about Android or OpenGL. */
internal class Playback {
    private class Change(val from: Map<String, Float>, val to: String, var time: Float = 0f)

    val camera = Camera()
    var skin: Skin? = null
        private set
    var playing = true
    var speed = 1f

    /** No blending and no moving camera, for people who switched animations off. */
    var still = false
    var weights = GOOD
        private set
    var mistake: Demo.Mistake? = null
        private set
    var wrong = false
        private set
    private var clock = 0f
    private var change: Change? = null
    private val form get() = mistake?.id?.takeIf { wrong } ?: "good"

    val frame get() = clock.toInt()

    /** The next picture will be another one. */
    val active get() = skin != null && (playing || change != null || camera.moving)

    fun show(skin: Skin) {
        this.skin = skin
        clock = 0f
        change = null
        weights = mapOf(form to 1f)
        skin.header.camera?.let { camera.show(it, skin.header.bounds) }
        if (mistake != null) camera.look(guide(), mistake = true, jump = true)
    }

    fun seek(frame: Int) {
        clock = frame.coerceIn(0, (skin?.frames ?: 1) - 1).toFloat()
    }

    /** With [wrong] false, the camera stays at the mistake and the body shows the good form. */
    fun compare(mistake: Demo.Mistake?, wrong: Boolean) {
        val moved = mistake?.id != this.mistake?.id
        this.mistake = mistake
        this.wrong = mistake != null && wrong
        if (skin == null) return
        when {
            still -> {
                weights = mapOf(form to 1f)
                change = null
            }
            weights[form] == 1f -> change = null
            else -> change = Change(weights, form)
        }
        if (moved) camera.look(guide(), mistake != null, jump = still)
    }

    fun guide() = mistake?.let { skin?.header?.guides?.get(it.id) }

    /** Moves on by [dt] seconds. True if the body has to be posed again. */
    fun tick(dt: Float): Boolean {
        val skin = skin ?: return false
        val before = frame
        val changing = change
        if (changing != null) {
            changing.time += dt
            val t = ease(min(1f, changing.time / 0.6f))
            weights = if (t >= 1) mapOf(changing.to to 1f) else {
                changing.from.mapValues { it.value * (1 - t) }.toMutableMap().also { it[changing.to] = (it[changing.to] ?: 0f) + t }
            }
            if (t >= 1) change = null
        }
        camera.tick(dt)
        if (playing) {
            val rush = if (skin.rushes) weights["tempo"] ?: 0f else 0f
            clock = (clock + dt * skin.header.fps * speed * (1 + rush)) % skin.frames
        }
        return changing != null || before != frame
    }
}
