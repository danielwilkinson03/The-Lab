package com.thelab.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.thelab.testing.PIXEL_9_PRO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class LabMotionTest {
    @get:Rule
    val compose = createComposeRule()

    /** Lets time go by one frame at a time, so that everything that waits for a frame gets its turn. */
    private fun pass(millis: Long) {
        val end = compose.mainClock.currentTime + millis
        while (compose.mainClock.currentTime < end) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
    }

    @Test
    fun aBarMovesFromWhereItWasLastSeen() {
        var share by mutableFloatStateOf(0.5f)
        val seen = mutableListOf<Float>()
        val tester = StateRestorationTester(compose)
        tester.setContent { seen += rememberMoving(share).value }
        compose.waitForIdle()
        assertEquals(0.5f, seen.last())

        // Back on the page with nothing new: nothing moves.
        seen.clear()
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(setOf(0.5f), seen.toSet())

        // More than all of it fills the bar, and it gets there in time.
        compose.mainClock.autoAdvance = false
        seen.clear()
        share = 1.4f
        pass(LabMotion.MOVE_MILLIS / 2L)
        assertTrue("${seen.last()}", seen.last() > 0.5f && seen.last() < 1f)
        pass(LabMotion.MOVE_MILLIS / 2L + 50)
        assertEquals(1f, seen.last())
        assertTrue(seen == seen.sorted())
    }

    @Test
    fun whatComesInCanBeTappedAtOnceAndMovesNothingElse() {
        var shown by mutableStateOf(false)
        var taps by mutableIntStateOf(0)
        compose.setContent {
            LabTheme {
                Column(Modifier.fillMaxWidth()) {
                    if (shown) LabSecondaryButton("Undo", { taps++ }, Modifier.comesIn())
                    Text("Below")
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        shown = true
        pass(48)
        val below = compose.onNodeWithText("Below").getUnclippedBoundsInRoot()
        compose.onNodeWithText("Undo").performClick()
        pass(32)
        assertEquals(1, taps)
        pass(500)
        assertEquals(below, compose.onNodeWithText("Below").getUnclippedBoundsInRoot())
    }

    @Test
    fun turningAPageLeavesOnlyTheNewOne() {
        var page by mutableIntStateOf(1)
        compose.setContent { LabTheme { Row { LabTurn(page) { Text("Page $it") } } } }
        compose.onNodeWithText("Page 1").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        page = 2
        pass(LabMotion.QUICK_MILLIS + 50L)
        compose.onNodeWithText("Page 2").assertIsDisplayed()
        compose.onNodeWithText("Page 1").assertDoesNotExist()
    }
}
