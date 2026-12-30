package com.thelab.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.pow

/** Every demo in the app, without drawing it. The simulated phone draws one, see `scripts/phone_check.py`. */
@RunWith(RobolectricTestRunner::class)
class DemosTest {
    private val folder = File("src/main/assets/demos")
    private val demos = Demos { File(folder, it).readBytes() }

    private fun demo(clip: String) = demos.all.values.first { it.clip == clip }
    private fun skin(clip: String) = demos.files(clip).let { Skin(it.clip, it.rig) }

    @Test
    fun everyDemoAndItsMistakesPlay() {
        val problems = demos.all.values.distinctBy { it.clip }.parallelStream().map { demo ->
            runCatching {
                val files = demos.files(demo.clip)
                val skin = Skin(files.clip, files.rig)
                check(skin.header.counts.size == demo.muscles.size + 1) { "has other muscles than the catalog" }
                check(demo.mistakes.isNotEmpty()) { "has no mistakes" }
                for (mistake in demo.mistakes) {
                    check(mistake.id in skin.modes) { "cannot show ${mistake.id}" }
                    check(mistake.id in skin.header.guides) { "has no view for ${mistake.id}" }
                }
                for (mode in listOf("good") + demo.mistakes.map { it.id }) {
                    skin.pose(skin.frames / 2, mapOf(mode to 1f))
                    skin.bend()
                    check((skin.points + skin.ends + skin.places).all { abs(it) < 6 }) { "falls apart in $mode" }
                }
                for ((name, thing) in files.equipment) {
                    val points = thing.floats("positions")
                    check(points.size == thing.floats("normals").size && thing.shorts("indices").all { 3 * it < points.size }) { "has a damaged $name" }
                }
            }.exceptionOrNull()?.let { "${demo.clip}: $it" }.orEmpty()
        }.filter(String::isNotEmpty).toList()
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun noFileIsLeftOver() {
        val clips = demos.all.values.map { it.clip }.toSet()
        assertEquals(clips.sorted(), File(folder, "clips").list()!!.map { it.removeSuffix(".bin") }.sorted())
    }

    /** The graphics card only gets these bytes, so a torn body would show here. */
    @Test
    fun whatIsDrawnIsTheMovedSkin() {
        val skin = skin("barbell-bench-press")
        skin.pose(20)
        skin.bend()
        val drawn = direct(Body.STRIDE * skin.weld.size)
        with(Body) { skin.fill(drawn) }
        for (i in skin.weld.indices) for (c in 0..2) {
            assertEquals(skin.points[3 * skin.weld[i] + c], drawn.getFloat(Body.STRIDE * i + 4 * c), 0f)
            assertEquals(skin.normals[3 * skin.weld[i] + c], drawn.get(Body.STRIDE * i + 12 + c) / 127f, 0.005f)
        }
        // No side of a triangle is longer than a hand.
        val p = skin.points
        fun length(a: Int, b: Int) = (0..2).sumOf { c -> (p[3 * a + c] - p[3 * b + c]).toDouble().pow(2) }
        assertTrue(skin.triangles.indices.all { i -> length(skin.triangles[i], skin.triangles[i - i % 3 + (i + 1) % 3]) < 0.1 * 0.1 })
    }

    @Test
    fun theBodyStaysTogetherWhenTheFormChanges() {
        val skin = skin("barbell-bench-press")
        skin.pose(20)
        skin.bend()
        val good = skin.points.copyOf()
        skin.pose(20, mapOf("good" to 0.999f, "flare" to 0.001f))
        skin.bend()
        val step = good.indices.maxOf { abs(good[it] - skin.points[it]) }
        assertTrue("$step", step > 0 && step < 0.002f)
    }

    @Test
    fun goesToAMistakeAndBack() {
        val demo = demo("barbell-bench-press")
        val playback = Playback().apply { show(skin(demo.clip)) }
        fun wait() = repeat(60) { playback.tick(1 / 60f) }
        playback.camera.place(1f)
        val far = playback.camera.distance
        playback.compare(demo.mistakes.first { it.id == "flare" }, wrong = true)
        wait()
        assertEquals(mapOf("flare" to 1f), playback.weights)
        playback.camera.place(1f)
        assertTrue(playback.camera.distance < far)
        playback.compare(null, wrong = true)
        wait()
        assertEquals(GOOD, playback.weights)
        playback.playing = false
        val frame = playback.frame
        wait()
        assertEquals(frame, playback.frame)
        assertTrue(!playback.active)
    }

    @Test
    fun aDamagedFileIsRefused() {
        val whole = File(folder, "clips/barbell-squat.bin").readBytes()
        for (bytes in listOf(ByteArray(0), "LAB1 but not really".toByteArray(), whole.copyOf(whole.size / 2), whole.copyOf(whole.size - 1))) {
            assertThrows(IOException::class.java) { unpacked(bytes) { null } }
        }
    }
}
