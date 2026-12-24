package com.thelab.core.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// `background` must match window_background in the app module's colors.xml files.
private val Light = lightColorScheme(
    primary = Color(0xFF00695C),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFA7F2E1),
    onPrimaryContainer = Color(0xFF00201B),
    secondary = Color(0xFF4A635D),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCDE8E0),
    onSecondaryContainer = Color(0xFF07201B),
    background = Color(0xFFF0F5F3),
    onBackground = Color(0xFF171D1B),
    surface = Color(0xFFF0F5F3),
    onSurface = Color(0xFF171D1B),
    onSurfaceVariant = Color(0xFF3F4946),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFE4E9E7),
    surfaceContainerHighest = Color(0xFFDEE4E1),
    outline = Color(0xFF6F7976),
    outlineVariant = Color(0xFFBFC9C5),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF6FDBC6),
    onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF005045),
    onPrimaryContainer = Color(0xFFA7F2E1),
    secondary = Color(0xFFB1CCC4),
    onSecondary = Color(0xFF1C352F),
    secondaryContainer = Color(0xFF334B45),
    onSecondaryContainer = Color(0xFFCDE8E0),
    background = Color(0xFF0B110F),
    onBackground = Color(0xFFDEE4E1),
    surface = Color(0xFF0B110F),
    onSurface = Color(0xFFDEE4E1),
    onSurfaceVariant = Color(0xFFBFC9C5),
    surfaceContainerLow = Color(0xFF171D1B),
    surfaceContainer = Color(0xFF171D1B),
    surfaceContainerHigh = Color(0xFF252B29),
    surfaceContainerHighest = Color(0xFF303634),
    outline = Color(0xFF899390),
    outlineVariant = Color(0xFF3F4946),
)

/**
 * One color per macro, the same on every screen. Checked to stay apart for color-blind eyes and against the
 * card behind them. Use them for bars, dots and lines beside a written label, never for the text itself.
 */
@Immutable
data class MacroColors(val calories: Color, val protein: Color, val carbs: Color, val fat: Color)

private val LightMacros = MacroColors(
    calories = Light.primary,
    protein = Color(0xFF2A78D6),
    carbs = Color(0xFFC77700),
    fat = Color(0xFFC2417F),
)

private val DarkMacros = MacroColors(
    calories = Dark.primary,
    protein = Color(0xFF5B9CF0),
    carbs = Color(0xFFC98A1B),
    fat = Color(0xFFDD6A9F),
)

private val LocalMacroColors = staticCompositionLocalOf { LightMacros }

/** Digits that are all the same width, so numbers line up in columns and don't jump while counting. */
private fun TextStyle.forNumbers(weight: FontWeight) = copy(fontWeight = weight, fontFeatureSettings = "tnum")

private val Type = Typography().run {
    copy(
        displaySmall = displaySmall.forNumbers(FontWeight.Bold),
        headlineLarge = headlineLarge.forNumbers(FontWeight.Bold),
        headlineMedium = headlineMedium.forNumbers(FontWeight.Bold),
        titleLarge = titleLarge.forNumbers(FontWeight.SemiBold),
        titleMedium = titleMedium.forNumbers(FontWeight.SemiBold),
        bodyLarge = bodyLarge.forNumbers(FontWeight.Normal),
        bodyMedium = bodyMedium.forNumbers(FontWeight.Normal),
        labelLarge = labelLarge.forNumbers(FontWeight.SemiBold),
    )
}

private val Corners = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp))

/** The app's colors, text styles and corners. Follows the phone's light or dark setting. */
@Composable
fun LabTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    CompositionLocalProvider(LocalMacroColors provides if (dark) DarkMacros else LightMacros) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, shapes = Corners, content = content)
    }
}

object LabTheme {
    val macros: MacroColors
        @Composable get() = LocalMacroColors.current
}
