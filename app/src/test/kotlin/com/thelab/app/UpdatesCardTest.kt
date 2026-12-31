package com.thelab.app

import android.content.Intent
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class UpdatesCardTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    @Test
    fun aNewerVersionIsFetchedByTheBrowser() {
        app.onNodeWithContentDescription("Settings").performClick()
        app.onNode(hasText("You have version ${BuildConfig.VERSION_NAME}.", substring = true)).performScrollTo()
        for ((button, address) in listOf("See the newest version" to NEWEST_RELEASE, "Download it" to NEWEST_APP)) {
            app.onNodeWithText(button).performScrollTo().performClick()
            app.waitForIdle()
            val opened = shadowOf(app.activity).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, opened.action)
            assertEquals(address, opened.dataString)
        }
        app.onNode(isRoot()).saveScreenshot("settings-updates")
    }
}
