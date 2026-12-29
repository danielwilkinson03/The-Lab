package com.thelab.player

import java.io.IOException
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt

internal val GOOD = mapOf("good" to 1f)

/**
 * The body of one clip. [pose] places the joints and the equipment for a frame.
 *
 * The graphics card moves the vertices after that, see [Shaders]. [bend] does the same here, for the few
 * things that need the vertices: the mark on a mistake, and the tests.
 */
internal class Skin(val clip: Asset, rig: Asset) {
    private class Joint(
        val name: String,
        /** Turning point for blends. Null for joints that blend as plain matrices. */
        var pivot: FloatArray?,
        val rest: Quaternion,
        val origin: FloatArray,
    )

    private class Path(val samples: FloatArray, val keys: Int, val bar: FloatArray?, val parts: FloatArray?, val places: FloatArray?)

    val header = clip.header
    val jointCount = rig.header.joints.size
    private val joints = rig.header.joints.map { joint(it, header.rig, torso = "spine" in rig.header.joints) }
    val propJoints = header.propJoints.map { name ->
        val index = rig.header.joints.indexOf(name)
        if (index < 0) throw IOException("Unknown joint \"$name\"")
        joints[index].pivot = joints[index].pivot ?: FloatArray(3)
        index
    }

    private val depth = clip.floats("depth")
    private val timings = header.timings.mapValues { clip.floats(it.value) }
    val frames = depth.size

    /** Both ends of every moving part, six numbers each. */
    val ends = FloatArray(6 * header.parts.count { it.size == 4 })

    /** Position and turn of every moving machine part, seven numbers each. */
    val places = FloatArray(7 * header.rigid.size)

    /** Position of the bar, for clips with one bar. */
    val bar = FloatArray(3)
    private val paths = header.paths.mapValues { (_, key) ->
        val samples = clip.floats(key)
        val keys = samples.size / (12 * jointCount)
        if (keys < 2 || samples.size != 12 * jointCount * keys) throw IOException("Damaged path \"$key\"")
        val bar = if (header.prop != null && propJoints.isEmpty()) clip.floats(key + "Bar") else null
        val parts = if (ends.isNotEmpty()) clip.floats(key + "Parts") else null
        val places = if (places.isNotEmpty()) clip.floats(key + "Rigid") else null
        if (bar != null && bar.size != 3 * keys || parts != null && parts.size != ends.size * keys ||
            places != null && places.size != this.places.size * keys
        ) {
            throw IOException("Damaged equipment of \"$key\"")
        }
        Path(samples, keys, bar, parts, places)
    }
    private val good = paths["good"] ?: throw IOException("The clip has no good form")

    // From no offset, over the steps in between, to the whole offset.
    private val ramps = header.offsets.associateWith { mode ->
        val end = clip.floats(mode)
        FloatArray(end.size) + (if (mode + "Ramp" in clip) clip.floats(mode + "Ramp") else FloatArray(0)) + end
    }

    /** A 3x4 matrix per joint, row by row. */
    val now = FloatArray(12 * jointCount)

    /** The same as dual quaternions, which keep the shoulder and elbow round. */
    val real = FloatArray(4 * jointCount)
    val dual = FloatArray(4 * jointCount)

    val spans = rig.bytes("spans")
    val bones = rig.bytes("bones")
    val bind = rig.floats("bind")
    val rest = FloatArray(3 * spans.size)

    /** Vertices that use dual quaternions. */
    val arm = BooleanArray(spans.size)

    /** For every drawn vertex, the vertex of the seamless skin below it. */
    val weld = rig.shorts("weld")
    val uv = rig.shorts("uv")

    /** Drawn triangles, with those of each muscle group together. */
    val indices: IntArray

    /** The same triangles on the seamless skin. */
    val triangles: IntArray

    /** Vertices of the seamless skin, three numbers each. Only right after [bend]. */
    val points = FloatArray(3 * spans.size)
    val normals = FloatArray(3 * spans.size)

    /** Forms this clip can show. */
    val modes = header.paths.keys + header.offsets + header.timings.keys

    /** A "tempo" mistake without its own timing is the good form at double speed. */
    val rushes = "tempo" in paths && "tempo" !in timings

    private val qa = Quaternion()
    private val qb = Quaternion()
    private val va = FloatArray(3)
    private val vb = FloatArray(3)
    private val scratch = FloatArray(12)

    init {
        if (bind.size != 4 * bones.size || spans.sumOf { it.toInt() } != bones.size || bones.any { it !in 0..<jointCount } ||
            weld.any { it >= spans.size } || uv.size != 2 * weld.size || frames == 0 || timings.values.any { it.size != frames } ||
            ramps.values.any { it.size % now.size != 0 }
        ) throw IOException("The clip does not fit its rig")

        var c = 0
        for (i in spans.indices) repeat(spans[i].toInt()) {
            val joint = joints[bones[c].toInt()]
            val w = bind[4 * c + 3]
            bind.copyInto(va, 0, 4 * c, 4 * c + 3)
            joint.rest.turn(va)
            for (k in 0..2) rest[3 * i + k] += va[k] + w * joint.origin[k]
            if (spans[i] > 1 && w > 0 && (joint.name.startsWith("upper") || joint.name.startsWith("fore"))) arm[i] = true
            c++
        }

        val source = rig.shorts("indices")
        val faces = clip.shorts("faces")
        val used = BooleanArray(source.size / 3)
        for (face in faces) {
            if (face >= used.size || used[face]) throw IOException("Damaged muscle groups")
            used[face] = true
        }
        if (header.counts.sum() != source.size || header.counts.drop(1).sum() != 3 * faces.size) throw IOException("Damaged muscle groups")
        val order = used.indices.filter { !used[it] } + faces.asList()
        indices = IntArray(source.size) { source[3 * order[it / 3] + it % 3] }
        if (indices.any { it >= weld.size }) throw IOException("Damaged rig")
        triangles = IntArray(indices.size) { weld[indices[it]] }
    }

    fun pose(frame: Int, weights: Map<String, Float> = GOOD) {
        now.fill(0f)
        ends.fill(0f)
        places.fill(0f)
        bar.fill(0f)
        var total = 0f
        for ((mode, weight) in weights) {
            if (weight <= 0) continue
            val path = paths[mode] ?: good
            val x = depthAt(mode, frame, weights) * (path.keys - 1)
            val key = min(floor(x).toInt(), path.keys - 2)
            val t = x - key
            for (i in joints.indices) {
                val a = now.size * key + 12 * i
                val b = a + now.size
                val k = 12 * i
                val pivot = joints[i].pivot
                if (pivot == null) {
                    for (c in 0..<12) now[k + c] += weight * mix(path.samples[a + c], path.samples[b + c], t)
                } else if (total == 0f) {
                    blend(path.samples, a, path.samples, b, t, pivot, now, k)
                } else {
                    blend(path.samples, a, path.samples, b, t, pivot, scratch, 0)
                    blend(now, k, scratch, 0, weight / (total + weight), pivot, now, k)
                }
            }
            total += weight
            if (path.bar != null) for (c in 0..2) bar[c] += weight * mix(path.bar[3 * key + c], path.bar[3 * key + 3 + c], t)
            if (path.parts != null) {
                val start = ends.size * key
                for (c in ends.indices) ends[c] += weight * mix(path.parts[start + c], path.parts[start + ends.size + c], t)
            }
            if (path.places != null) {
                val start = places.size * key
                for (c in places.indices) places[c] += weight * mix(path.places[start + c], path.places[start + places.size + c], t)
            }
            ramps[mode]?.let { ramp ->
                val steps = ramp.size / now.size - 1
                val progress = weight * steps
                val step = min(progress.toInt(), steps - 1)
                for (c in now.indices) now[c] += mix(ramp[step * now.size + c], ramp[(step + 1) * now.size + c], progress - step)
            }
        }
        for (i in joints.indices) {
            val k = 12 * i
            qa.fromMatrix(now, k).multiply(qb.set(joints[i].rest).conjugate())
            joints[i].origin.copyInto(va)
            qa.turn(va)
            for (c in 0..2) va[c] = (now[k + 4 * c + 3] - va[c]) / 2
            qb.set(va[0], va[1], va[2], 0f).multiply(qa)
            real.put(4 * i, qa)
            dual.put(4 * i, qb)
        }
    }

    /** Where a hand holds its dumbbell. */
    fun hold(joint: Int, position: FloatArray, turn: Quaternion) {
        for (c in 0..2) position[c] = now[12 * joint + 4 * c + 3]
        turn.fromMatrix(now, 12 * joint)
    }

    fun bend() {
        var c = 0
        for (i in spans.indices) {
            val end = c + spans[i]
            var x = 0f
            var y = 0f
            var z = 0f
            if (arm[i]) {
                qa.set(0f, 0f, 0f, 0f)
                qb.set(0f, 0f, 0f, 0f)
                while (c < end) {
                    val b = 4 * bones[c]
                    var w = bind[4 * c + 3]
                    if (qa.x * real[b] + qa.y * real[b + 1] + qa.z * real[b + 2] + qa.w * real[b + 3] < 0) w = -w
                    qa.set(qa.x + w * real[b], qa.y + w * real[b + 1], qa.z + w * real[b + 2], qa.w + w * real[b + 3])
                    qb.set(qb.x + w * dual[b], qb.y + w * dual[b + 1], qb.z + w * dual[b + 2], qb.w + w * dual[b + 3])
                    c++
                }
                val s = 1 / sqrt(qa.x * qa.x + qa.y * qa.y + qa.z * qa.z + qa.w * qa.w).coerceAtLeast(1e-12f)
                qa.set(qa.x * s, qa.y * s, qa.z * s, qa.w * s)
                rest.copyInto(va, 0, 3 * i, 3 * i + 3)
                qa.turn(va)
                qb.set(qb.x * s, qb.y * s, qb.z * s, qb.w * s).multiply(qa.conjugate())
                x = va[0] + 2 * qb.x
                y = va[1] + 2 * qb.y
                z = va[2] + 2 * qb.z
            } else {
                while (c < end) {
                    val k = 12 * bones[c]
                    val bx = bind[4 * c]
                    val by = bind[4 * c + 1]
                    val bz = bind[4 * c + 2]
                    val w = bind[4 * c + 3]
                    x += now[k] * bx + now[k + 1] * by + now[k + 2] * bz + now[k + 3] * w
                    y += now[k + 4] * bx + now[k + 5] * by + now[k + 6] * bz + now[k + 7] * w
                    z += now[k + 8] * bx + now[k + 9] * by + now[k + 10] * bz + now[k + 11] * w
                    c++
                }
            }
            points[3 * i] = x
            points[3 * i + 1] = y
            points[3 * i + 2] = z
        }
        shade()
    }

    private fun shade() {
        val p = points
        val n = normals
        n.fill(0f)
        for (i in triangles.indices step 3) {
            val a = 3 * triangles[i]
            val b = 3 * triangles[i + 1]
            val c = 3 * triangles[i + 2]
            val ux = p[b] - p[a]
            val uy = p[b + 1] - p[a + 1]
            val uz = p[b + 2] - p[a + 2]
            val vx = p[c] - p[a]
            val vy = p[c + 1] - p[a + 1]
            val vz = p[c + 2] - p[a + 2]
            val x = uy * vz - uz * vy
            val y = uz * vx - ux * vz
            val z = ux * vy - uy * vx
            n[a] += x; n[a + 1] += y; n[a + 2] += z
            n[b] += x; n[b + 1] += y; n[b + 2] += z
            n[c] += x; n[c + 1] += y; n[c + 2] += z
        }
        for (i in n.indices step 3) {
            val s = 1 / sqrt(n[i] * n[i] + n[i + 1] * n[i + 1] + n[i + 2] * n[i + 2]).coerceAtLeast(1e-20f)
            n[i] *= s
            n[i + 1] *= s
            n[i + 2] *= s
        }
    }

    private fun depthAt(mode: String, frame: Int, weights: Map<String, Float>): Float {
        val value = (timings[mode] ?: depth)[frame]
        // Lift the bar clear of the head before it changes sides.
        val amount = header.overheadSwitch?.let(weights::get) ?: 0f
        if (amount <= 0 || amount >= 1) return value
        return value * (1 - ease(min(1f, min(amount, 1 - amount) / 0.29f)))
    }

    /** Blends around the joint centre. A plain blend of two rotations would make the limb thinner. */
    private fun blend(a: FloatArray, i: Int, b: FloatArray, j: Int, t: Float, pivot: FloatArray, out: FloatArray, k: Int) {
        if (t <= 0) return a.copyInto(out, k, i, i + 12).let {}
        if (t >= 1) return b.copyInto(out, k, j, j + 12).let {}
        for (r in 0..2) {
            vb[r] = mix(row(a, i + 4 * r, pivot), row(b, j + 4 * r, pivot), t)
        }
        qa.fromMatrix(a, i).slerp(qb.fromMatrix(b, j), t)
        pivot.copyInto(va)
        qa.turn(va)
        val (x, y, z, w) = qa
        out[k] = 1 - 2 * (y * y + z * z)
        out[k + 1] = 2 * (x * y - w * z)
        out[k + 2] = 2 * (x * z + w * y)
        out[k + 3] = vb[0] - va[0]
        out[k + 4] = 2 * (x * y + w * z)
        out[k + 5] = 1 - 2 * (x * x + z * z)
        out[k + 6] = 2 * (y * z - w * x)
        out[k + 7] = vb[1] - va[1]
        out[k + 8] = 2 * (x * z - w * y)
        out[k + 9] = 2 * (y * z + w * x)
        out[k + 10] = 1 - 2 * (x * x + y * y)
        out[k + 11] = vb[2] - va[2]
    }

    private fun row(m: FloatArray, k: Int, p: FloatArray) = m[k] * p[0] + m[k + 1] * p[1] + m[k + 2] * p[2] + m[k + 3]

    private fun FloatArray.put(k: Int, q: Quaternion) {
        this[k] = q.x
        this[k + 1] = q.y
        this[k + 2] = q.z
        this[k + 3] = q.w
    }

    private operator fun Quaternion.component1() = x
    private operator fun Quaternion.component2() = y
    private operator fun Quaternion.component3() = z
    private operator fun Quaternion.component4() = w

    private companion object {
        fun joint(name: String, rig: String, torso: Boolean): Joint {
            val open = "-palm-" in rig
            val height = 1.82f
            val s = if (name.endsWith("L")) -1 else 1
            fun at(x: Float, y: Float, z: Float) = floatArrayOf(s * x * height, y * height, z * height)
            val rest = Quaternion()
            var origin = FloatArray(3)
            val pivot = when {
                name.startsWith("upper") -> at(0.106f, 0.782f, -0.029f)
                name.startsWith("fore") -> at(0.162f, 0.641f, -0.032f)
                name.startsWith("grip") -> {
                    // Hands are sculpted in their own axes, so they turn about their own origin.
                    val along = unit(s * (if (open) 0.38f else 0.35f), -1f, if (open) 0.12f else 0.1f)
                    val f = if (open) -1 else 1
                    val side = unit(along[1] * f, -along[0] * f, 0f)
                    val face = cross(side, along)
                    rest.fromMatrix(
                        floatArrayOf(side[0], along[0], face[0], 0f, side[1], along[1], face[1], 0f, side[2], along[2], face[2], 0f), 0,
                    )
                    val palm = floatArrayOf(0f, 0.09f, if (open) 0f else 0.015f)
                    rest.turn(palm)
                    val wrist = at(0.212f, 0.52f, -0.004f)
                    origin = FloatArray(3) { wrist[it] + palm[it] }
                    FloatArray(3)
                }
                else -> null
            }
            if (torso && (name == "spine" || name == "pelvis")) origin[1] = 0.6f * height
            return Joint(name, pivot, rest, origin)
        }
    }
}

internal fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
internal fun ease(t: Float) = t * t * (3 - 2 * t)
internal fun cross(a: FloatArray, b: FloatArray) =
    floatArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
internal fun unit(x: Float, y: Float, z: Float): FloatArray {
    val s = 1 / sqrt(x * x + y * y + z * z)
    return floatArrayOf(x * s, y * s, z * s)
}
