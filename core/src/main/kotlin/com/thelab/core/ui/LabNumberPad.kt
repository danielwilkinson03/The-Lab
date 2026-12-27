package com.thelab.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thelab.core.R
import java.math.BigDecimal

/**
 * A large number pad that stays on screen, for weights, reps and servings. It types into [entry]; with several
 * numbers on a page, pass the one that is selected. Put it in the `bottom` of a [LabScreen].
 *
 * @param step adds keys that raise and lower the number by this much, such as 2.5.
 * @param stepDown when lowering goes by another amount than raising, such as on a rack with uneven gaps. With one of
 *   the two `null`, that key is left out: there is nothing heavier or lighter.
 * @param action the large key's label, such as "Next" or "Log set".
 */
@Composable
fun LabNumberPad(
    entry: NumberEntry,
    action: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    step: BigDecimal? = null,
    stepDown: BigDecimal? = step,
) {
    Row(modifier = modifier.fillMaxWidth().height(264.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(modifier = Modifier.weight(3f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in listOf(1..3, 4..6, 7..9)) {
                Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (digit in row) TextKey("$digit", Modifier.weight(1f)) { entry.digit(digit) }
                }
            }
            Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (entry.maxDecimals > 0) {
                    TextKey(".", Modifier.weight(1f), description = "Decimal point") { entry.point() }
                }
                TextKey("0", Modifier.weight(if (entry.maxDecimals > 0) 2f else 3f)) { entry.digit(0) }
            }
        }
        Column(modifier = Modifier.weight(1.2f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Key("Delete", Modifier.weight(1f), onClick = entry::backspace) {
                Icon(painterResource(R.drawable.ic_backspace), contentDescription = null)
            }
            val hasSteps = step != null || stepDown != null
            if (hasSteps) {
                val small = MaterialTheme.typography.titleMedium
                // The other keys stay where they are when one of these is missing.
                if (step == null) Spacer(Modifier.weight(1f)) else TextKey("+${step.plain()}", Modifier.weight(1f), "Add ${step.plain()}", small) { entry.step(step) }
                if (stepDown == null) Spacer(Modifier.weight(1f)) else TextKey("−${stepDown.plain()}", Modifier.weight(1f), "Take off ${stepDown.plain()}", small) { entry.step(-stepDown) }
            }
            TextKey(
                text = action,
                modifier = Modifier.weight(if (hasSteps) 1f else 3f),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                onClick = onAction,
            )
        }
    }
}

@Composable
private fun TextKey(
    text: String,
    modifier: Modifier,
    description: String = text,
    style: TextStyle = MaterialTheme.typography.headlineMedium,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    onClick: () -> Unit,
) {
    Key(description, modifier, color, onClick) { Text(text, style = style, maxLines = 1, softWrap = false) }
}

@Composable
private fun Key(
    description: String,
    modifier: Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    onClick: () -> Unit,
    face: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val touches = remember { MutableInteractionSource() }
    Surface(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
            onClick()
        },
        modifier = modifier.sinksUnder(touches).fillMaxHeight().fillMaxWidth().semantics {
            contentDescription = description
            role = Role.Button
        },
        shape = MaterialTheme.shapes.small,
        color = color,
        interactionSource = touches,
    ) {
        Box(contentAlignment = Alignment.Center) { face() }
    }
}

/** A number that can be tapped to edit it with a [LabNumberPad]. [selected] marks the one being typed into. */
@Composable
fun LabNumberField(
    label: String,
    entry: NumberEntry,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    unit: String? = null,
) {
    Surface(
        selected = selected,
        onClick = {
            entry.select()
            onSelect()
        },
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(if (selected) 2.dp else 1.dp, changing(MaterialTheme.colorScheme.run { if (selected) primary else outline })),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            LabHint(label)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = entry.text.ifEmpty { "–" },
                    modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
                    // A long number shrinks to fit, because one with its end cut off reads as a different number.
                    autoSize = TextAutoSize.StepBased(12.sp, MaterialTheme.typography.displaySmall.fontSize),
                    style = MaterialTheme.typography.displaySmall,
                    maxLines = 1,
                )
                if (unit != null) LabHint(unit, Modifier.alignByBaseline())
            }
        }
    }
}
