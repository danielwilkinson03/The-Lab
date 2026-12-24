package com.thelab.food

import android.util.Size
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import zxingcpp.BarcodeReader
import zxingcpp.BarcodeReader.Format
import java.util.concurrent.Executors

/**
 * Shows the back camera and reads barcodes from it. Everything happens on the phone: no picture is saved or sent.
 *
 * @param onSee called for every picture with the 13-digit barcode in it, or `null` when there is none.
 * @param onFail called when the camera can't be used.
 */
@Composable
internal fun BarcodeCamera(isLit: Boolean, onSee: (String?) -> Unit, onFail: () -> Unit, modifier: Modifier = Modifier) {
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
        val analysis = ImageAnalysis.Builder().setResolutionSelector(SHARP_ENOUGH).build()
        try {
            val reader = BarcodeReader(READER_OPTIONS)
            analysis.setAnalyzer(worker) { image ->
                val barcode = image.use { reader.read(it) }.firstNotNullOfOrNull { found -> found.text?.let(::scannedBarcode) }
                launch { currentOnSee(barcode) }
            }
            provider = ProcessCameraProvider.awaitInstance(context)
            camera = provider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis).apply {
                // Zoomed in, a barcode fills the frame from far enough away for the camera to focus on it.
                val most = cameraInfo.zoomState.value?.maxZoomRatio ?: 1f
                cameraControl.setZoomRatio(minOf(ZOOM, most))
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

private const val ZOOM = 2f
private const val BLOCKED_MILLIS = 3000L

/** The normal size for reading pictures, 640 by 480, is too coarse for the thin bars on a small package. */
private val SHARP_ENOUGH = ResolutionSelector.Builder()
    .setResolutionStrategy(ResolutionStrategy(Size(1440, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
    .build()

private val READER_OPTIONS = BarcodeReader.Options(
    formats = setOf(Format.UPC_A, Format.UPC_E, Format.EAN_13, Format.EAN_8),
    tryHarder = true,
    tryRotate = true,
    tryDownscale = true,
)
