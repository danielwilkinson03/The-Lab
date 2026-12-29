package com.thelab.player

import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/** Everything that is needed to draw a clip, ready to go to the graphics card. */
internal class Scene(files: ClipFiles, val picture: Picture, val opacity: List<Float>) {
    val skin = Skin(files.clip, files.rig)
    val equipment = files.equipment
    val shadows = skin.header.shadows.takeIf { it.isNotEmpty() && skin.header.water == null }?.let(Picture::shadows)
}

/** Draws the exercise. All of it, and [playback] too, belongs to the thread of OpenGL. */
internal class Stage(private val events: Events) : GLSurfaceView.Renderer {
    interface Events {
        fun onDrawn(scene: Scene?, frame: Int)
        fun onFailed(error: Exception)
        fun drawAgain()
    }

    private class Kit {
        val body = Body.Kit()
        val skin = Program(Shaders.BODY, Shaders.BODY_COLOR)
        val solid = Program(Shaders.SOLID, Shaders.SOLID_COLOR)
        val backdrop = Program(Shaders.COVER, Shaders.BACKDROP)
        val floor = Program(Shaders.FLOOR, Shaders.SHADOWS)
        val water = Program(Shaders.WATER, Shaders.WATER_COLOR)
    }

    private class Loaded(val scene: Scene, kit: Kit) {
        val body = Body(scene.skin, scene.picture, kit.body)
        private val header = scene.skin.header
        private val equipment = scene.equipment.mapValues { Equipment(it.value) }
        val prop = header.prop?.let(equipment::getValue)

        /** What stands still, and where. */
        val still = listOfNotNull(header.stationary?.let { equipment.getValue(it) to Place() }) +
            header.pieces.map { equipment.getValue(it.name) to Place().apply { set(it.place) } }

        /** Machine parts that move. */
        val machine = header.rigid.map { equipment.getValue(it) to Place() }
        val hands = scene.skin.propJoints.map { Place() }.ifEmpty { listOf(Place()) }
        val parts = Parts(header)
        val shadows = scene.shadows?.upload() ?: 0

        fun release() {
            body.release()
            equipment.values.forEach(Equipment::release)
            parts.release()
            glDeleteTextures(1, intArrayOf(shadows), 0)
        }
    }

    val playback = Playback()
    var look = PlayerLook()
    private var scene: Scene? = null
    private var loaded: Loaded? = null
    private var kit: Kit? = null
    private var posed = false
    private var painted = false

    /** The paint marks a mistake, not the muscles. */
    private var marked = false
    private var last = 0L
    private var width = 1
    private var height = 1
    private val ratio get() = height.toFloat() / width
    private val camera = FloatArray(16)

    fun show(scene: Scene) {
        this.scene = scene
        playback.show(scene.skin)
        posed = false
        painted = false
    }

    fun seek(frame: Int) {
        playback.seek(frame)
        posed = false
    }

    fun compare(mistake: Demo.Mistake?, wrong: Boolean) {
        playback.compare(mistake, wrong)
        posed = false
        painted = false
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // Whatever was on the graphics card is gone.
        loaded = null
        kit = null
        last = 0
        attempt { kit = Kit() }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        this.width = max(1, width)
        this.height = max(1, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val kit = kit ?: return
        attempt {
            val now = System.nanoTime()
            // A player that was away must not jump ahead when it comes back.
            val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceIn(0f, 1 / 12f)
            if (playback.tick(dt)) posed = false
            if (loaded?.scene !== scene) {
                loaded?.release()
                loaded = null
                loaded = scene?.let { Loaded(it, kit) }
                posed = false
                painted = false
            }
            draw(kit)
            events.onDrawn(loaded?.scene, playback.frame)
            last = if (playback.active) now else 0
            if (playback.active) events.drawAgain()
        }
    }

    private fun draw(kit: Kit) {
        val loaded = loaded
        if (loaded != null) prepare(loaded)

        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glViewport(0, 0, width, height)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        glDisable(GL_CULL_FACE)
        glDisable(GL_BLEND)
        glDisable(GL_DEPTH_TEST)
        glUseProgram(kit.backdrop.id)
        kit.backdrop.color("uColor", look.backdrop, linear = false)
        glBindVertexArray(kit.body.empty)
        glDrawArrays(GL_TRIANGLES, 0, 3)
        if (loaded == null) return

        aim()
        val header = loaded.scene.skin.header
        glEnable(GL_BLEND)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        glUseProgram(kit.floor.id)
        glUniformMatrix4fv(kit.floor["uCamera"], 1, false, camera, 0)
        if (loaded.shadows != 0) {
            kit.floor.texture("uShadows", 0, loaded.shadows)
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        }

        glEnable(GL_DEPTH_TEST)
        light(kit.skin)
        kit.skin.color("uColor", look.body)
        kit.skin.color("uTint", if (!marked) look.accent else if (playback.wrong) BAD else GOOD)
        glUniform1f(kit.skin["uGain"], if (marked) 0.82f + 0.42f * pulse(loaded.scene.skin) else 1f)
        glUniform1f(kit.skin["uMost"], if (marked) 0.9f else 0.8f)
        loaded.body.draw(kit.skin)

        light(kit.solid)
        glUniform1f(kit.solid["uAlpha"], 1f)
        for ((thing, place) in loaded.still + loaded.machine) thing.draw(kit.solid, place)
        loaded.prop?.let { prop -> loaded.hands.forEach { prop.draw(kit.solid, it) } }
        loaded.parts.draw(kit.solid, playback.guide()?.center, playback.camera.direction)
        header.water?.let { height ->
            // See-through, so the body stays visible above and below it.
            glUseProgram(kit.water.id)
            glUniformMatrix4fv(kit.water["uCamera"], 1, false, camera, 0)
            glUniform1f(kit.water["uHeight"], height)
            glDepthMask(false)
            glBindVertexArray(kit.body.empty)
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
            glDepthMask(true)
        }
    }

    private fun prepare(loaded: Loaded) {
        val skin = loaded.scene.skin
        if (!posed) {
            skin.pose(playback.frame, playback.weights)
            loaded.body.update()
            loaded.parts.update(skin.ends)
            loaded.machine.forEachIndexed { i, (_, place) -> place.set(skin.places, 7 * i) }
            if (skin.propJoints.isEmpty()) skin.bar.copyInto(loaded.hands[0].move)
            else skin.propJoints.forEachIndexed { i, joint -> skin.hold(joint, loaded.hands[i].move, loaded.hands[i].turn) }
            posed = true
        }
        if (!painted) {
            val guide = playback.guide()
            val spot = if (guide != null && guide.radius > 0) {
                skin.bend()
                paintSpot(skin, playback.mistake!!.region, guide.radius)
            } else null
            loaded.body.paint(spot ?: paintMuscles(skin, loaded.scene.opacity))
            marked = spot != null
            painted = true
        }
    }

    private fun pulse(skin: Skin) =
        if (playback.still) 0.55f else 0.5f + 0.5f * sin(playback.frame.toFloat() / skin.frames * 8 * PI.toFloat())

    private fun aim() {
        val c = playback.camera
        c.place(ratio)
        val near = max(0.1f, c.distance - 8)
        val far = c.distance + 8
        val lens = FloatArray(16)
        val top = near * Camera.SLOPE
        Matrix.frustumM(lens, 0, -top / ratio, top / ratio, -top, top, near, far)
        val view = FloatArray(16)
        Matrix.setLookAtM(view, 0, c.eye[0], c.eye[1], c.eye[2], c.target[0], c.target[1], c.target[2], c.up[0], c.up[1], c.up[2])
        Matrix.multiplyMM(camera, 0, lens, 0, view, 0)
    }

    private fun light(program: Program) {
        glUseProgram(program.id)
        glUniformMatrix4fv(program["uCamera"], 1, false, camera, 0)
        glUniform3fv(program["uEye"], 1, playback.camera.eye, 0)
        program.color("uRim", look.rim)
    }

    private fun attempt(work: () -> Unit) {
        try {
            work()
        } catch (error: RuntimeException) {
            // Without this, a phone with a broken driver would close the app.
            kit = null
            events.onFailed(error)
        }
    }

    private companion object {
        const val GOOD = 0x03d173
        const val BAD = 0xff2417
    }
}
