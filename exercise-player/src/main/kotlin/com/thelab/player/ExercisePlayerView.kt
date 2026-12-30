package com.thelab.player

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.SurfaceHolder
import android.view.ViewConfiguration
import java.util.concurrent.Executors
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import kotlin.math.abs

/** Plays one demo. See [ExercisePlayer]. */
internal class ExercisePlayerView(context: Context) : GLSurfaceView(context) {
    /** The demo is on screen. */
    var onReady: () -> Unit = {}
    var onError: (Exception) -> Unit = {}

    var playing = true
        set(value) {
            if (field == value) return
            field = value
            change { playback.playing = value }
        }
    var speed = 1f
        set(value) {
            if (field == value) return
            field = value
            change { playback.speed = value }
        }
    var look = PlayerLook()
        set(value) {
            if (field == value) return
            field = value
            change { look = value }
        }

    /** Moves the camera to a mistake and marks its place. Null goes back to the whole body and the right form. */
    var mistake: Demo.Mistake? = null
        set(value) {
            if (field == value) return
            field = value
            change { compare(value, wrong = true) }
        }

    private val stage = Stage(object : Stage.Events {
        private var shown: Scene? = null
        override fun onDrawn(scene: Scene?, frame: Int) {
            if (scene == null || scene === shown) return
            shown = scene
            post { onReady() }
        }

        override fun onFailed(error: Exception) {
            post { onError(error) }
        }

        override fun drawAgain() = requestRender()
    })
    private var request = 0
    private var loaded: String? = null
    private var picture: Picture? = null

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val by = detector.scaleFactor
            change { playback.camera.zoom(by) }
            return true
        }
    })
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var turning = false
    private var fromX = 0f
    private var fromY = 0f

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(::chooseConfig)
        preserveEGLContextOnPause = true
        setRenderer(stage)
        renderMode = RENDERMODE_WHEN_DIRTY
        change { playback.still = !ValueAnimator.areAnimatorsEnabled() }
    }

    /** Loads a demo and starts it, unless it is on already. A second call replaces the first. */
    fun load(demo: Demo, demos: Demos) {
        if (loaded == demo.clip) return
        loaded = demo.clip
        val id = ++request
        val known = picture
        LOADER.execute {
            try {
                val scene = Scene(demos.files(demo.clip), known ?: Picture.decode(demos.skin()), demo.muscles.map { 0.8f * it.share })
                post {
                    if (id != request) return@post
                    picture = scene.picture
                    change { show(scene) }
                }
            } catch (error: Exception) {
                post { if (id == request) onError(error) }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility") // A tap does nothing. The buttons are beside the player.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                turning = false
                fromX = event.x
                fromY = event.y
            }
            MotionEvent.ACTION_POINTER_DOWN -> hold()
            // The finger that stays may be another one, so go on from where it is.
            MotionEvent.ACTION_POINTER_UP -> {
                val stays = if (event.actionIndex == 0) 1 else 0
                fromX = event.getX(stays)
                fromY = event.getY(stays)
            }
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1) {
                val x = event.x - fromX
                val y = event.y - fromY
                // Up or down is for the page around the player. To the side, the body turns and then follows the finger.
                if (!turning && abs(x) > slop && abs(x) > abs(y)) hold()
                if (turning) {
                    val turn = 0.013f / resources.displayMetrics.density
                    change { playback.camera.drag(yaw = x * turn, pitch = y * turn) }
                    fromX = event.x
                    fromY = event.y
                }
            }
        }
        return true
    }

    /** From here on, the touch is for the body and not for the page. */
    private fun hold() {
        turning = true
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        super.surfaceChanged(holder, format, width, height)
        // The clips have 30 frames per second. A screen with 120 would only use up the battery.
        holder.surface.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
    }

    private fun change(what: Stage.() -> Unit) {
        queueEvent { stage.what() }
        requestRender()
    }

    private companion object {
        val LOADER = Executors.newSingleThreadExecutor { Thread(it, "ExercisePlayer").apply { isDaemon = true } }

        /** With smooth edges if the phone can do it. */
        fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
            for (samples in listOf(4, 2, 0)) {
                val wish = intArrayOf(
                    EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_DEPTH_SIZE, 24,
                    EGL10.EGL_RENDERABLE_TYPE, 0x40, // OpenGL ES 3
                    EGL10.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL10.EGL_SAMPLES, samples,
                    EGL10.EGL_NONE,
                )
                val found = arrayOfNulls<EGLConfig>(1)
                val count = IntArray(1)
                if (egl.eglChooseConfig(display, wish, found, 1, count) && count[0] > 0) return found[0]!!
            }
            throw IllegalArgumentException("This phone has no OpenGL ES 3")
        }
    }
}
