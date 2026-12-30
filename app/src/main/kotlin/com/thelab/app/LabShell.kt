package com.thelab.app

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import com.thelab.core.ui.LocalOpenMenu

/**
 * The frame around every screen: the menu with the tabs, and which screens are open in each tab.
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

    // Not kept when Android restarts the app: it comes back on the page itself.
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(link) {
        if (link == null) return@LaunchedEffect
        menuOpen = false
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

    val keyboard = LocalSoftwareKeyboardController.current
    val openMenu = {
        keyboard?.hide()
        menuOpen = true
    }
    LabPaper {
        Scaffold(containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) { padding ->
            CompositionLocalProvider(LocalOpenMenu provides openMenu.takeIf { navigator.screen !is WholeScreen }) {
                NavDisplay(
                    // Today sits underneath the other tabs, so the back gesture returns there before leaving the app.
                    entries = if (navigator.tab == 0) entries[0] else entries[0] + entries[navigator.tab],
                    onBack = navigator::back,
                    // A screen reader stays in the menu while it covers the page.
                    modifier = Modifier.then(if (menuOpen) Modifier.clearAndSetSemantics {} else Modifier).padding(padding).consumeWindowInsets(padding).imePadding(),
                    transitionSpec = { if (entries.isTabSwitch(initialState, targetState)) ScreenMotion.switchTab else ScreenMotion.open },
                    popTransitionSpec = { if (entries.isTabSwitch(initialState, targetState)) ScreenMotion.switchTab else ScreenMotion.close },
                    predictivePopTransitionSpec = { ScreenMotion.backGesture },
                )
            }
            LabMenu(
                isOpen = menuOpen,
                tabs = tabs.indices.filter(isShown).map { tabs[it] },
                current = tabs[navigator.tab],
                padding = padding,
                onTab = { navigator.selectTab(tabs.indexOf(it)) },
                onTool = { navigator.openFresh(it.screen()) },
                onClose = { menuOpen = false },
            )
        }
    }
}

/** For a key that another tab has the screen of. */
private val NOT_HERE = NavEntry<NavKey>(object : NavKey {}) {}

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
