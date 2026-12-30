package com.thelab.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thelab.core.R

// `background` must match window_background in the app module's colors.xml files, and the rest the widget colors there
// and in this module. What is picked or on is always solid `primary`, also where Material would use a paler container.
private val Light = lightColorScheme(
    primary = Color(0xFF141413),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF141413),
    onPrimaryContainer = Color(0xFFFFFFFF),
    inversePrimary = Color(0xFFF5F2EA),
    secondary = Color(0xFF4F4F4A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE4E4DE),
    onSecondaryContainer = Color(0xFF141413),
    tertiary = Color(0xFF4F4F4A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF141413),
    onTertiaryContainer = Color(0xFFFFFFFF),
    background = Color(0xFFF1F1ED),
    onBackground = Color(0xFF141413),
    surface = Color(0xFFF1F1ED),
    onSurface = Color(0xFF141413),
    surfaceVariant = Color(0xFFE4E4DE),
    onSurfaceVariant = Color(0xFF4F4F4A),
    surfaceTint = Color(0xFF141413),
    inverseSurface = Color(0xFF2B2B28),
    inverseOnSurface = Color(0xFFF5F2EA),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEDEDE8),
    surfaceContainerHighest = Color(0xFFE1E1DB),
    outline = Color(0xFF75756E),
    outlineVariant = Color(0xFFCDCDC5),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFF5F2EA),
    onPrimary = Color(0xFF141413),
    primaryContainer = Color(0xFFF5F2EA),
    onPrimaryContainer = Color(0xFF141413),
    inversePrimary = Color(0xFF141413),
    secondary = Color(0xFFBAB7AE),
    onSecondary = Color(0xFF141413),
    secondaryContainer = Color(0xFF34342F),
    onSecondaryContainer = Color(0xFFF5F2EA),
    tertiary = Color(0xFFBAB7AE),
    onTertiary = Color(0xFF141413),
    tertiaryContainer = Color(0xFFF5F2EA),
    onTertiaryContainer = Color(0xFF141413),
    background = Color(0xFF0F0F0E),
    onBackground = Color(0xFFF5F2EA),
    surface = Color(0xFF0F0F0E),
    onSurface = Color(0xFFF5F2EA),
    surfaceVariant = Color(0xFF34342F),
    onSurfaceVariant = Color(0xFFBAB7AE),
    surfaceTint = Color(0xFFF5F2EA),
    inverseSurface = Color(0xFFF5F2EA),
    inverseOnSurface = Color(0xFF141413),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    surfaceContainerLowest = Color(0xFF0F0F0E),
    surfaceContainerLow = Color(0xFF181816),
    surfaceContainer = Color(0xFF181816),
    surfaceContainerHigh = Color(0xFF262623),
    surfaceContainerHighest = Color(0xFF34342F),
    outline = Color(0xFF8F8C83),
    outlineVariant = Color(0xFF45443F),
)

/**
 * One color per macro, the same on every screen: those of gym plates. Checked to stay apart for color-blind eyes and
 * against the card behind them. Use them for bars, dots and lines beside a written label, never for the text itself.
 */
@Immutable
data class MacroColors(val calories: Color, val protein: Color, val carbs: Color, val fat: Color)

/** What Material has no place for: the page's graph paper and the thin line around cards, bars and icons. */
@Immutable
internal data class PaperColors(val grid: Color, val line: Color)

private val LightMacros = MacroColors(
    calories = Light.primary,
    protein = Color(0xFFC8201F),
    carbs = Color(0xFFB98500),
    fat = Color(0xFF1C5FC0),
)

private val DarkMacros = MacroColors(
    calories = Dark.primary,
    protein = Color(0xFFF0504A),
    carbs = Color(0xFFF2C230),
    fat = Color(0xFF5A9BF5),
)

private val LightPaper = PaperColors(grid = Color(0xFFDEDED8), line = Color(0xFF141413))
private val DarkPaper = PaperColors(grid = Color(0xFF201F1D), line = Color(0xFF7D7A72))

private val LocalMacroColors = staticCompositionLocalOf { LightMacros }
private val LocalPaperColors = staticCompositionLocalOf { LightPaper }
private val LocalDark = staticCompositionLocalOf { false }

private val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
)

/** For titles, buttons and every number that matters. Narrow, so that large still fits. */
private val BarlowCondensed = FontFamily(
    Font(R.font.barlow_condensed_bold, FontWeight.Bold),
    Font(R.font.barlow_condensed_extrabold, FontWeight.ExtraBold),
)

/** Digits that are all the same width, so numbers line up in columns and don't jump while counting. */
private const val EVEN_DIGITS = "tnum"

private fun TextStyle.body() = copy(fontFamily = Barlow, letterSpacing = 0.sp, fontFeatureSettings = EVEN_DIGITS)

private fun TextStyle.bold(size: Int, lineHeight: Int, weight: FontWeight = FontWeight.Bold) = copy(
    fontFamily = BarlowCondensed,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = 0.sp,
    fontFeatureSettings = EVEN_DIGITS,
)

private val Type = Typography().run {
    copy(
        displayLarge = displayLarge.bold(64, 68, FontWeight.ExtraBold),
        displayMedium = displayMedium.bold(52, 56, FontWeight.ExtraBold),
        displaySmall = displaySmall.bold(42, 46, FontWeight.ExtraBold),
        headlineLarge = headlineLarge.bold(42, 46, FontWeight.ExtraBold),
        headlineMedium = headlineMedium.bold(34, 38, FontWeight.ExtraBold),
        headlineSmall = headlineSmall.bold(28, 32),
        titleLarge = titleLarge.bold(25, 30),
        titleMedium = titleMedium.bold(20, 24),
        titleSmall = titleSmall.bold(17, 20),
        bodyLarge = bodyLarge.body(),
        bodyMedium = bodyMedium.body(),
        bodySmall = bodySmall.body(),
        labelLarge = labelLarge.bold(18, 22),
        labelMedium = labelMedium.body(),
        labelSmall = labelSmall.body(),
    )
}

private val Corners = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(4.dp),
    large = RoundedCornerShape(6.dp),
    extraLarge = RoundedCornerShape(8.dp),
)

/** The app's colors, text styles and corners. Follows the phone's light or dark setting, unless something always looks the same. */
@Composable
fun LabTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalMacroColors provides if (dark) DarkMacros else LightMacros,
        LocalPaperColors provides if (dark) DarkPaper else LightPaper,
        LocalDark provides dark,
    ) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, shapes = Corners, content = content)
    }
}

object LabTheme {
    val macros: MacroColors
        @Composable get() = LocalMacroColors.current

    /** The color of the tab that this belongs to, see [LabHue]. For icons and lines, never for text. */
    val hue: Color
        @Composable get() = LocalLabHue.current.colors(LocalDark.current).color

    /** For an icon on top of a solid [hue]. */
    val onHue: Color
        @Composable get() = LocalLabHue.current.colors(LocalDark.current).on

    internal val paper: PaperColors
        @Composable get() = LocalPaperColors.current
}

private val LocalOnPaper = staticCompositionLocalOf { false }

/** The graph paper behind every page. Drawn once, by the outermost of these, so that its lines never double up. */
@Composable
fun LabPaper(content: @Composable () -> Unit) {
    if (LocalOnPaper.current) return content()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).graphLines(LabTheme.paper.grid)) {
        CompositionLocalProvider(LocalOnPaper provides true, content = content)
    }
}

internal fun Modifier.graphLines(color: Color) = drawBehind {
    val square = 16.dp.toPx()
    val line = 1.dp.toPx()
    var at = square
    while (at < maxOf(size.width, size.height)) {
        if (at < size.width) drawLine(color, Offset(at, 0f), Offset(at, size.height), line)
        if (at < size.height) drawLine(color, Offset(0f, at), Offset(size.width, at), line)
        at += square
    }
}
