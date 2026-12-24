package com.thelab.core

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey

/**
 * One tab of the app. The app shell only knows about this interface, so a feature can be built
 * entirely inside its own module.
 */
interface LabFeature {
    /** Remembers whether this feature is hidden. Never change it once released, or a hidden feature comes back. */
    val id: String

    /**
     * The tab's first screen. This and every other screen's key must be `@Serializable` and not
     * `private`, so that Android can reopen the app where it was. A private key crashes the app.
     */
    val home: NavKey

    /** The tab's name, kept short enough for the bottom bar. */
    val label: String

    @get:DrawableRes
    val icon: Int

    /** Smaller pieces the owner can hide on their own. Each one gets a switch in Settings. */
    val parts: List<FeaturePart> get() = emptyList()

    /** Registers every screen of the feature, [home] included, with `entry<Key> { ... }`. */
    fun EntryProviderScope<NavKey>.screens(navigator: Navigator)

    /** What the feature shows on the shared Today screen. */
    @Composable
    fun TodayCard(navigator: Navigator)
}

/**
 * An optional piece of a feature, such as barcode scanning. Show it only when `isShown(part)` is true.
 *
 * @property id starts with the feature's id, such as "food.barcode", and never changes once released.
 */
data class FeaturePart(val id: String, val label: String, val description: String? = null)

interface Navigator {
    /** Opens a screen on top of the current one, or switches tab when [screen] is a feature's home. */
    fun open(screen: NavKey)

    fun back()
}

/**
 * Lets a half-filled form stop a tap on its own tab from throwing it away. While [ask] is set, that tap calls it
 * instead of closing the form. Other tabs can still be opened, because the form stays as it is meanwhile.
 */
class UnsavedWork {
    var ask: (() -> Unit)? = null
}

val LocalUnsavedWork = staticCompositionLocalOf { UnsavedWork() }
