package com.thelab.core.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thelab.core.R

/** Opens the menu with the tabs. The app gives it to every page, so a test of one page by itself has no menu button. */
val LocalOpenMenu = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * The standard page: the menu button and a large title above content that scrolls.
 *
 * @param onBack shows a back arrow. Leave it out on a tab's first screen.
 * @param actions small buttons at the end of the title, best made with [LabIconButton].
 * @param bottom stays in reach of a thumb while the rest scrolls: the page's main button or a [LabNumberPad].
 */
@Composable
fun LabScreen(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = LabPaper {
    val line = if (LocalLabHue.current == LabHue.PLAIN) LabTheme.paper.line else LabTheme.hue
    Column(modifier = Modifier.fillMaxSize()) {
        // Stays while the rest scrolls, so that the menu is always one tap away.
        Row(modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp).heightIn(min = 56.dp).underlined(line), verticalAlignment = Alignment.CenterVertically) {
            LocalOpenMenu.current?.let { open ->
                // Its lines start where the cards below do, not where the invisible edge of the button is.
                Box(Modifier.offset(x = (-12).dp).width(36.dp).wrapContentWidth(Alignment.Start, unbounded = true)) { LabIconButton(R.drawable.ic_menu, "Menu", open) }
            }
            if (onBack != null) LabIconButton(R.drawable.ic_back, "Back", onBack)
            Title(title, Modifier.weight(1f))
            actions()
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            content()
        }
        if (bottom != null) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = bottom,
            )
        }
    }
}

/** Large, or a size smaller when it wouldn't fit on one line, because this row stays on screen. */
@Composable
private fun Title(text: String, modifier: Modifier) {
    val large = MaterialTheme.typography.headlineLarge
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val fits = remember(text, large, maxWidth, LocalDensity.current) { measurer.measure(text, large, softWrap = false, maxLines = 1).size.width <= constraints.maxWidth }
        Text(text, Modifier.semantics { heading() }, style = if (fits) large else MaterialTheme.typography.headlineMedium)
    }
}

/** The double line under a page's title, in the color of its tab. */
internal fun Modifier.underlined(color: Color) = drawBehind {
    for (up in listOf(0.dp, 3.dp)) {
        val y = size.height - up.toPx()
        drawLine(color, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
    }
}.padding(bottom = 6.dp)

/**
 * The standard card: a title with content below it. With [onClick], the whole card opens something when tapped.
 *
 * @param icon one of [LabIcons], in the color of the tab. For a card that leads somewhere, or that a main page is made of.
 * @param actions small buttons at the end of the title, best made with [LabIconButton].
 * @param wide has a small icon next to the title, and the content below it. Otherwise a large one is beside both, which
 * suits a card with only a few words that opens something.
 */
@Composable
fun LabCard(
    title: String,
    @DrawableRes icon: Int? = null,
    onClick: (() -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    wide: Boolean = onClick == null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val border = BorderStroke(1.dp, LabTheme.paper.line)
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    val body: @Composable ColumnScope.() -> Unit = {
        Row(modifier = Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (icon != null && !wide) CardIcon(icon, 44.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (actions == null && !(wide && icon != null)) {
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (icon != null && wide) {
                            // Takes no more height than the title, so that a card with an icon pushes nothing below off the screen.
                            Box(Modifier.height(24.dp).wrapContentHeight(unbounded = true)) { CardIcon(icon, 28.dp) }
                            Spacer(Modifier.width(12.dp))
                        }
                        Text(text = title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        actions?.invoke(this)
                    }
                }
                content()
            }
        }
    }
    if (onClick == null) {
        Card(modifier = Modifier.fillMaxWidth(), colors = colors, border = border, content = body)
    } else {
        val touches = remember { MutableInteractionSource() }
        Card(onClick, Modifier.sinksUnder(touches).fillMaxWidth(), colors = colors, border = border, interactionSource = touches, content = body)
    }
}

@Composable
private fun CardIcon(@DrawableRes icon: Int, size: Dp) {
    val hue = LabTheme.hue
    Box(
        modifier = Modifier.size(size).background(hue.copy(alpha = HUE_BEHIND), MaterialTheme.shapes.small).border(1.dp, hue, MaterialTheme.shapes.small),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(size * 0.6f), tint = hue)
    }
}

/** A small button with only a picture. [description] says what it does, for screen readers. */
@Composable
fun LabIconButton(@DrawableRes icon: Int, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(painterResource(icon), contentDescription = description) }
}
