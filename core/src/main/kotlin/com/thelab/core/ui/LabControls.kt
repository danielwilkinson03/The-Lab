package com.thelab.core.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.util.Locale

/** The page's main action. Large enough to hit mid-workout; use at most one per screen. */
@Composable
fun LabButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = 60.dp), enabled = enabled) {
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

/** Any other action on the page. */
@Composable
fun LabSecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    FilledTonalButton(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** An on/off setting. Tapping anywhere on the row flips it. */
@Composable
fun LabSwitchRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (description != null) LabHint(description)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** Picks one of a few short options that are all in view, such as kg or lb. */
@Composable
fun <T> LabChoice(options: List<T>, selected: T, label: (T) -> String, onChange: (T) -> Unit, modifier: Modifier = Modifier) {
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onChange(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                modifier = Modifier.heightIn(min = 48.dp),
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
            )
        }
    }
    if (inOneRow) {
        Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { chips() }
    } else {
        FlowRow(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(4.dp)) { chips() }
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

/** A bar filled up to [share], from 0 to 1. Screen readers skip it, so say the same in words next to it. */
@Composable
fun LabBar(share: Float, color: Color = MaterialTheme.colorScheme.primary) {
    LinearProgressIndicator(
        progress = { share.coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 8.dp).clearAndSetSemantics {},
        color = color,
        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        strokeCap = StrokeCap.Round,
        gapSize = 0.dp,
        drawStopIndicator = {},
    )
}

private fun format(value: BigDecimal, decimals: Int): String = "%,.${decimals}f".format(Locale.US, value)
