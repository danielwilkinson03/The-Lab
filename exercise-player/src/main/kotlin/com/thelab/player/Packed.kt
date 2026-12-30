package com.thelab.player

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/*
 * The files in the app hold the numbers of TalktoFit 3D Exercises in fewer bytes. This turns them back into what the
 * player expects. `exercise-demos/make_demos.py` writes them, so change both together.
 */

private const val RAW = 0
private const val POSES = 1
private const val NUMBERS = 2
private const val SHORTS = 3
private const val NORMALS = 4
private const val LIKE = 5

/** The header, and all sections at the places it names. [other] reads a file that this one differs a little from. */
internal fun unpacked(bytes: ByteArray, other: (name: String) -> ByteArray?): Pair<String, ByteArray> = try {
    val file = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    if (file.remaining() < 8 || String(bytes, 0, 4, Charsets.ISO_8859_1) != "LAB1") throw IOException("Not a demo")
    file.position(4)
    val text = ByteArray(file.count(file.getInt())).also(file::get).decodeToString()
    val json = JSONObject(text)
    val layout = json.getJSONObject("layout")
    val places = layout.keys().asSequence().map { key -> layout.getJSONArray(key).let { it.getInt(0) to it.getInt(1) } }.sortedBy { it.first }.toList()
    val size = places.maxOfOrNull { (start, size) -> start.toLong() + size } ?: 0
    if (places.any { it.first < 0 || it.second < 0 } || size > MOST) throw IOException("Damaged header")
    val out = ByteBuffer.allocate(size.toInt()).order(ByteOrder.LITTLE_ENDIAN)
    val like = if (json.has("like")) other(json.getString("like")) else null
    for ((start, length) in places) {
        val end = file.count(file.getInt()).let { file.position() + it }
        val kind = file.get().toInt()
        val stride = file.getShort().toInt() and 0xffff
        out.limit(start + length).position(start)
        when (kind) {
            RAW -> out.put(bytes, file.position(), length)
            POSES -> poses(file, out, length, stride)
            NUMBERS -> numbers(file, length / 4, stride).forEach(out::putFloat)
            SHORTS -> for (value in steps(file, length / 2, 1)) out.putShort(value.toShort())
            NORMALS -> {
                val at = file.position()
                for (i in 0..<length / 12) for (c in 0..2) out.putFloat(bytes[at + c * (length / 12) + i] / 127f)
            }
            LIKE -> {
                val base = like ?: throw IOException("Missing the file it is like")
                for (i in 0..<length) out.put((bytes[file.position() + i].toInt() xor base[start + i].toInt()).toByte())
            }
            else -> throw IOException("Unknown kind $kind")
        }
        file.position(end)
    }
    text to out.array()
} catch (error: JSONException) {
    throw IOException("Damaged header", error)
} catch (error: RuntimeException) {
    throw IOException("The file is damaged", error)
}

/** No file in the app comes near this. A damaged one must not take all memory. */
private const val MOST = 64_000_000L

private fun ByteBuffer.count(size: Int) = if (size in 0..remaining()) size else throw IOException("The file is cut short")

/** Steps from one row to the next, column by column: first all low bytes, then all high ones. */
private fun steps(file: ByteBuffer, count: Int, stride: Int): IntArray {
    val low = file.position()
    file.position(low + 2 * count)
    val out = IntArray(count)
    val rows = count / stride
    for (c in 0..<stride) {
        var value = 0
        for (r in 0..<rows) {
            val i = low + c * rows + r
            value = (value + (file.get(i).toInt() and 0xff) + ((file.get(i + count).toInt() and 0xff) shl 8)) and 0xffff
            out[r * stride + c] = value
        }
    }
    return out
}

private fun numbers(file: ByteBuffer, count: Int, stride: Int): FloatArray {
    val low = FloatArray(stride) { file.getFloat() }
    val step = FloatArray(stride) { file.getFloat() }
    val steps = steps(file, count, stride)
    return FloatArray(count) { low[it % stride] + steps[it] * step[it % stride] }
}

/** Each joint is a turn of four numbers and a place of three. The player wants a matrix of three rows. */
private fun poses(file: ByteBuffer, out: ByteBuffer, length: Int, joints: Int) {
    val count = length / 48
    val turns = steps(file, 4 * count, 4 * joints)
    val places = numbers(file, 3 * count, 3 * joints)
    val turn = Quaternion()
    for (i in 0..<count) {
        fun part(k: Int) = turns[4 * i + k].toShort() / 32767f
        turn.set(part(0), part(1), part(2), part(3)).normalize()
        val (x, y, z, w) = listOf(turn.x, turn.y, turn.z, turn.w)
        out.putFloat(1 - 2 * (y * y + z * z)).putFloat(2 * (x * y - w * z)).putFloat(2 * (x * z + w * y)).putFloat(places[3 * i])
        out.putFloat(2 * (x * y + w * z)).putFloat(1 - 2 * (x * x + z * z)).putFloat(2 * (y * z - w * x)).putFloat(places[3 * i + 1])
        out.putFloat(2 * (x * z - w * y)).putFloat(2 * (y * z + w * x)).putFloat(1 - 2 * (x * x + y * y)).putFloat(places[3 * i + 2])
    }
}
