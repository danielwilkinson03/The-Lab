package com.thelab.app

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.thelab.core.LabFeature
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.LocalUnsavedWork
import com.thelab.core.Navigator
import com.thelab.core.UnsavedWork
import com.thelab.core.WholeScreen
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabPaper
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.changing

/**
 * The frame around every screen: the tab bar, and which screens are open in each tab.
 *
 * @param link where to go, from `openAppAt`. A hidden feature's link opens nothing.
 */
@Composable
fun LabShell(features: List<LabFeature>, link: String? = null, onLinkOpened: () -> Unit = {}) {
    val tabs = remember(features) { listOf(TodayFeature(features)) + features }
    val stacks = tabs.map { rememberNavBackStack(it.home) }
    val selected = rememberSaveable { mutableIntStateOf(0) }
    val visibility = LocalFeatureVisibility.current
    // A hidden tab keeps its place in these lists, so showing or hiding one never mixes up the others.
    val isShown = { index: Int -> visibility.isShown(tabs[index].id) }
    val unsaved = LocalUnsavedWork.current
    val navigator = remember(tabs, visibility) { TabNavigator(tabs, stacks, selected, isShown, unsaved) }

    LaunchedEffect(link) {
        if (link == null) return@LaunchedEffect
        tabs.filter { visibility.isShown(it.id) }.forEach { feature ->
            feature.screenAt(link)?.let { screen ->
                navigator.open(feature.home)
                navigator.openFresh(screen)
            }
        }
        onLinkOpened()
    }

    val entryProvider = remember(tabs, navigator) {
        val screens = tabs.map { tab -> tab.hue to entryProvider<NavKey>(fallback = { NOT_HERE }) { with(tab) { screens(navigator) } } }
        val provider: (NavKey) -> NavEntry<NavKey> = { key ->
            val (hue, entry) = screens.firstNotNullOfOrNull { (hue, find) -> find(key).takeIf { it !== NOT_HERE }?.let { hue to it } } ?: error("No screen for $key")
            // In the color of the tab it is from, also when another tab opened it.
            NavEntry(navEntry = entry) { LabHued(hue) { entry.Content() } }
        }
        provider
    }
    // Every tab keeps its open screens and their contents while another tab is showing.
    val entries = stacks.map { stack ->
        rememberDecoratedNavEntries(
            backStack = stack,
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            entryProvider = entryProvider,
        )
    }

    val edge = MaterialTheme.colorScheme.outline
    LabPaper {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            bottomBar = {
                val shown = tabs.indices.filter(isShown)
                if (shown.size > 1 && navigator.screen !is WholeScreen) {
                    val edged = Modifier.drawWithContent {
                        drawContent()
                        drawRect(edge, size = size.copy(height = 1.dp.toPx()))
                    }
                    NavigationBar(edged) {
                        shown.forEach { index ->
                            NavigationBarItem(
                                selected = index == navigator.tab,
                                onClick = { navigator.selectTab(index) },
                                icon = { LabHued(tabs[index].hue) { TabIcon(tabs[index].icon, isSelected = index == navigator.tab) } },
                                colors = NavigationBarItemDefaults.colors(indicatorColor = Color.Transparent, selectedTextColor = MaterialTheme.colorScheme.onSurface),
                                // Shrinks a little at large text sizes, because five tabs leave no room for a longer word.
                                label = { Text(tabs[index].label, maxLines = 1, autoSize = TextAutoSize.StepBased(8.sp, LocalTextStyle.current.fontSize)) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            NavDisplay(
                // Today sits underneath the other tabs, so the back gesture returns there before leaving the app.
                entries = if (navigator.tab == 0) entries[0] else entries[0] + entries[navigator.tab],
                onBack = navigator::back,
                modifier = Modifier.padding(padding).consumeWindowInsets(padding).imePadding(),
                transitionSpec = { if (entries.isTabSwitch(initialState, targetState)) ScreenMotion.switchTab else ScreenMotion.open },
                popTransitionSpec = { if (entries.isTabSwitch(initialState, targetState)) ScreenMotion.switchTab else ScreenMotion.close },
                predictivePopTransitionSpec = { ScreenMotion.backGesture },
            )
        }
    }
}

/** For a key that another tab has the screen of. */
private val NOT_HERE = NavEntry<NavKey>(object : NavKey {}) {}

/** Every icon has its tab's color. The one on screen is in a solid box with small corners, where Material would draw a pill. */
@Composable
private fun TabIcon(@DrawableRes icon: Int, isSelected: Boolean) {
    val hue = LabTheme.hue
    Box(
        Modifier.size(56.dp, 32.dp).background(changing(if (isSelected) hue else hue.copy(alpha = 0f)), MaterialTheme.shapes.small),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = changing(if (isSelected) LabTheme.onHue else hue))
    }
}

private class TabNavigator(
    private val tabs: List<LabFeature>,
    private val stacks: List<NavBackStack<NavKey>>,
    selected: MutableIntState,
    private val isShown: (Int) -> Boolean,
    private val unsaved: UnsavedWork,
) : Navigator {
    private var selected by selected
    private val homes = tabs.map { it.home }

    /** The tab on screen. Today can't be hidden, so it stands in for a tab that is. */
    val tab get() = if (isShown(selected)) selected else 0

    val screen get() = stacks[tab].last()

    /** Tapping the tab that is already showing goes back to its first screen. */
    fun selectTab(index: Int) {
        if (index == tab) unsaved.ask?.let { return it() }
        if (index == tab) while (stacks[index].size > 1) stacks[index].removeAt(stacks[index].lastIndex)
        selected = index
    }

    override fun open(screen: NavKey) {
        val home = homes.indexOf(screen)
        when {
            home >= 0 -> selected = home
            // A quick double tap must not open the same screen twice.
            stacks[tab].last() != screen -> stacks[tab].add(screen)
        }
    }

    override fun openFresh(screen: NavKey) {
        val stack = stacks[tab]
        if (screen !in homes) while (stack.size > 1 && stack.last()::class == screen::class) stack.removeAt(stack.lastIndex)
        open(screen)
    }

    override fun openLink(link: String) {
        tabs.indices.filter(isShown).firstNotNullOfOrNull { tabs[it].screenAt(link) }?.let(::open)
    }

    override fun close(screen: NavKey) {
        // The same screen can be open in two tabs. The one on screen is the one that asked.
        (listOf(stacks[tab]) + stacks).find { it.size > 1 && it.last() == screen }?.let { it.removeAt(it.lastIndex) }
    }

    override fun back() {
        if (stacks[tab].size > 1) stacks[tab].removeAt(stacks[tab].lastIndex) else selected = 0
    }
}
