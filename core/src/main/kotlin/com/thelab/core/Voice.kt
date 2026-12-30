package com.thelab.core

import android.content.Context

/**
 * How the app talks in its notifications and the weekly review. It only changes the words around a fact. Numbers stay
 * exact, warnings and anything about body weight or calories stay plain, and no voice ever blames the owner for what wasn't done.
 *
 * [PLAIN] is what the app says until the owner picks another. Never rename a value: its name is saved.
 */
enum class Voice(val label: String) {
    PLAIN("Plain"),
    HYPE("Hype"),
    SERGEANT("Drill sergeant"),
    SCIENTIST("Scientist");

    /** One of the ways to say something, by turns, so that it stays the same when it is asked again for the same [turn]. */
    fun <T> pick(turn: Long, vararg ways: T): T = ways[Math.floorMod(turn, ways.size.toLong()).toInt()]

    companion object {
        private const val KEY = "voice"

        /** Saved with the other display choices, so `FeatureVisibility.changes` tells about a new one too. */
        fun of(context: Context): Voice = displaySettings(context).getString(KEY, null).let { saved -> entries.find { it.name == saved } } ?: PLAIN

        fun choose(context: Context, voice: Voice) = displaySettings(context).edit().putString(KEY, voice.name).apply()
    }
}
