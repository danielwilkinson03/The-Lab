package com.thelab.workouts.demo

import android.animation.ValueAnimator
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.thelab.core.FeaturePart
import com.thelab.core.OnePerApp
import com.thelab.core.isShown
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabTheme
import com.thelab.player.Demo
import com.thelab.player.Demos
import com.thelab.player.ExercisePlayer
import com.thelab.player.PlayerLook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * A body in 3D that does the exercise. The player and its models are in exercise-player/, see docs/DEMOS.md.
 */

val DEMOS_PART = FeaturePart("workouts.demos", "Exercise demos", "A moving body that shows how to do an exercise, and its common mistakes.")

private val shelf = OnePerApp { Demos(it.assets) }

/** The demos of every exercise, by its id. The first call reads a file, so not on the main thread. */
internal fun demosOf(context: Context): Map<String, Demo> = shelf.of(context).all

/** The demo of an exercise, or `null` while it is read, when there is none, and when the owner turned demos off. */
@Composable
internal fun rememberDemo(exerciseId: String): Demo? {
    val context = LocalContext.current
    val shown = isShown(DEMOS_PART)
    val demo by produceState<Demo?>(null, exerciseId, shown) {
        value = if (shown) withContext(Dispatchers.IO) { demosOf(context)[exerciseId] } else null
    }
    return demo
}

/** Plays [demo], and shows what usually goes wrong. Its height never changes, so nothing below it moves. */
@Composable
internal fun DemoCard(demo: Demo, exercise: String) {
    if (!isShown(DEMOS_PART)) return
    val context = LocalContext.current
    // With Android's "Remove animations" on, nothing moves until the owner asks for it.
    var playing by rememberSaveable { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    var slow by rememberSaveable { mutableStateOf(false) }
    // Its id, because Android can only save plain values.
    var mistakeId by rememberSaveable(demo.clip) { mutableStateOf<String?>(null) }
    val mistake = demo.mistakes.firstOrNull { it.id == mistakeId }
    var inView by remember { mutableStateOf(true) }
    var waiting by remember(demo.clip) { mutableStateOf<String?>("One moment…") }
    val look = PlayerLook(backdrop = MaterialTheme.colorScheme.surfaceContainerLow.rgb, accent = LabTheme.hue.rgb)

    LabCard(title = "How to do it", icon = LabIcons.show) {
        Box(Modifier.fillMaxWidth().height(320.dp).onVisibilityChanged(minFractionVisible = 0.1f) { inView = it }, Alignment.Center) {
            ExercisePlayer(
                demo, shelf.of(context),
                description = if (mistake == null) "$exercise, done the right way" else "$exercise, done wrong: ${mistake.label.lowercase()}",
                look = look,
                modifier = Modifier.fillMaxSize(),
                playing = playing && inView,
                speed = if (slow) 0.5f else 1f,
                mistake = mistake,
                onReady = { waiting = null },
                onError = { waiting = "This phone can't show the demo." },
            )
            waiting?.let { LabHint(it) }
        }
        demo.note?.let { LabHint(it) }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            LabSecondaryButton(if (playing) "Pause" else "Play", onClick = { playing = !playing }, Modifier.weight(1f))
            LabSecondaryButton(if (slow) "Full speed" else "Half speed", onClick = { slow = !slow }, Modifier.weight(1f))
        }
        LabHint("Swipe sideways to turn it, and pinch to zoom. The muscles that work are colored. Tap a mistake to see it:")
        LabChips<Demo.Mistake?>(listOf(null) + demo.mistakes, setOf(mistake), { it?.label ?: "The right way" }, { mistakeId = it?.id })
    }
}

private val Color.rgb get() = toArgb() and 0xffffff
