package com.thelab.core

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey

/**
 * One tab of the app. The app shell only knows about this interface, so a feature can be built
 * entirely inside its own module.
 */
interface LabFeature {
    /**
     * The tab's first screen. This and every other screen's key must be `@Serializable` and not
     * `private`, so that Android can reopen the app where it was. A private key crashes the app.
     */
    val home: NavKey

    /** The tab's name, kept short enough for the bottom bar. */
    val label: String

    @get:DrawableRes
    val icon: Int

    /** Registers every screen of the feature, [home] included, with `entry<Key> { ... }`. */
    fun EntryProviderScope<NavKey>.screens(navigator: Navigator)

    /** What the feature shows on the shared Today screen. */
    @Composable
    fun TodayCard(navigator: Navigator)
}

interface Navigator {
    /** Opens a screen on top of the current one, or switches tab when [screen] is a feature's home. */
    fun open(screen: NavKey)

    fun back()
}
