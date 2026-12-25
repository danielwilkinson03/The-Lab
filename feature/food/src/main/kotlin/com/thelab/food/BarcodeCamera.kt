package com.thelab.food

import android.util.Size
import androidx.camera.core.ImageProxy
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import zxingcpp.BarcodeReader
import zxingcpp.BarcodeReader.Format

/** A [ReadingCamera] that sees the 13-digit barcode in each picture, or `null` when there is none. */
@Composable
internal fun BarcodeCamera(isLit: Boolean, onSee: (String?) -> Unit, onFail: () -> Unit, modifier: Modifier = Modifier) =
    ReadingCamera(SHARP_ENOUGH, ZOOM, { BarcodePictures() }, isLit, onSee, onFail, modifier)

private class BarcodePictures : PictureReader<String?> {
    private val reader = BarcodeReader(READER_OPTIONS)

    override fun read(image: ImageProxy) = reader.read(image).firstNotNullOfOrNull { found -> found.text?.let(::scannedBarcode) }

    override fun close() = Unit
}

/** Zoomed in, a barcode fills the frame from far enough away for the camera to focus on it. */
private const val ZOOM = 2f

private val SHARP_ENOUGH = Size(1440, 1080)

private val READER_OPTIONS = BarcodeReader.Options(
    formats = setOf(Format.UPC_A, Format.UPC_E, Format.EAN_13, Format.EAN_8),
    tryHarder = true,
    tryRotate = true,
    tryDownscale = true,
)
