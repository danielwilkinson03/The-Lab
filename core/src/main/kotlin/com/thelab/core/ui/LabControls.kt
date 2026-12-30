package com.thelab.core.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.roundToLong

/** The page's main action. Large enough to hit mid-workout; use at most one per screen. */
@Composable
fun LabButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, @DrawableRes icon: Int? = null) {
    val touches = remember { MutableInteractionSource() }
    Button(onClick, modifier.sinksUnder(touches).fillMaxWidth().heightIn(min = 60.dp), enabled, MaterialTheme.shapes.small, interactionSource = touches) {
        if (icon != null) ButtonIcon(icon, LocalContentColor.current)
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun ButtonIcon(@DrawableRes icon: Int, color: Color) {
    Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp), tint = color)
    Spacer(Modifier.width(8.dp))
}

/** Any other action on the page. An [icon], one of [LabIcons], has the color of the tab. */
@Composable
fun LabSecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, @DrawableRes icon: Int? = null) {
    val touches = remember { MutableInteractionSource() }
    // Two of these fit next to each other, also with an icon.
    val padding = if (icon == null) ButtonDefaults.ContentPadding else PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    FilledTonalButton(onClick, modifier.sinksUnder(touches).fillMaxWidth().heightIn(min = 52.dp), enabled, MaterialTheme.shapes.small, contentPadding = padding, interactionSource = touches) {
        if (icon != null) ButtonIcon(icon, if (enabled) LabTheme.hue else LocalContentColor.current)
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** One of several ways to go on, next to each other: a large icon in the color of the tab, with its name below. */
@Composable
fun LabTile(text: String, @DrawableRes icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val touches = remember { MutableInteractionSource() }
    FilledTonalButton(
        onClick, modifier.sinksUnder(touches).fillMaxWidth().heightIn(min = 68.dp), shape = MaterialTheme.shapes.small,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp), interactionSource = touches,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Icon(painterResource(icon), contentDescription = null, tint = LabTheme.hue)
            Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}

/** A line of a [DropdownMenu]. An [icon] has the color of the tab. When one line of a menu has one, all of them should. */
@Composable
fun LabMenuItem(text: String, @DrawableRes icon: Int, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, style = MaterialTheme.typography.bodyLarge) },
        onClick = onClick,
        leadingIcon = { Icon(painterResource(icon), contentDescription = null, tint = LabTheme.hue) },
    )
}

/** An on/off setting. Tapping anywhere on the row flips it. An [icon] has the color of the tab. */
@Composable
fun LabSwitchRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    @DrawableRes icon: Int? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(painterResource(icon), contentDescription = null, tint = LabTheme.hue)
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (description != null) LabHint(description)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * Picks one of a few short options that are all in view, such as kg or lb.
 *
 * @param say what a screen reader says for an option, where [label] alone means nothing, such as a number on a scale.
 */
@Composable
fun <T> LabChoice(options: List<T>, selected: T, label: (T) -> String, onChange: (T) -> Unit, modifier: Modifier = Modifier, say: ((T) -> String)? = null) {
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            val colors = MaterialTheme.colorScheme
            val face = changing(if (option == selected) colors.primary else colors.surfaceContainerLow)
            val text = changing(if (option == selected) colors.onPrimary else colors.onSurface)
            SegmentedButton(
                selected = option == selected,
                onClick = { onChange(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size, MaterialTheme.shapes.small),
                modifier = Modifier.heightIn(min = 48.dp).then(if (say == null) Modifier else Modifier.semantics { contentDescription = say(option) }),
                colors = SegmentedButtonDefaults.colors(activeContainerColor = face, activeContentColor = text, inactiveContainerColor = face, inactiveContentColor = text),
                icon = {},
            ) { Text(label(option), maxLines = 1) }
        }
    }
}

/**
 * Options that don't fit in one [LabChoice], or of which several can be picked.
 *
 * @param inOneRow keeps them on one line that scrolls sideways, for filters above a list.
 */
@Composable
fun <T> LabChips(
    options: List<T>,
    selected: Collection<T>,
    label: (T) -> String,
    onTap: (T) -> Unit,
    modifier: Modifier = Modifier,
    inOneRow: Boolean = false,
) {
    val chips = @Composable {
        for (option in options) {
            FilterChip(
                selected = option in selected,
                onClick = { onTap(option) },
                label = { Text(label(option), style = MaterialTheme.typography.bodyLarge, maxLines = 1) },
                modifier = Modifier.heightIn(min = 48.dp),
                colors = labChipColors(option in selected),
            )
        }
    }
    if (inOneRow) {
        Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { chips() }
    } else {
        FlowRow(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(4.dp)) { chips() }
    }
}

/** For a [FilterChip] outside [LabChips]. A picked one is as solid as the page's main button. */
@Composable
fun labChipColors(selected: Boolean): SelectableChipColors {
    val colors = MaterialTheme.colorScheme
    val face = changing(if (selected) colors.primary else colors.surfaceContainerLow)
    val text = changing(if (selected) colors.onPrimary else colors.onSurfaceVariant)
    return FilterChipDefaults.filterChipColors(containerColor = face, labelColor = text, selectedContainerColor = face, selectedLabelColor = text)
}

/**
 * For trying out amounts and seeing at once what each would do, with a button at both ends for one [step] at a time. Put
 * it in the `bottom` of a [LabScreen], so that a finger never covers what changes. Use a [LabNumberPad] for a number that is known.
 *
 * @param value may lie between two steps, but [onChange] only gives whole steps inside [range].
 * @param label what it is, for screen readers.
 * @param say an amount in words, such as "2,900 kcal".
 */
@Composable
fun LabSlider(value: Long, range: LongRange, step: Long, onChange: (Long) -> Unit, label: String, say: (Long) -> String, modifier: Modifier = Modifier) {
    // Whole steps from zero, so that the amounts are round ones.
    val least = Math.ceilDiv(range.first, step)
    val most = Math.floorDiv(range.last, step)
    fun go(steps: Long) = onChange(steps.coerceIn(least, most) * step)
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        SliderEnd("−", "${say(step)} less", enabled = value > least * step) { go(Math.ceilDiv(value, step) - 1) }
        Slider(
            value = value.toFloat() / step,
            onValueChange = { go(it.roundToLong()) },
            modifier = Modifier.weight(1f).semantics {
                contentDescription = label
                stateDescription = say(value)
            },
            valueRange = least.toFloat()..most.toFloat(),
        )
        SliderEnd("+", "${say(step)} more", enabled = value < most * step) { go(Math.floorDiv(value, step) + 1) }
    }
}

@Composable
private fun SliderEnd(sign: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    FilledTonalButton(
        onClick, Modifier.sinksUnder(touches).size(52.dp).semantics { contentDescription = description }, enabled, MaterialTheme.shapes.small,
        contentPadding = PaddingValues(0.dp), interactionSource = touches,
    ) { Text(sign, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge) }
}

/**
 * What has to be read from across a room: as large as its place allows, in the middle of it. Give it a size with
 * [modifier]. Lines only break where [text] does.
 */
@Composable
fun LabGiant(text: String, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.displayLarge.copy(lineHeight = 0.95.em),
            autoSize = TextAutoSize.StepBased(24.sp, 400.sp, 2.sp),
            textAlign = TextAlign.Center,
            maxLines = text.lines().size,
            softWrap = false,
        )
    }
}

/** Smaller, quieter text that explains what is next to it. */
@Composable
fun LabHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * How much of a target is done, such as "Protein 142.4 / 175.0 g" above a bar. Going past the target fills the bar
 * and shows the real number, with no warning color.
 *
 * @param target leave out when there is no target, and only the amount is shown.
 * @param decimals how many to show. By the rules in docs/SYNC_FORMAT.md that is 0 for calories and 1 for grams.
 * @param color for macros, one of [LabTheme.macros].
 */
@Composable
fun LabProgress(
    label: String,
    amount: BigDecimal,
    target: BigDecimal?,
    unit: String,
    decimals: Int,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = progressText(amount, target, unit, decimals),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        if (target != null && target.signum() > 0) LabBar(amount.toFloat() / target.toFloat(), color)
    }
}

/** Such as "142.4 / 175.0 g", or "142.4 g" without a target. */
fun progressText(amount: BigDecimal, target: BigDecimal?, unit: String, decimals: Int): String =
    listOfNotNull(amount, target).joinToString(" / ") { format(it, decimals) } + " $unit"

/**
 * A bar filled up to [share], from 0 to 1, above the marks of a ruler: one for every tenth. Screen readers skip it, so
 * say the same in words next to it.
 */
@Composable
fun LabBar(share: Float, color: Color = MaterialTheme.colorScheme.primary) {
    val paper = LabTheme.paper
    val marks = MaterialTheme.colorScheme.onSurfaceVariant
    val empty = MaterialTheme.colorScheme.surfaceContainerLowest
    val filled = rememberMoving(share)
    Canvas(Modifier.fillMaxWidth().height(18.dp).clearAndSetSemantics {}) {
        val thin = 1.dp.toPx()
        val bar = Size(size.width, 10.dp.toPx())
        drawRect(empty, size = bar)
        drawRect(color, size = bar.copy(width = bar.width * filled.value))
        drawRect(paper.line, Offset(thin / 2, thin / 2), Size(bar.width - thin, bar.height - thin), style = Stroke(thin))
        for (tenth in 0..10) {
            val x = thin / 2 + (size.width - thin) * tenth / 10
            val length = if (tenth % 5 == 0) 6.dp else 4.dp
            drawLine(marks, Offset(x, 12.dp.toPx()), Offset(x, (12.dp + length).toPx()), thin)
        }
    }
}

/** The same as [LabBar], bent into a ring with [middle] inside. For the one number a page is about. Grows with the text. */
@Composable
fun LabRing(share: Float, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, middle: @Composable ColumnScope.() -> Unit) {
    val paper = LabTheme.paper
    val marks = MaterialTheme.colorScheme.onSurfaceVariant
    val empty = MaterialTheme.colorScheme.surfaceContainerLowest
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    val filled = rememberMoving(share)
    Box(modifier.size(140.dp * scale), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val thin = 1.dp.toPx()
            val thick = 14.dp.toPx()
            val radius = size.minDimension / 2 - 15.dp.toPx()
            for (mark in 0 until 20) rotate(mark * 18f) {
                drawLine(marks, Offset(center.x, 0f), Offset(center.x, (if (mark % 5 == 0) 6.dp else 4.dp).toPx()), thin)
            }
            drawCircle(empty, radius, style = Stroke(thick))
            drawArc(
                color, startAngle = -90f, sweepAngle = 360 * filled.value, useCenter = false,
                topLeft = center - Offset(radius, radius), size = Size(2 * radius, 2 * radius), style = Stroke(thick),
            )
            for (edge in listOf(-thick / 2, thick / 2)) drawCircle(paper.line, radius + edge, style = Stroke(thin))
        }
        Column(Modifier.width(88.dp * scale), horizontalAlignment = Alignment.CenterHorizontally, content = middle)
    }
}

private fun format(value: BigDecimal, decimals: Int): String = "%,.${decimals}f".format(Locale.US, value)
