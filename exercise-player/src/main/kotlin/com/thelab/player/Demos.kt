package com.thelab.player

import android.content.res.AssetManager
import org.json.JSONArray
import java.io.IOException

/**
 * How one exercise is done.
 *
 * @property note how the demo differs from the exercise it is shown for, if it does.
 */
data class Demo(val clip: String, val note: String?, val muscles: List<Muscle>, val mistakes: List<Mistake>) {
    /** The hardest working muscle has a [share] of 1. */
    data class Muscle(val name: String, val share: Float)

    /** [id] is the form to show, for example "flare". [region] is the part of the body to look at. */
    data class Mistake(val id: String, val region: String, val label: String)
}

/**
 * Every demo in the app. Made by `exercise-demos/make_demos.py`, see `docs/DEMOS.md`.
 *
 * It reads files, so call it away from the main thread.
 */
class Demos(private val open: (path: String) -> ByteArray) {
    constructor(assets: AssetManager) : this({ path -> assets.open("demos/$path").use { it.readBytes() } })

    /** By the id of the exercise in the app. */
    val all: Map<String, Demo> by lazy {
        val clips = JSONArray(open("catalog.json").decodeToString()).objects().associateBy { it.getString("id") }
        open("demos.txt").decodeToString().lines().filter { it.isNotBlank() && !it.startsWith("#") }.associate { line ->
            val (exercise, clip, note) = line.split('|').map(String::trim)
            val e = clips[clip] ?: throw IOException("No demo \"$clip\"")
            exercise to Demo(
                clip, note.ifEmpty { null },
                e.getJSONArray("muscles").objects().map { Demo.Muscle(it.getString("name"), it.getDouble("share").toFloat()) },
                e.getJSONArray("mistakes").objects().map { Demo.Mistake(it.getString("id"), it.getString("region"), it.getString("label")) },
            )
        }
    }

    internal fun skin() = open("skins/male.jpg")

    internal fun files(clipId: String): ClipFiles {
        val clip = read("clips/$clipId")
        val header = clip.header
        val names = listOfNotNull(header.stationary, header.prop) + header.pieces.map { it.name } + header.rigid
        return ClipFiles(clip, read("rigs/${header.rig}"), names.distinct().associateWith { read("equipment/$it") })
    }

    private fun read(path: String): Asset {
        val (json, payload) = unpacked(open("$path.bin")) { base -> unpacked(open("${path.substringBeforeLast('/')}/$base.bin")) { null }.second }
        return Asset.of(json, payload)
    }
}

/** [equipment] is everything else the clip needs, by name. */
internal class ClipFiles(val clip: Asset, val rig: Asset, val equipment: Map<String, Asset>)
