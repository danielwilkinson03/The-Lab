package com.thelab.core.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class LabHueTest {
    private fun contrast(one: Color, other: Color): Float {
        val (dim, bright) = listOf(one.luminance(), other.luminance()).sorted()
        return (bright + 0.05f) / (dim + 0.05f)
    }

    /** 3 to 1 is what an icon or line needs to be easy to see. */
    @Test
    fun everyIconStandsOutFromWhatIsBehindIt() {
        for (dark in listOf(false, true)) for (hue in LabHue.entries) {
            val (color, on) = hue.colors(dark)
            val card = if (dark) Color(0xFF181816) else Color.White
            // The card, the box around an icon in it, and a button.
            val behind = listOf(card, color.copy(alpha = HUE_BEHIND).compositeOver(card), if (dark) Color(0xFF34342F) else Color(0xFFE4E4DE))
            for (back in behind) assertTrue("$hue, dark $dark: ${contrast(color, back)}", contrast(color, back) >= 3f)
            assertTrue("On $hue, dark $dark", contrast(on, color) >= 4.5f)
        }
    }
}
