package com.thelab.player

import kotlin.math.asin
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How strongly each vertex of the seamless skin takes the muscle colour, from 0 to 1.
 * [opacity] has one number per muscle of the clip.
 */
internal fun paintMuscles(skin: Skin, opacity: List<Float>): FloatArray {
    val triangles = skin.triangles
    val weights = FloatArray(skin.spans.size)
    val share = FloatArray(skin.spans.size)
    var start = 0
    skin.header.counts.forEachIndexed { group, size ->
        val t = (opacity.getOrElse(group - 1) { 0f } / 0.8f).coerceIn(0f, 1f)
        // The shader fades with smoothstep. This is its inverse.
        val level = if (t == 0f) 0f else 0.5f - sin(asin(1 - 2 * t) / 3)
        for (i in start..<start + size) {
            weights[triangles[i]] += level
            share[triangles[i]]++
        }
        start += size
    }
    for (i in weights.indices) {
        share[i] = 1 / max(1f, share[i])
        weights[i] *= share[i]
    }
    // Spread along the skin only, so that a hand on the chest does not pick up its colour.
    val next = FloatArray(weights.size)
    repeat(6) {
        for (i in triangles.indices step 3) {
            val sum = (weights[triangles[i]] + weights[triangles[i + 1]] + weights[triangles[i + 2]]) / 3
            for (j in 0..2) next[triangles[i + j]] += sum
        }
        for (i in weights.indices) weights[i] = next[i] * share[i]
        next.fill(0f)
    }
    return weights
}

/** Fades out from the marked spot of a mistake, measured along the skin after [Skin.bend]. */
internal fun paintSpot(skin: Skin, region: String, radius: Float): FloatArray? {
    val p = skin.points
    val distance = FloatArray(skin.spans.size) { Float.POSITIVE_INFINITY }
    var frontier = listOf("L", "R").filter { region + it in skin.clip }.flatMap { skin.clip.shorts(region + it).asList() }
    if (frontier.isEmpty()) return null
    for (i in frontier) distance[i] = 0f
    val ring = Ring(skin)
    while (frontier.isNotEmpty()) {
        val next = ArrayList<Int>()
        for (a in frontier) for (k in ring.start[a]..<ring.start[a + 1]) {
            val b = ring.pairs[2 * k]
            val x = p[3 * a] - p[3 * b]
            val y = p[3 * a + 1] - p[3 * b + 1]
            val z = p[3 * a + 2] - p[3 * b + 2]
            val d = distance[a] + sqrt(x * x + y * y + z * z)
            if (d < radius && d < distance[b]) {
                distance[b] = d
                next += b
            }
        }
        frontier = next
    }
    return FloatArray(distance.size) { max(0f, 1 - distance[it] / radius) }
}

/** The triangles around each vertex, as the other two corners in their order. */
internal class Ring(skin: Skin) {
    /** Where the triangles of a vertex start in [pairs], counted in pairs. */
    val start = IntArray(skin.spans.size + 1)
    val pairs = IntArray(2 * skin.triangles.size)

    init {
        val triangles = skin.triangles
        for (i in triangles) start[i + 1]++
        for (i in 1..<start.size) start[i] += start[i - 1]
        val at = start.copyOf()
        for (i in triangles.indices) {
            val first = i - i % 3
            val k = 2 * at[triangles[i]]++
            pairs[k] = triangles[first + (i + 1) % 3]
            pairs[k + 1] = triangles[first + (i + 2) % 3]
        }
    }
}
