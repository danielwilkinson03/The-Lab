package com.thelab.app

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.thelab.core.LabFeature
import com.thelab.core.Navigator

/** The frame around every screen: the tab bar, and which screens are open in each tab. */
@Composable
fun LabShell(features: List<LabFeature>) {
    val tabs = remember(features) { listOf(TodayFeature(features)) + features }
    val stacks = tabs.map { rememberNavBackStack(it.home) }
    val selected = rememberSaveable { mutableIntStateOf(0) }
    val navigator = remember(tabs) { TabNavigator(tabs.map { it.home }, stacks, selected) }

    val entryProvider = remember(tabs, navigator) {
        entryProvider<NavKey> {
            tabs.forEach { tab -> with(tab) { screens(navigator) } }
        }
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

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = index == navigator.tab,
                        onClick = { navigator.selectTab(index) },
                        icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavDisplay(
            // Today sits underneath the other tabs, so the back gesture returns there before leaving the app.
            entries = if (navigator.tab == 0) entries[0] else entries[0] + entries[navigator.tab],
            onBack = navigator::back,
            modifier = Modifier.padding(padding).consumeWindowInsets(padding).imePadding(),
        )
    }
}

private class TabNavigator(
    private val homes: List<NavKey>,
    private val stacks: List<NavBackStack<NavKey>>,
    selected: MutableIntState,
) : Navigator {
    var tab by selected
        private set

    /** Tapping the tab that is already showing goes back to its first screen. */
    fun selectTab(index: Int) {
        if (index == tab) while (stacks[index].size > 1) stacks[index].removeAt(stacks[index].lastIndex)
        tab = index
    }

    override fun open(screen: NavKey) {
        val home = homes.indexOf(screen)
        if (home >= 0) tab = home else stacks[tab].add(screen)
    }

    override fun back() {
        if (stacks[tab].size > 1) stacks[tab].removeAt(stacks[tab].lastIndex) else tab = 0
    }
}
