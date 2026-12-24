package com.thelab.workouts.program

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.workouts.R

/** A line in a list that opens something when tapped, or that has arrows instead while the list is being [reordered]. */
@Composable
internal fun PlanRow(
    title: String,
    details: List<String>,
    onOpen: () -> Unit,
    isFirst: Boolean,
    isLast: Boolean,
    reordered: Boolean,
    onMove: (down: Boolean) -> Unit,
) {
    if (!isFirst) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = !reordered, onClick = onOpen).heightIn(min = 60.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            for (detail in details) LabHint(detail)
        }
        if (reordered) {
            if (!isFirst) LabIconButton(R.drawable.ic_move_up, "Move $title up", onClick = { onMove(false) })
            if (!isLast) LabIconButton(R.drawable.ic_move_down, "Move $title down", onClick = { onMove(true) })
        }
    }
}

/** Goes at the end of a list of [PlanRow]s. */
@Composable
internal fun ReorderButton(count: Int, reordered: Boolean, onChange: (Boolean) -> Unit) {
    if (count > 1) TextButton(onClick = { onChange(!reordered) }) { Text(if (reordered) "Done moving" else "Change the order") }
}
