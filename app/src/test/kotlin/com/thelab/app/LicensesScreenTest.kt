package com.thelab.app

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class LicensesScreenTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    @Test
    fun everyLicenseInTheAppCanBeRead() {
        assertEquals(app.activity.assets.list("licenses")!!.sorted(), CREDITS.map { it.file }.sorted())
        app.onNodeWithContentDescription("Settings").performClick()
        app.onNodeWithText("Licenses").performScrollTo().performClick()
        app.onAllNodes(hasText("Show the license")).onFirst().performClick()
        app.waitUntil(10_000) { app.onAllNodes(hasText("Permission is hereby granted", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        app.onNode(isRoot()).saveScreenshot("licenses")
    }
}
