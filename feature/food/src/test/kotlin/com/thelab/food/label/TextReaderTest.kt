package com.thelab.food.label

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.math.BigDecimal

/** Runs the real reader from the app on a drawing of a made-up label. */
@RunWith(RobolectricTestRunner::class)
class TextReaderTest {
    private fun drawLabel(): Picture {
        val bitmap = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(225, 220, 210))
        canvas.rotate(3f, 450f, 600f)
        fun row(y: Float, name: String, value: String = "", size: Float = 40f) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(40, 35, 35)
                textSize = size
                typeface = Typeface.DEFAULT_BOLD
            }
            canvas.drawText(name, 120f, y, paint)
            canvas.drawText(value, 780f - paint.measureText(value), y, paint)
        }
        row(160f, "Nutrition Facts", size = 76f)
        row(240f, "Serving size", "1 bar (60g)")
        row(360f, "Calories", "250", 80f)
        row(460f, "Total Fat 9g", "12%")
        row(530f, "Saturated Fat 2.5g", "13%")
        row(600f, "Sodium 115mg", "5%")
        row(670f, "Total Carbohydrate 23g", "8%")
        row(740f, "Dietary Fiber 3g", "11%")
        row(810f, "Total Sugars 4g")
        row(880f, "Protein 20g", "40%")
        val pixels = IntArray(900 * 1200)
        bitmap.getPixels(pixels, 0, 900, 0, 0, 900, 1200)
        return Picture(pixels, 900, 1200)
    }

    @Test
    fun aLabelIsReadWhicheverWayItIsHeld() {
        val expected = LabelNumbers(ServingSize("1 bar", BigDecimal(60), false), BigDecimal(250), BigDecimal(9), BigDecimal(23), BigDecimal(3), BigDecimal(20))
        openTextReader(RuntimeEnvironment.getApplication()).use { reader ->
            for (degrees in listOf(0, 90, 180, 270)) {
                assertEquals("turned by $degrees", expected, readLabel(reader.read(drawLabel().turned(degrees))))
            }
        }
    }

    @Test
    fun anEmptyPictureSaysNothing() {
        openTextReader(RuntimeEnvironment.getApplication()).use { reader ->
            assertEquals(LabelNumbers(), readLabel(reader.read(Picture(IntArray(640 * 480) { Color.GRAY }, 640, 480))))
        }
    }

    /** Later versions of the package that runs the reader send reports to Microsoft, unless they are built without it. */
    @Test
    fun theReaderHasNowhereToReportTo() {
        val code = javaClass.getResourceAsStream("/ai/onnxruntime/native/linux-x64/libonnxruntime.so")!!.use { it.readBytes() }.toString(Charsets.ISO_8859_1)
        for (sign in listOf("data.microsoft.com", "OneCollector", "telemetry_1ds")) assertFalse(sign, sign in code)
    }
}
