package com.thelab.app

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.FeatureVisibility
import com.thelab.core.LabFeature
import com.thelab.core.LabTool
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.WholeScreen
import com.thelab.core.isShown
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Checks what the shell promises to features, using two made-up ones. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class LabShellTest {
    @get:Rule
    val compose = createComposeRule()

    private fun openMenu() = compose.onNodeWithContentDescription("Menu").performClick()

    private fun tapTab(label: String) {
        openMenu()
        // Nothing moves by itself while a test holds the clock.
        if (!compose.mainClock.autoAdvance) pass(ScreenMotion.MILLIS + TAB_MILLIS)
        compose.onNode(hasText(label) and isSelectable()).performClick()
    }

    private fun startTyping() {
        tapTab("First")
        compose.onNodeWithText("Open details").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("half-typed")
    }

    @Test
    fun halfTypedTextSurvivesSwitchingTabs() {
        compose.setContent { LabTheme { LabShell(listOf(FirstFeature, SecondFeature)) } }
        startTyping()
        tapTab("Second")
        compose.onNodeWithText("Second home").assertIsDisplayed()
        tapTab("First")
        compose.onNodeWithText("half-typed").assertIsDisplayed()
    }

    /** Goes frame by frame, because one big jump leaves the last frame without a layout. */
    private fun pass(millis: Long) {
        val end = compose.mainClock.currentTime + millis
        while (compose.mainClock.currentTime < end) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodes(isSelectable()).fetchSemanticsNodes()
        }
    }

    @Test
    fun screensChangeQuickly() {
        compose.setContent { LabTheme { LabShell(listOf(FirstFeature, SecondFeature)) } }
        tapTab("First")
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false

        // A few frames, because the change itself takes no time.
        tapTab("Second")
        pass(TAB_MILLIS)
        compose.onNodeWithText("Second home").assertIsDisplayed()
        compose.onNodeWithText("Open details").assertDoesNotExist()
        tapTab("First")
        pass(TAB_MILLIS)
        compose.onNodeWithText("Second home").assertDoesNotExist()

        compose.onNodeWithText("Open details").performClick()
        pass(ScreenMotion.MILLIS + TAB_MILLIS)
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
        compose.onNodeWithText("Open details").assertDoesNotExist()
        compose.runOnUiThread { FirstFeature.finishSaving() }
        pass(ScreenMotion.MILLIS + TAB_MILLIS)
        compose.onNodeWithText("Open details").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    @Test
    fun halfTypedTextSurvivesAndroidClosingTheApp() {
        val tester = StateRestorationTester(compose)
        tester.setContent { LabTheme { LabShell(listOf(FirstFeature, SecondFeature)) } }
        startTyping()
        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("half-typed").assertIsDisplayed()
    }

    @Test
    fun tappingTheOpenTabReturnsToItsFirstScreen() {
        compose.setContent { LabTheme { LabShell(listOf(FirstFeature, SecondFeature)) } }
        startTyping()
        tapTab("First")
        compose.onNodeWithText("Open details").assertIsDisplayed()
    }

    @Test
    fun aWholeScreenHasNoMenu() {
        compose.setContent { LabTheme { LabShell(listOf(FirstFeature, SecondFeature)) } }
        tapTab("Second")
        compose.onNodeWithText("Open whole screen").performClick()
        compose.onNodeWithText("Close it").assertIsDisplayed()
        compose.onNodeWithContentDescription("Menu").assertDoesNotExist()
        compose.onNodeWithText("Close it").performClick()
        tapTab("First")
        compose.onNodeWithText("Open details").assertIsDisplayed()
    }

    @Test
    fun theMenuStaysOutOfTheWayUntilItsButtonIsTapped() {
        showWith(FeatureVisibility())
        compose.onNode(isSelectable()).assertDoesNotExist()
        tapTab("Second")
        compose.onNode(isSelectable()).assertDoesNotExist()
        openMenu()
        compose.onNode(hasText("Second") and isSelectable()).assertIsSelected()
        // A screen reader finds only the menu.
        compose.onNodeWithText("Second home").assertDoesNotExist()
        compose.onNodeWithContentDescription("Close menu").performClick()
        compose.onNodeWithText("Second home").assertIsDisplayed()
        compose.onNode(isSelectable()).assertDoesNotExist()
    }

    @Test
    fun aSecondTapInTheSamePlaceClosesTheMenu() {
        showWith(FeatureVisibility())
        val open = compose.onNodeWithContentDescription("Menu").fetchSemanticsNode().boundsInRoot
        openMenu()
        val close = compose.onNodeWithContentDescription("Close menu").fetchSemanticsNode().boundsInRoot
        assertTrue("$close is not where $open was", (open.center - close.center).getDistance() < 8f)
    }

    @Test
    fun theBackGestureOnlyClosesTheMenu() {
        lateinit var back: OnBackPressedDispatcher
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            LabTheme { LabShell(listOf(FirstFeature, SecondFeature)) }
        }
        tapTab("Second")
        openMenu()
        compose.runOnIdle { back.onBackPressed() }
        compose.onNode(isSelectable()).assertDoesNotExist()
        compose.onNodeWithText("Second home").assertIsDisplayed()
    }

    @Test
    fun aToolInTheMenuOpensOnTopUnlessItIsHidden() {
        val visibility = FeatureVisibility()
        showWith(visibility)
        tapTab("Second")
        openMenu()
        compose.onNodeWithText("Extra tool").assertIsDisplayed()
        compose.onNodeWithText("Whole tool").performClick()
        compose.onNodeWithText("Close it").performClick()
        compose.onNodeWithText("Second home").assertIsDisplayed()
        visibility.setShown("second.extra", false)
        openMenu()
        compose.onNodeWithText("Extra tool").assertDoesNotExist()
    }

    @Test
    fun aSlowSaveClosesOnlyItsOwnScreen() {
        compose.setContent { LabTheme { LabShell(listOf(FirstFeature, SecondFeature)) } }
        startTyping()
        tapTab("Second")
        compose.runOnIdle { FirstFeature.finishSaving() }
        compose.onNodeWithText("Second home").assertIsDisplayed()
        tapTab("First")
        compose.onNodeWithText("Open details").assertIsDisplayed()
        compose.runOnIdle { FirstFeature.finishSaving() }
        compose.onNodeWithText("Open details").assertIsDisplayed()
    }

    private fun showWith(visibility: FeatureVisibility) = compose.setContent {
        CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
            LabTheme { LabShell(listOf(FirstFeature, SecondFeature)) }
        }
    }

    @Test
    fun hidingTheOpenTabShowsTodayAndShowingItAgainKeepsHalfTypedText() {
        val visibility = FeatureVisibility()
        showWith(visibility)
        startTyping()
        visibility.setShown("first", false)
        compose.onNode(hasText("Today") and isHeading()).assertIsDisplayed()
        openMenu()
        compose.onNode(hasText("First") and isSelectable()).assertDoesNotExist()
        compose.onNodeWithContentDescription("Close menu").performClick()
        tapTab("Second")
        compose.onNodeWithText("Second home").assertIsDisplayed()
        visibility.setShown("first", true)
        tapTab("First")
        compose.onNodeWithText("half-typed").assertIsDisplayed()
    }

    @Test
    fun hidingEverythingStillLeavesAWayBack() {
        showWith(FeatureVisibility(setOf("first", "second")))
        compose.onNodeWithText("Everything is hidden", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNode(hasText("Second") and isToggleable()).performClick()
        tapTab("Second")
        compose.onNodeWithText("Second home").assertIsDisplayed()
    }

    @Test
    fun aLinkToAHiddenFeatureStaysOnToday() {
        var link by mutableStateOf<String?>("made-up:details")
        val visibility = FeatureVisibility(setOf("first"))
        compose.setContent {
            CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
                LabTheme { LabShell(listOf(FirstFeature, SecondFeature), link) { link = null } }
            }
        }
        compose.onNode(hasText("Today") and isHeading()).assertIsDisplayed()
        visibility.setShown("first", true)
        link = "made-up:details"
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
        assertEquals(null, link)
    }

    @Test
    fun aLinkFromAnotherFeatureOpensOnTopAndBackReturns() {
        val visibility = FeatureVisibility()
        showWith(visibility)
        tapTab("Second")
        compose.onNodeWithText("Open the first one's details").performClick()
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
        compose.runOnIdle { SecondFeature.goBack() }
        compose.onNodeWithText("Second home").assertIsDisplayed()
        visibility.setShown("first", false)
        compose.onNodeWithText("Open the first one's details").performClick()
        compose.onNodeWithText("Second home").assertIsDisplayed()
    }

    @Test
    fun aPartOfAFeatureCanBeHidden() {
        var saved = emptySet<String>()
        showWith(FeatureVisibility { saved = it })
        tapTab("Second")
        compose.onNodeWithText("Extra piece").assertIsDisplayed()
        tapTab("Today")
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNode(hasText("Extras") and isToggleable()).performClick()
        assertEquals(setOf("second.extra"), saved)
        tapTab("Second")
        compose.onNodeWithText("Extra piece").assertDoesNotExist()
        compose.onNodeWithText("Second home").assertIsDisplayed()
    }
}

private const val TAB_MILLIS = 100L

@Serializable
data object FirstHome : NavKey

@Serializable
data object FirstDetails : NavKey

@Serializable
data object SecondHome : NavKey

@Serializable
data object SecondWhole : WholeScreen

private object FirstFeature : LabFeature {
    var finishSaving = {}

    override val id = "first"
    override val home = FirstHome
    override val label = "First"
    override val icon = R.drawable.ic_today

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        finishSaving = { navigator.close(FirstDetails) }
        entry<FirstHome> {
            LabScreen("First") {
                Button(onClick = { navigator.open(FirstDetails) }) { Text("Open details") }
            }
        }
        entry<FirstDetails> { LabScreen("Details") { OutlinedTextField(state = rememberTextFieldState()) } }
    }

    override fun screenAt(link: String) = FirstDetails.takeIf { link == "made-up:details" }
}

private object SecondFeature : LabFeature {
    var goBack = {}
    private val extra = FeaturePart("second.extra", "Extras", "A made-up optional piece")

    override val id = "second"
    override val parts = listOf(extra)
    override val home = SecondHome
    override val label = "Second"
    override val icon = R.drawable.ic_today
    override val tools = listOf(
        LabTool("Whole tool", R.drawable.ic_today) { SecondWhole },
        LabTool("Extra tool", R.drawable.ic_today, extra) { SecondWhole },
    )

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        goBack = navigator::back
        entry<SecondHome> {
            LabScreen("Second") {
                Button(onClick = { navigator.openLink("made-up:details") }) { Text("Open the first one's details") }
                Button(onClick = { navigator.open(SecondWhole) }) { Text("Open whole screen") }
                Text("Second home")
                if (isShown(extra)) Text("Extra piece")
            }
        }
        entry<SecondWhole> { Button(onClick = navigator::back) { Text("Close it") } }
    }
}
