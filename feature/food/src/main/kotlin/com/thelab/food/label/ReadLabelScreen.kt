package com.thelab.food.label

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.thelab.core.FeaturePart
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.food.CameraIsOff
import com.thelab.food.LightButton
import com.thelab.food.rememberCameraPermission
import kotlinx.coroutines.delay
import java.math.BigDecimal

/** Hides every way into [ReadLabelScreen]. */
val LabelReading = FeaturePart("food.label", "Nutrition label reader")

/** Draws the camera and reports what it reads, like [LabelCamera]. Tests swap in a pretend one. */
internal typealias LabelCameraView = @Composable (isLit: Boolean, onSee: (LabelNumbers) -> Unit, onFail: () -> Unit, modifier: Modifier) -> Unit

/**
 * Reads a nutrition label with the camera, and finishes by itself once the pictures agree on everything.
 *
 * @param onRead gets the numbers to check. They must never be saved without the owner seeing them.
 */
@Composable
internal fun ReadLabelScreen(
    onBack: () -> Unit,
    onRead: (LabelNumbers) -> Unit,
    camera: LabelCameraView = { isLit, onSee, onFail, modifier -> LabelCamera(isLit, onSee, onFail, modifier) },
) {
    val permission = rememberCameraPermission()
    val votes = remember { LabelVotes() }
    var agreed by remember { mutableStateOf(votes.agreed) }
    var isLit by remember { mutableStateOf(false) }
    var hasFailed by remember { mutableStateOf(false) }
    var isFinished by remember { mutableStateOf(false) }
    var isSlow by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val isCameraOn = permission.isGranted && !hasFailed
    BackHandler(onBack = onBack)
    // Android turns the light off when the app leaves the screen.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { isLit = false }
    LaunchedEffect(agreed, isCameraOn) {
        isSlow = false
        delay(SLOW_MILLIS)
        isSlow = true
    }
    fun finish() {
        if (isFinished) return
        isFinished = true
        onRead(agreed)
    }

    LabScreen(
        title = "Read the label",
        onBack = onBack,
        actions = { if (isCameraOn) LightButton(isLit) { isLit = it } },
        bottom = { if (isCameraOn) LabButton("Use what it has", ::finish, enabled = agreed != LabelNumbers()) },
    ) {
        if (!isCameraOn) {
            CameraIsOff(
                permission = permission,
                hasFailed = hasFailed,
                onRetry = { hasFailed = false },
                needed = "Reading a label needs the camera",
                about = "Labels are read on this phone. No picture is saved or sent anywhere.",
                instead = "You can go back and type the numbers instead.",
            )
            return@LabScreen
        }
        Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium).background(Color.Black)) {
            val onSee = { numbers: LabelNumbers ->
                if (!isFinished) {
                    votes.add(numbers)
                    agreed = votes.agreed
                    if (votes.isDone) {
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        finish()
                    }
                }
            }
            camera(isLit, onSee, { hasFailed = true }, Modifier.fillMaxSize())
        }
        Text(
            text = when {
                isSlow && agreed == LabelNumbers() -> "Nothing readable yet. Move closer, or try the light at the top."
                isSlow -> "Some numbers are hard to read here. Tilt it away from the shine, or use what it has and type the rest."
                agreed == LabelNumbers() -> "Get the whole Nutrition Facts label in view, as large as it fits."
                else -> "Reading. Hold it there."
            },
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Seen("Serving", agreed.serving?.size, if (agreed.serving?.inMilliliters == true) " ml" else " g")
            Seen("Calories", agreed.calories, "")
            Seen("Fat", agreed.fat, " g")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Seen("Carbs", agreed.carbs, " g")
            Seen("Fiber", agreed.fiber, " g")
            Seen("Protein", agreed.protein, " g")
        }
    }
}

@Composable
private fun RowScope.Seen(name: String, value: BigDecimal?, unit: String) {
    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
        LabHint(name)
        Text(value?.let { it.toPlainString() + unit } ?: "–", style = MaterialTheme.typography.titleLarge)
    }
}

private const val SLOW_MILLIS = 8000L
