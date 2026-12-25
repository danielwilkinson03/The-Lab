package com.thelab.food

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabSecondaryButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/** Reads something from the camera's pictures, one after another and always on the same thread. */
internal interface PictureReader<T> : AutoCloseable {
    fun read(image: ImageProxy): T
}

/**
 * Shows the back camera and reads its pictures. Everything happens on the phone: no picture is saved or sent.
 *
 * @param size the least a picture needs, in pixels, to be readable.
 * @param zoom how far to zoom in, so that small things are readable from where the camera can focus.
 * @param open makes the reader, which is closed again when the camera goes away.
 * @param onSee called with what each picture says. Pictures that come in while one is being read are skipped.
 * @param onFail called when the camera can't be used.
 */
@Composable
internal fun <T> ReadingCamera(
    size: Size,
    zoom: Float,
    open: (Context) -> PictureReader<T>,
    isLit: Boolean,
    onSee: (T) -> Unit,
    onFail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current
    val currentOnSee by rememberUpdatedState(onSee)
    val currentOnFail by rememberUpdatedState(onFail)
    var surface by remember { mutableStateOf<SurfaceRequest?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var isBlocked by remember { mutableStateOf(false) }

    LaunchedEffect(lifecycle) {
        val worker = Executors.newSingleThreadExecutor()
        var provider: ProcessCameraProvider? = null
        val preview = Preview.Builder().build().apply { setSurfaceProvider { surface = it } }
        val analysis = ImageAnalysis.Builder().setResolutionSelector(atLeast(size)).build()
        var reader: PictureReader<T>? = null // Only the worker touches it.
        try {
            analysis.setAnalyzer(worker) { image ->
                try {
                    val seen = image.use { (reader ?: open(context).also { reader = it }).read(it) }
                    launch { currentOnSee(seen) }
                } catch (_: Exception) {
                    launch { currentOnFail() }
                }
            }
            provider = ProcessCameraProvider.awaitInstance(context)
            camera = provider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis).apply {
                val most = cameraInfo.zoomState.value?.maxZoomRatio ?: 1f
                cameraControl.setZoomRatio(minOf(zoom, most))
                cameraInfo.cameraState.observe(lifecycle) { state ->
                    if (state.error?.type == CameraState.ErrorType.CRITICAL) currentOnFail()
                    isBlocked = state.error != null && state.type != CameraState.Type.OPEN
                }
            }
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // No camera, or another app or a phone setting is blocking it.
            currentOnFail()
        } finally {
            analysis.clearAnalyzer()
            provider?.unbind(preview, analysis)
            worker.execute { reader?.close() }
            worker.shutdown()
        }
    }
    // Another app may be using the camera, and often lets go of it within a moment.
    LaunchedEffect(isBlocked) {
        if (isBlocked) {
            delay(BLOCKED_MILLIS)
            currentOnFail()
        }
    }
    LaunchedEffect(camera, isLit) { camera?.takeIf { it.cameraInfo.hasFlashUnit() }?.cameraControl?.enableTorch(isLit) }

    surface?.let { CameraXViewfinder(it, modifier) }
}

private const val BLOCKED_MILLIS = 3000L

/** The normal size for reading pictures, 640 by 480, is too coarse for small print and thin bars. */
private fun atLeast(size: Size) = ResolutionSelector.Builder()
    .setResolutionStrategy(ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
    .build()

/** Takes the place of the picture while the camera can't be used. [instead] says what still works. */
@Composable
internal fun CameraIsOff(permission: CameraPermission, hasFailed: Boolean, onRetry: () -> Unit, needed: String, about: String, instead: String) {
    if (hasFailed) {
        LabCard(title = "The camera didn't open") {
            LabHint("Another app may be using it, or camera access may be off for the whole phone. $instead")
            LabSecondaryButton("Try again", onRetry)
        }
    } else {
        LabCard(title = needed) {
            LabHint(about)
            LabButton(if (permission.needsSettings) "Open phone settings" else "Allow the camera", permission.ask)
            if (permission.needsSettings) LabHint("There, tap Permissions, Camera, then Allow only while using the app.")
        }
    }
}

/** For the top of a page with a camera. */
@Composable
internal fun LightButton(isLit: Boolean, onChange: (Boolean) -> Unit) = LabIconButton(
    icon = if (isLit) R.drawable.ic_flashlight_off else R.drawable.ic_flashlight_on,
    description = if (isLit) "Turn off the light" else "Turn on the light",
    onClick = { onChange(!isLit) },
)

internal class CameraPermission(val isGranted: Boolean, val needsSettings: Boolean, val ask: () -> Unit)

/** Asks once when the page first opens. After two refusals Android stops asking, and only its settings help. */
@Composable
internal fun rememberCameraPermission(): CameraPermission {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var isGranted by remember { mutableStateOf(context.hasCamera()) }
    var needsSettings by rememberSaveable { mutableStateOf(false) }
    var hasAsked by rememberSaveable { mutableStateOf(false) }
    // Android also says "can't ask again" when the first question was only dismissed, so that alone proves nothing.
    var wasRefused by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        isGranted = granted
        needsSettings = !granted && wasRefused && activity?.canAskAgain() == false
        wasRefused = !granted
    }
    // The owner may be coming back from the phone's settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isGranted = context.hasCamera() }
    LaunchedEffect(Unit) {
        if (!isGranted && !hasAsked) {
            hasAsked = true
            request.launch(Manifest.permission.CAMERA)
        }
    }
    return CameraPermission(isGranted, needsSettings) {
        if (needsSettings) context.openAppSettings() else request.launch(Manifest.permission.CAMERA)
    }
}

internal fun Context.hasCamera() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun Activity.canAskAgain() = shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)

private fun Context.openAppSettings() =
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
