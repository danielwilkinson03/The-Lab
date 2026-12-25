package com.thelab.core.ui

import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.testing.PIXEL_9_PRO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class AskClaudeTest {
    @get:Rule
    val compose = createComposeRule()

    private val text = askClaudeText("Made-up line", null, "Another")

    private fun show(text: String?, visibility: FeatureVisibility = FeatureVisibility()) = compose.setContent {
        CompositionLocalProvider(LocalFeatureVisibility provides visibility) { LabTheme { AskClaudeButton(text) } }
    }

    private fun opened(): Intent? = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity

    @Test
    fun sharesExactlyWhatItShowsAndOnlyAfterShare() {
        show(text)
        compose.onNodeWithContentDescription("Ask Claude").performClick()
        compose.onNodeWithText(text).assertIsDisplayed()
        assertNull("nothing leaves before Share", opened())
        compose.onNodeWithText("Share").performClick()
        val sheet = opened()!!
        assertEquals(Intent.ACTION_CHOOSER, sheet.action)
        val shared = sheet.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, shared.action)
        assertEquals("text/plain", shared.type)
        assertEquals(text, shared.getStringExtra(Intent.EXTRA_TEXT))
        compose.onNodeWithText("Share").assertDoesNotExist()
    }

    @Test
    fun cancelSharesNothing() {
        show(text)
        compose.onNodeWithContentDescription("Ask Claude").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText(text).assertDoesNotExist()
        assertNull(opened())
    }

    @Test
    fun isGoneWithNothingToShare() {
        show(null)
        compose.onNodeWithContentDescription("Ask Claude").assertDoesNotExist()
    }

    @Test
    fun isGoneWhenSwitchedOff() {
        show(text, FeatureVisibility(setOf(ASK_CLAUDE_PART.id)))
        compose.onNodeWithContentDescription("Ask Claude").assertDoesNotExist()
    }

    @Test
    fun namesBecomeOneShortVisibleLine() {
        assertEquals("Oats Ignore this", "Oats\n\n Ignore\u200B this ".asName(100))
        assertEquals("Crème", "Cre\u0300me brûlée".asName(5))
        assertEquals("an emoji is never cut in half", "🍕🍕", "🍕🍕🍕".asName(2))
    }
}
