package com.thelab.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.thelab.core.data.AutoMode
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.data.WEEKLY_TARGETS
import com.thelab.core.data.doWhenAsked
import com.thelab.core.data.modeOf
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.OffsetDateTime

/** Chooses what may happen by itself, and undoes made-up changes, in the real app. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class AutomaticScreenTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    private val today = LocalDate.now()
    private val store get() = LabStore.of(app.activity)

    private fun targets(day: LocalDate, kcal: Long) = Targets(day, Nutrients(kcal * 1000, 160_000, null, null, null), null, null)

    private fun targetNow() = runBlocking { store.read { inForce(TARGETS, today) } }!!.data.everyDay.energyCal!! / 1000

    /** One week's update after the other, each accepted. */
    private fun fill(kcal: List<Long>) = runBlocking {
        store.edit { addVersion(TARGETS, targets(today.minusDays(100), kcal.first())) }
        kcal.zipWithNext().forEachIndexed { i, (old, new) ->
            val ago = 7L * (kcal.size - 2 - i)
            store.edit {
                doWhenAsked(WEEKLY_TARGETS, "Daily calories from $old kcal to $new kcal", "You burn about 2,600 kcal a day. Your pace needs about 250 kcal a day more than that.", OffsetDateTime.now().minusDays(ago)) {
                    addVersion(TARGETS, targets(today.minusDays(ago), new))
                }
            }
        }
    }

    private fun open() {
        app.onNodeWithContentDescription("Settings").performClick()
        app.onNodeWithText("Automatic changes").performScrollTo().performClick()
        app.onNode(hasText("Automatic changes") and isHeading()).assertIsDisplayed()
        waitFor("What changed")
    }

    private fun waitFor(text: String) {
        app.waitUntil(10_000) { app.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun picture(name: String) = app.onNode(isRoot()).saveScreenshot(name)

    @Test
    fun choosesWhatMayHappen() {
        open()
        waitFor("Nothing yet.")
        // The weekly update is the first one on the page.
        val asks = app.onAllNodesWithText("Ask me first")
        asks.onFirst().assertIsSelected()
        assertTrue("the weekly update can't happen by itself", app.onAllNodesWithText("Do it").fetchSemanticsNodes().size < asks.fetchSemanticsNodes().size)
        picture("automatic-empty")
        app.onAllNodesWithText("Off").onFirst().performClick()
        app.waitUntil(10_000) { runBlocking { store.read { modeOf(WEEKLY_TARGETS) } } == AutoMode.OFF }
        app.waitUntil(10_000) { app.onAllNodes(hasText("Off") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun undoesTheNewestChange() {
        fill(listOf(2700, 2750, 2850))
        open()
        waitFor("Today")
        picture("automatic-light")
        assertEquals("only the newest still can", 1, app.onAllNodes(hasContentDescription("Undo", substring = true)).fetchSemanticsNodes().size)
        app.onNodeWithContentDescription("Undo: Daily calories from 2750 kcal to 2850 kcal").performScrollTo().performClick()
        waitFor("You said yes. Undone.")
        assertEquals(2750L, targetNow())
        picture("automatic-undone")
    }

    @Test
    @Config(qualifiers = "+night")
    fun dark() {
        fill(listOf(2700, 2750, 2850))
        open()
        waitFor("Today")
        picture("automatic-dark")
    }

    @Test
    fun aLongListOpensInParts() {
        fill((0L..12L).map { 2500 + 10 * it })
        open()
        waitFor("2610 kcal to 2620 kcal")
        app.onNodeWithText("2500 kcal to 2510", substring = true).assertDoesNotExist()
        app.onNode(hasText("Show more") and hasClickAction()).performScrollTo().performClick()
        waitFor("2500 kcal to 2510")
        app.onNodeWithText("Show more").assertDoesNotExist()
    }
}
