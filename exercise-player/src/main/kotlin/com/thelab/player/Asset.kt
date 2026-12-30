package com.thelab.player

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class Framing(json: JSONObject) {
    val center = json.getJSONArray("center").floats()
    val from = json.getJSONArray("from").floats()
    val height = json.getDouble("height").toFloat()
    val width = json.getDouble("width").toFloat()
    val radius = json.optDouble("radius", 0.0).toFloat()
}

/** A machine that stands still: position, and turn as a quaternion. */
internal class Piece(json: JSONArray) {
    val name: String = json.getString(0)
    val place = FloatArray(7) { json.getDouble(it + 1).toFloat() }
}

/** See docs/FORMAT.md. */
internal class Header(json: JSONObject) {
    val layout = json.getJSONObject("layout").map { getJSONArray(it).ints() }
    val counts = json.getJSONArray("counts").ints()
    val colors = json.getJSONArray("colors").ints()
    val joints = json.optJSONArray("joints")?.strings().orEmpty()

    // The rest is only in clips.
    val rig: String = json.optString("rig")
    val fps = json.optInt("fps", 30)
    val paths = json.optJSONObject("paths")?.map { getString(it) }.orEmpty()
    val timings = json.optJSONObject("timings")?.map { getString(it) }.orEmpty()
    val offsets = json.optJSONArray("offsets")?.strings().orEmpty()
    val overheadSwitch = json.text("overheadSwitch")
    val prop = json.text("prop")
    val propJoints = json.optJSONArray("propJoints")?.strings().orEmpty()
    val stationary = json.text("stationary")
    val pieces = json.optJSONArray("pieces")?.let { list -> List(list.length()) { Piece(list.getJSONArray(it)) } }.orEmpty()

    /** Machine parts that move as they are. Their places are in the section "<path>Rigid". */
    val rigid = json.optJSONArray("rigid")?.strings().orEmpty()

    /** Height of a water surface. */
    val water = if (json.has("water")) json.getDouble("water").toFloat() else null
    val parts = json.optJSONArray("parts")?.arrays().orEmpty()
    val shadows = json.optJSONArray("shadows")?.arrays().orEmpty()
    val bounds = json.optJSONArray("bounds")?.arrays()
    val camera = json.optJSONObject("camera")?.let(::Framing)
    val guides = json.optJSONObject("guides")?.map { Framing(getJSONObject(it)) }.orEmpty()
}

internal class Asset private constructor(val header: Header, private val bytes: ByteArray) {
    operator fun contains(key: String) = key in header.layout

    fun floats(key: String): FloatArray {
        val part = section(key, 4).asFloatBuffer()
        return FloatArray(part.remaining()).also(part::get)
    }

    /** Numbers of two bytes without a sign. */
    fun shorts(key: String): IntArray {
        val part = section(key, 2).asShortBuffer()
        return IntArray(part.remaining()) { part[it].toInt() and 0xffff }
    }

    fun bytes(key: String): ByteArray {
        val part = section(key, 1)
        return ByteArray(part.remaining()).also(part::get)
    }

    private fun section(key: String, unit: Int): ByteBuffer {
        val (offset, size) = header.layout[key] ?: throw IOException("Missing section \"$key\"")
        if (offset < 0 || size < 0 || size % unit != 0 || offset.toLong() + size > bytes.size) {
            throw IOException("Damaged section \"$key\"")
        }
        return ByteBuffer.wrap(bytes, offset, size).slice().order(ByteOrder.LITTLE_ENDIAN)
    }

    companion object {
        /** Any of the files, once [unpacked] has turned it back into its header and its numbers. */
        fun of(json: String, payload: ByteArray) = Asset(header(json), payload)

        private fun header(json: String) = try {
            Header(JSONObject(json)).also { require(it.counts.size == it.colors.size && it.layout.values.all { span -> span.size == 2 }) }
        } catch (error: JSONException) {
            throw IOException("Damaged header", error)
        } catch (error: IllegalArgumentException) {
            throw IOException("Damaged header", error)
        }
    }
}

internal fun JSONArray.objects() = List(length()) { getJSONObject(it) }
private fun JSONArray.arrays() = List(length()) { getJSONArray(it).floats() }
private fun JSONArray.strings() = List(length()) { getString(it) }
private fun JSONArray.ints() = IntArray(length()) { getInt(it) }
private fun JSONArray.floats() = FloatArray(length()) { getDouble(it).toFloat() }
private fun JSONObject.text(key: String) = if (has(key)) getString(key) else null
private fun <T> JSONObject.map(value: JSONObject.(String) -> T) = keys().asSequence().associateWith { value(it) }
