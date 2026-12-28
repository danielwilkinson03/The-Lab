package com.thelab.app

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.navigation3.runtime.NavKey
import com.thelab.core.LabFeature
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.TodayCard
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabSwitchRow
import com.thelab.core.ui.LabTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** What is on Today, and in which order. */
@Serializable
data object ArrangeToday : NavKey

@Composable
internal fun ArrangeTodayScreen(features: List<LabFeature>, onBack: () -> Unit) {
    val layout = rememberTodayLayout()
    val visibility = LocalFeatureVisibility.current
    val cards = layout.arrange(features, visibility)
    var ordering by rememberSaveable { mutableStateOf(false) }
    // Takes back what the last button did, until something else is changed.
    var before by remember { mutableStateOf<(() -> Unit)?>(null) }
    LabScreen(title = "Customize Today", onBack = onBack) {
        // Two pages, so that no switch moves away from under a finger when a card comes or goes.
        LabChoice(listOf(false, true), ordering, { if (it) "Order" else "Cards" }, { ordering = it })
        if (ordering) {
            LabCard(title = "From top to bottom", icon = LabIcons.list) {
                LabHint(if (cards.on.isEmpty()) "Turn on a card first." else "Drag a handle on the right up or down.")
                DragList(cards = { layout.arrange(features, visibility).on }, hueOf = { it.hueIn(features) }) { card, to ->
                    before = null
                    layout.move(card, to, features, visibility)
                }
            }
        } else {
            val all = (cards.on + cards.off).map { it.id }.toSet()
            for ((type, ofType) in cardsOf(features).filter { it.id in all }.groupBy { it.type }.toSortedMap()) {
                LabCard(title = type.label) {
                    for (card in ofType) {
                        LabHued(card.hueIn(features)) {
                            LabSwitchRow(card.label, cards.on.any { it.id == card.id }, onChange = {
                                before = null
                                if (it) layout.turnOn(card, features, visibility) else layout.turnOff(card, features, visibility)
                            }, description = card.description, icon = card.icon)
                        }
                    }
                }
            }
            LabHint("A new card comes last. Nothing you logged changes, whatever is on this page.")
        }
        val undo = before
        if (undo != null) {
            LabSecondaryButton("Undo: back to my own page", onClick = {
                undo()
                before = null
            })
        } else {
            // Those that share their switch with Settings aren't part of the layout's own choice.
            val hidden = cards.off.filter { it.startsOn && it.id == it.part?.id }
            LabSecondaryButton("Back to the usual cards and order", enabled = layout.choice != TodayLayout.Choice() || hidden.isNotEmpty(), onClick = {
                val mine = layout.choice
                before = {
                    layout.choose(mine)
                    hidden.forEach { visibility.setShown(it.id, false) }
                }
                layout.choose(TodayLayout.Choice())
                hidden.forEach { visibility.setShown(it.id, true) }
            })
        }
    }
}

/**
 * Rows that are dragged by a handle. The others make room as soon as the dragged one is halfway past them, and the page
 * scrolls along near its edges. Screen readers get Move up and Move down instead.
 *
 * @param cards read again after every move, also within one drag.
 */
@Composable
private fun DragList(cards: () -> List<TodayCard>, hueOf: (TodayCard) -> LabHue, onMove: (card: TodayCard, to: TodayCard) -> Unit) {
    val move by rememberUpdatedState(onMove)
    val list by rememberUpdatedState(cards)
    var held by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableMapOf<String, Int>() }
    val column = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val view = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val scrolling = remember { arrayOfNulls<Job>(1) }

    fun top(id: String) = list().takeWhile { it.id != id }.sumOf { heights[it.id] ?: 0 }

    /** [to] is where the top of the row should be, in the list. */
    fun dragTo(id: String, to: Float) {
        while (true) {
            val now = list()
            val at = now.indexOfFirst { it.id == id }
            if (at < 0) return
            val away = to - top(id)
            val next = now.getOrNull(if (away > 0) at + 1 else at - 1)
            // Stays within the list.
            if (next == null) return run { offset = 0f }
            val height = heights[next.id] ?: return
            offset = away
            if (away in -height / 2f..height / 2f) break
            move(now[at], next)
        }
        val height = heights[id] ?: return
        val width = column[0]?.takeIf { it.isAttached }?.size?.width ?: return
        if (scrolling[0]?.isActive != true) scrolling[0] = scope.launch { view.bringIntoView(Rect(0f, to - height, width.toFloat(), to + 2 * height)) }
    }

    Column(Modifier.fillMaxWidth().bringIntoViewRequester(view).onPlaced { column[0] = it }) {
        val shown = cards()
        shown.forEachIndexed { index, card ->
            key(card.id) {
                val isHeld = held == card.id
                val handle = remember { arrayOfNulls<LayoutCoordinates>(1) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .zIndex(if (isHeld) 1f else 0f)
                        .graphicsLayer { translationY = if (held == card.id) offset else 0f }
                        .background(if (isHeld) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.small)
                        .onSizeChanged { heights[card.id] = it.height }
                        .heightIn(min = 56.dp)
                        .semantics(mergeDescendants = true) {
                            customActions = listOfNotNull(
                                shown.getOrNull(index - 1)?.let { CustomAccessibilityAction("Move up") { move(card, it); true } },
                                shown.getOrNull(index + 1)?.let { CustomAccessibilityAction("Move down") { move(card, it); true } },
                            )
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LabHued(hueOf(card)) { Icon(painterResource(card.icon), contentDescription = null, Modifier.padding(end = 16.dp), tint = LabTheme.hue) }
                    Text(card.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Box(
                        Modifier
                            .size(56.dp)
                            .onPlaced { handle[0] = it }
                            .pointerInput(card.id) {
                                // Where in the row the finger is. Measured in the list, because rows move and the page scrolls.
                                var grabbedAt = 0f
                                fun inList(y: Float): Float? {
                                    val from = handle[0]?.takeIf { it.isAttached } ?: return null
                                    val to = column[0]?.takeIf { it.isAttached } ?: return null
                                    return to.localPositionOf(from, Offset(0f, y)).y
                                }
                                detectVerticalDragGestures(
                                    onDragStart = { start ->
                                        offset = 0f
                                        inList(start.y)?.let {
                                            grabbedAt = it - top(card.id)
                                            held = card.id
                                        }
                                    },
                                    onDragEnd = { held = null },
                                    onDragCancel = { held = null },
                                ) { change, _ ->
                                    change.consume()
                                    if (held == card.id) inList(change.position.y)?.let { dragTo(card.id, it - grabbedAt) }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.ic_drag), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
