package com.thelab.app

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.Scene

/**
 * How one screen replaces another. Navigation's own fade takes 700 ms, which feels slow.
 *
 * Screens have no background of their own, so the old one must be gone before the new one is easy to see.
 */
internal object ScreenMotion {
    const val MILLIS = 120
    private const val OLD_GONE_MILLIS = 50

    /** Another tab shows at once. A snapped fade, because with no animation at all both screens can share a frame. */
    val switchTab: ContentTransform get() = fadeIn(snap()) togetherWith fadeOut(snap())

    /** A screen opened from this one comes in from a little to the right. */
    val open: ContentTransform get() = slide(from = 1)

    /** The screen underneath comes back from a little to the left. */
    val close: ContentTransform get() = slide(from = -1)

    /** Follows the finger in the back gesture, then finishes in what is left of [MILLIS]. */
    val backGesture: ContentTransform get() = fadeIn(steady()) togetherWith fadeOut(steady()) + scaleOut(steady(), targetScale = 0.9f)

    private fun slide(from: Int) =
        fadeIn(tween(MILLIS)) + slideInHorizontally(tween(MILLIS)) { width -> from * width / 12 } togetherWith fadeOut(tween(OLD_GONE_MILLIS))

    private fun steady(): FiniteAnimationSpec<Float> = tween(MILLIS, easing = LinearEasing)
}

/** Whether going from one scene to the other changes the tab. A screen that was just closed is in no tab anymore. */
internal fun List<List<NavEntry<*>>>.isTabSwitch(from: Scene<*>, to: Scene<*>): Boolean {
    fun tabsWith(scene: Scene<*>) = indices.filter { tab -> this[tab].any { it.contentKey == scene.entries.last().contentKey } }
    val old = tabsWith(from)
    val new = tabsWith(to)
    return old.isNotEmpty() && new.isNotEmpty() && old.none { it in new }
}
