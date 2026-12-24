package com.thelab.workouts.program

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.NumberEntry
import com.thelab.core.ui.rememberNumberEntry
import java.math.BigDecimal

/** A number on a form. The plan itself holds it: [write] gets every change while it is typed, `null` when it is empty. */
internal class PlanNumber(
    val id: String,
    val label: String,
    val value: BigDecimal?,
    val unit: String? = null,
    val decimals: Int = 0,
    val digits: Int = 4,
    val step: BigDecimal = BigDecimal.ONE,
    val write: (BigDecimal?) -> Unit,
)

/** The numbers now on a form, in the order "Next" goes through them, and the one the pad types into. */
internal class NumberForm(
    private val numbers: List<PlanNumber>,
    private val selected: PlanNumber?,
    private val entry: NumberEntry,
    private val onSelect: (String?) -> Unit,
) {
    val isTyping get() = selected != null

    /** Passes on what was typed. A tap can come before the screen was drawn again. */
    fun commit() {
        val typed = entry.value
        if (selected != null && !same(typed, selected.value)) selected.write(typed)
    }

    fun select(id: String?) {
        commit()
        onSelect(id)
    }

    /** Shows the numbers with these [ids], next to each other. */
    @Composable
    fun Fields(vararg ids: String) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (number in ids.mapNotNull { id -> numbers.firstOrNull { it.id == id } }) {
                val isSelected = number.id == selected?.id
                val view = remember { BringIntoViewRequester() }
                // The pad covers part of the page, and "Next" can move to a number further down.
                LaunchedEffect(isSelected) { if (isSelected) view.bringIntoView() }
                LabNumberField(
                    label = number.label,
                    entry = if (isSelected) entry else remember(number.value) { NumberEntry(number.value, number.decimals, number.digits) },
                    selected = isSelected,
                    onSelect = { if (!isSelected) select(number.id) },
                    modifier = Modifier.weight(1f).bringIntoViewRequester(view),
                    unit = number.unit,
                )
            }
        }
    }

    /** For the bottom of the page. */
    @Composable
    fun ColumnScope.Pad() {
        val number = selected ?: return
        val next = numbers.getOrNull(numbers.indexOf(number) + 1)
        LaunchedEffect(entry.value) { commit() }
        LabNumberPad(entry, action = if (next == null) "Done" else "Next", onAction = { select(next?.id) }, step = number.step)
    }
}

private fun same(a: BigDecimal?, b: BigDecimal?) = if (a == null || b == null) a == b else a.compareTo(b) == 0

@Composable
internal fun rememberNumberForm(numbers: List<PlanNumber>): NumberForm {
    var id by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = numbers.firstOrNull { it.id == id }
    val focus = LocalFocusManager.current
    val entry = rememberNumberEntry(selected?.value, selected?.decimals ?: 0, selected?.digits ?: 4, key = selected?.id)
    return NumberForm(numbers, selected, entry) {
        if (it != null) focus.clearFocus()
        id = it
    }
}
