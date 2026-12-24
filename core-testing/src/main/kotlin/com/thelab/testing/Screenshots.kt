package com.thelab.testing

import androidx.compose.ui.test.SemanticsNodeInteraction
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File

/** Pass to `@Config(qualifiers = ...)` so a test runs at the size and sharpness of a Pixel 9 Pro screen. */
const val PIXEL_9_PRO = "w427dp-h952dp-port-xxhdpi"

/** Saves a picture as `build/screenshots/<name>.png` in the module under test. Use made-up data only. */
fun SemanticsNodeInteraction.saveScreenshot(name: String) {
    captureRoboImage(File(System.getProperty("lab.screenshots")!!, "$name.png").path)
}
