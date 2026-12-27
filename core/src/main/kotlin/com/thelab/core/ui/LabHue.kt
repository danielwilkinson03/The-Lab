package com.thelab.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * The color that shows where something belongs. Every tab has its own, and it is on the tab's icon, under its page
 * titles and on the icons of its cards and buttons, also where one of its cards is on Today. None is a macro's color.
 * It only ever decorates: what it stands for is also said in words.
 */
enum class LabHue {
    /** No color of its own: the same chalk white or black as the text. */
    PLAIN,

    /** The app itself, such as Today and Settings. */
    SKY,

    /** Food. */
    GREEN,

    /** Weight. */
    VIOLET,

    /** Workouts. */
    ORANGE,

    /** Habits. */
    TEAL,

    /** Claude, wherever it is offered. */
    PINK,
}

/** @property color for icons and lines. @property on for an icon on top of a solid [color]. */
@Immutable
internal data class HueColors(val color: Color, val on: Color)

private val White = Color(0xFFFFFFFF)
private val Black = Color(0xFF141413)

internal fun LabHue.colors(dark: Boolean): HueColors = when (this) {
    LabHue.PLAIN -> if (dark) HueColors(Color(0xFFF5F2EA), Black) else HueColors(Black, White)
    LabHue.SKY -> if (dark) HueColors(Color(0xFF6CC5F2), Black) else HueColors(Color(0xFF0B6A99), White)
    LabHue.GREEN -> if (dark) HueColors(Color(0xFF6CCB7F), Black) else HueColors(Color(0xFF1B7A3E), White)
    LabHue.VIOLET -> if (dark) HueColors(Color(0xFFB79BF5), Black) else HueColors(Color(0xFF7046BE), White)
    LabHue.ORANGE -> if (dark) HueColors(Color(0xFFFF9A52), Black) else HueColors(Color(0xFFB65208), White)
    LabHue.TEAL -> if (dark) HueColors(Color(0xFF4FCBC2), Black) else HueColors(Color(0xFF0A7772), White)
    LabHue.PINK -> if (dark) HueColors(Color(0xFFF58FBB), Black) else HueColors(Color(0xFFB2376F), White)
}

/** How much of the color is behind an icon in its box. */
internal const val HUE_BEHIND = 0.16f

internal val LocalLabHue = staticCompositionLocalOf { LabHue.PLAIN }

/** Gives everything in [content] the color of [hue]. The app does this for every screen and Today card of a tab. */
@Composable
fun LabHued(hue: LabHue, content: @Composable () -> Unit) = CompositionLocalProvider(LocalLabHue provides hue, content = content)
