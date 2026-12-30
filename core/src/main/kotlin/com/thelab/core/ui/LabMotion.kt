package com.thelab.core.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/**
 * How things move. The owner dislikes slow fades, so motion is short, never holds up a tap, and never changes the room
 * something takes: a button doesn't move away from under a finger. Android's "Remove animations" turns all of it off.
 */
object LabMotion {
    /** For whatever answers a tap, and for one page replacing another. */
    const val QUICK_MILLIS = 120

    /** For an amount that changed: a bar, a ring or the line of a chart. */
    const val MOVE_MILLIS = 250

    private const val OLD_GONE_MILLIS = 50

    /** The menu is pulled out from the right edge. Once something in it is picked it is gone at once, so nothing waits for it. */
    val pullOut: EnterTransition get() = fadeIn(tween(QUICK_MILLIS)) + slideInHorizontally(tween(QUICK_MILLIS)) { width -> width / 4 }

    val putAway: ExitTransition get() = fadeOut(tween(OLD_GONE_MILLIS))

    /**
     * The next page comes in from a little to the right, and an earlier one from the left. Pages have no background of
     * their own, so the old one must be gone before the new one is easy to see.
     */
    fun turn(ahead: Boolean): ContentTransform {
        val from = if (ahead) 1 else -1
        return fadeIn(tween(QUICK_MILLIS)) + slideInHorizontally(tween(QUICK_MILLIS)) { width -> from * width / 12 } togetherWith
            fadeOut(tween(OLD_GONE_MILLIS))
    }
}

/** Shows one of several pages that have an order, such as days or months, and turns to the next one. */
@Composable
fun <T : Comparable<T>> LabTurn(page: T, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    AnimatedContent(
        page, modifier,
        transitionSpec = { LabMotion.turn(ahead = targetState > initialState) using SizeTransform(clip = false) { _, _ -> snap() } },
        label = "page",
    ) { content(it) }
}

/** [color], but a change to another one takes a moment. For what a tap picks, ticks or turns on. */
@Composable
fun changing(color: Color): Color = animateColorAsState(color, tween(LabMotion.QUICK_MILLIS), label = "color").value

/** An icon that can become another one. Say what it does on the button around it. */
@Composable
fun LabChangingIcon(@DrawableRes icon: Int, modifier: Modifier = Modifier) {
    AnimatedContent(
        icon, modifier,
        transitionSpec = { fadeIn(tween(LabMotion.QUICK_MILLIS)) + scaleIn(tween(LabMotion.QUICK_MILLIS), initialScale = 0.5f) togetherWith fadeOut(snap()) },
        label = "icon",
    ) { Icon(painterResource(it), contentDescription = null) }
}

/** For a button or card: sinks in a little while a finger is on it. Give it the same [touches] as the button. */
@Composable
internal fun Modifier.sinksUnder(touches: InteractionSource): Modifier {
    val pressed by touches.collectIsPressedAsState()
    val size = animateFloatAsState(if (pressed) 0.98f else 1f, tween(LabMotion.QUICK_MILLIS / 2), label = "press")
    return graphicsLayer {
        scaleX = size.value
        scaleY = size.value
    }
}

/** For a tick: jumps out a little at the moment [done] becomes true, but not when the page opens with it. */
@Composable
fun Modifier.popsWhen(done: Boolean): Modifier {
    val size = remember { Animatable(1f) }
    val before = remember { booleanArrayOf(done) }
    LaunchedEffect(done) {
        val justDone = done && !before[0]
        before[0] = done
        if (justDone) size.animateTo(1.12f, tween(LabMotion.QUICK_MILLIS / 2))
        size.animateTo(1f, tween(LabMotion.QUICK_MILLIS))
    }
    return graphicsLayer {
        scaleX = size.value
        scaleY = size.value
    }
}

/**
 * For something that shows up on a page that is already open, such as what was just saved. It has its full size and can
 * be tapped from the start, and only its picture rises into place. Does it again for another [key].
 */
@Composable
fun Modifier.comesIn(key: Any? = Unit): Modifier {
    val there = remember(key) { Animatable(0f) }
    LaunchedEffect(there) { there.animateTo(1f, tween(LabMotion.QUICK_MILLIS)) }
    return graphicsLayer {
        alpha = there.value
        translationY = (1 - there.value) * 8.dp.toPx()
    }
}

/** For a stamp: comes down on the page, a little askew. Does it again for another [key], see [comesIn]. */
@Composable
fun Modifier.stampsOn(key: Any?): Modifier {
    val down = remember(key) { Animatable(0f) }
    LaunchedEffect(down) { down.animateTo(1f, tween(LabMotion.QUICK_MILLIS)) }
    return graphicsLayer {
        alpha = down.value
        scaleX = 1.6f - 0.6f * down.value
        scaleY = scaleX
        rotationZ = -3f
    }
}

/** For the rows of a list: those that weren't there when the page opened come in, see [comesIn]. */
@Composable
fun rememberNewRows(ids: Collection<String>): @Composable (id: String) -> Modifier {
    val first = remember { ids.toSet() }
    return { id -> if (id in first) Modifier else Modifier.comesIn() }
}

/**
 * [share], from 0 to 1, moving to its new value from the one last seen here. Coming back to a page after logging
 * something shows what that added, and coming back without a change shows nothing moving.
 */
@Composable
internal fun rememberMoving(share: Float): State<Float> {
    val to = share.coerceIn(0f, 1f)
    var seen by rememberSaveable { mutableFloatStateOf(0f) }
    val now = remember { Animatable(seen) }
    LaunchedEffect(to) {
        seen = to
        now.animateTo(to, tween(LabMotion.MOVE_MILLIS))
    }
    return now.asState()
}
