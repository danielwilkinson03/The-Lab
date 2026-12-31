package com.thelab.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thelab.core.LabFeature
import com.thelab.core.LabTool
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.R
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabMotion
import com.thelab.core.ui.LabTheme

/**
 * The tabs of a notebook along the left edge, under the menu button, with the tools of the open tab next to them.
 * The page behind has the whole screen for itself until the menu button brings this out.
 */
@Composable
internal fun LabMenu(
    isOpen: Boolean,
    tabs: List<LabFeature>,
    current: LabFeature,
    padding: PaddingValues,
    onTab: (LabFeature) -> Unit,
    onTool: (LabTool) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(isOpen, onClose)
    AnimatedVisibility(isOpen, enter = LabMotion.pullOut, exit = LabMotion.putAway) {
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(TAB_OUT).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(padding).padding(bottom = 12.dp)) {
                // Right where the page has its menu button, so that a second tap there puts the menu away.
                Box(Modifier.padding(start = 4.dp, top = 16.dp, bottom = 6.dp).height(50.dp), contentAlignment = Alignment.Center) {
                    LabIconButton(R.drawable.ic_menu, "Close menu", onClose)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom)) {
                    for (tab in tabs) {
                        LabHued(tab.hue) {
                            Tab(tab, isOpen = tab == current, Modifier.weight(1f, fill = false)) {
                                onClose()
                                onTab(tab)
                            }
                        }
                    }
                }
            }
            LabHued(current.hue) {
                Tools(current, padding) {
                    onClose()
                    onTool(it)
                }
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.7f))
                    .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose)
                    // A screen reader has the button for this.
                    .clearAndSetSemantics {},
            )
        }
    }
}

/** What the open tab leads straight to. */
@Composable
private fun Tools(tab: LabFeature, padding: PaddingValues, onTool: (LabTool) -> Unit) {
    val visibility = LocalFeatureVisibility.current
    Row(Modifier.width(272.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(padding).padding(vertical = 16.dp)) {
            Text(
                tab.label,
                Modifier.padding(start = 16.dp, bottom = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.headlineMedium,
            )
            for (tool in tab.tools.filter { it.isShown(visibility) }) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onTool(tool) }.heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(tool.icon), contentDescription = null, tint = LabTheme.hue)
                    Text(tool.label, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        Box(Modifier.width(4.dp).fillMaxHeight().background(LabTheme.hue))
    }
}

/** One tab, with its name on its side. The open one is pulled out a little further. */
@Composable
private fun Tab(tab: LabFeature, isOpen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val corners = MaterialTheme.shapes.small
    Column(
        modifier
            .width(if (isOpen) TAB_OUT else TAB_IN)
            .heightIn(max = 140.dp)
            .fillMaxHeight()
            .background(LabTheme.hue, RoundedCornerShape(topStart = NO_CORNER, bottomStart = NO_CORNER, topEnd = corners.topEnd, bottomEnd = corners.bottomEnd))
            .selectable(isOpen, role = Role.Tab, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(painterResource(tab.icon), contentDescription = null, Modifier.size(24.dp), tint = LabTheme.onHue)
        Text(
            tab.label,
            Modifier.weight(1f, fill = false).onItsSide(),
            color = LabTheme.onHue,
            maxLines = 1,
            // Shrinks at large text sizes, because five tabs leave no room for a longer word.
            autoSize = TextAutoSize.StepBased(8.sp, MaterialTheme.typography.titleMedium.fontSize),
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

private val TAB_IN = 48.dp
private val TAB_OUT = 60.dp
private val NO_CORNER = CornerSize(0.dp)

/** Turns something by a quarter, to be read from top to bottom, and gives it the room it takes that way. */
private fun Modifier.onItsSide() = layout { measurable, room ->
    val turned = measurable.measure(Constraints(maxWidth = room.maxHeight, maxHeight = room.maxWidth))
    layout(turned.height, turned.width) {
        turned.placeWithLayer((turned.height - turned.width) / 2, (turned.width - turned.height) / 2) {
            rotationZ = 90f
            transformOrigin = TransformOrigin.Center
        }
    }
}
