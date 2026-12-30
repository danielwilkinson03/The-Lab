package com.thelab.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Plays [demo]. A drag to the side turns the body, two fingers zoom, and a drag up or down still moves the page.
 *
 * [mistake] shows that mistake from close by, and `null` the right form. [onReady] is called once something is on
 * screen, and [onError] when this phone can't draw it.
 */
@Composable
fun ExercisePlayer(
    demo: Demo,
    demos: Demos,
    description: String,
    look: PlayerLook,
    modifier: Modifier = Modifier,
    playing: Boolean = true,
    speed: Float = 1f,
    mistake: Demo.Mistake? = null,
    onReady: () -> Unit = {},
    onError: (Exception) -> Unit = {},
) {
    AndroidView(
        factory = { ExercisePlayerView(it) },
        modifier = modifier,
        update = { view ->
            view.onReady = onReady
            view.onError = onError
            view.contentDescription = description
            view.look = look
            view.playing = playing
            view.speed = speed
            view.mistake = mistake
            view.load(demo, demos)
        },
    )
}
