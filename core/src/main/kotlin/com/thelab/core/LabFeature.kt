package com.thelab.core

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.data.Automation
import com.thelab.core.data.Reader
import com.thelab.core.data.WeekReview
import com.thelab.core.ui.LabHue
import java.time.OffsetDateTime
import java.time.ZonedDateTime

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

    /** The tab's name, kept short enough to stand on its side in the menu. */
    val label: String

    @get:DrawableRes
    val icon: Int

    /** The feature's color, on its icons and under its titles. Each feature has another one. */
    val hue: LabHue get() = LabHue.PLAIN

    /** Smaller pieces the owner can hide on their own. Each one gets a switch in Settings. */
    val parts: List<FeaturePart> get() = emptyList()

    /** What holding the app's icon offers. The launcher shows about four in all, so list only what is used most. */
    val shortcuts: List<AppShortcut> get() = emptyList()

    /** What the feature's tab in the menu leads straight to, most used first. Its first page needs no entry, because the tab itself opens that. */
    val tools: List<LabTool> get() = emptyList()

    /** What the feature does by itself. Each one gets a choice on the page for everything automatic, also while the feature is hidden. */
    val automations: List<Automation> get() = emptyList()

    /** Registers every screen of the feature, [home] included, with `entry<Key> { ... }`. */
    fun EntryProviderScope<NavKey>.screens(navigator: Navigator)

    /** The screen that a widget or shortcut opens with [link], made by [openAppAt]. `null` when the link isn't this feature's. */
    fun screenAt(link: String): NavKey? = null

    /** What the owner can put on the shared Today screen. Those that start there come first, in their usual order. */
    val todayCards: List<TodayCard> get() = emptyList()

    /**
     * What the owner could do [now] in this feature, for the one suggestion at the top of Today. Only things they planned
     * or have done before, and never something that is already done today.
     */
    @Composable
    fun nextSteps(navigator: Navigator, now: ZonedDateTime): NextSteps = NextSteps.NONE

    /**
     * What is worth changing for the week ahead, most important first, for the weekly review. [week] is the one it looks back on.
     * Only what helps now, in the owner's own numbers. An ordinary week has none. Leave out the parts that are hidden in
     * [visibility]. It isn't asked while everything is on hold.
     */
    fun Reader.weekTips(week: WeekReview, now: OffsetDateTime, context: Context, visibility: FeatureVisibility): List<WeekTip> = emptyList()
}

/**
 * An optional piece of a feature, such as barcode scanning. Show it only when `isShown(part)` is true.
 *
 * @property id starts with the feature's id, such as "food.barcode", and never changes once released.
 * @property startsOn `false` for what the owner has to turn on first, such as a sound. Never change it once released.
 * @property sample lets the owner hear or see what they just turned on in Settings.
 */
data class FeaturePart(val id: String, val label: String, val description: String? = null, val startsOn: Boolean = true, val sample: (suspend () -> Unit)? = null)

/**
 * A page that the menu leads straight to.
 *
 * @property icon one of [com.thelab.core.ui.LabIcons].
 * @property isShown `false` leaves it out, such as for a part the owner has hidden.
 * @property screen made at the moment of the tap, so that it can hold the time.
 */
class LabTool(val label: String, @get:DrawableRes val icon: Int, val isShown: (FeatureVisibility) -> Boolean = { true }, val screen: () -> NavKey) {
    /** Shown only while each of these [parts] is. */
    constructor(label: String, @DrawableRes icon: Int, vararg parts: FeaturePart, screen: () -> NavKey) :
        this(label, icon, { visibility -> parts.all(visibility::isShown) }, screen)
}

/** A screen without the menu, such as one to read from across a room. It needs its own way back. */
interface WholeScreen : NavKey

interface Navigator {
    /** Opens a screen on top of the current one, or switches tab when [screen] is a feature's home. */
    fun open(screen: NavKey)

    /** Like [open], but takes the place of a screen of the same kind that was left open on top. */
    fun openFresh(screen: NavKey) = open(screen)

    /**
     * Opens another feature's screen by its link, such as one from [foodOn], on top of the current one. Back returns
     * here. Does nothing when that feature is hidden.
     */
    fun openLink(link: String) = Unit

    fun back()

    /**
     * Goes back from [screen] once its work is saved. Does nothing if the owner already left it, so that a slow
     * save can't close whatever they opened next.
     */
    fun close(screen: NavKey) = back()
}

/**
 * Lets a half-filled form stop a tap on its own tab from throwing it away. While there is one, that tap calls [ask]
 * instead of closing the form. Other tabs can still be opened, because the form stays as it is meanwhile.
 */
class UnsavedWork {
    private val forms = mutableListOf<() -> Unit>()

    /** Asks about the form on top, when one form is open inside another. `null` when nothing is unsaved. */
    val ask: (() -> Unit)? get() = forms.lastOrNull()

    fun add(ask: () -> Unit) {
        forms += ask
    }

    fun remove(ask: () -> Unit) {
        forms -= ask
    }
}

val LocalUnsavedWork = staticCompositionLocalOf { UnsavedWork() }
