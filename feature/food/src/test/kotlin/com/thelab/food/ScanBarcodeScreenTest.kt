package com.thelab.food

import android.Manifest
import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.thelab.core.data.CustomFood
import com.thelab.core.data.Nutrients
import com.thelab.core.ui.LabTheme
import com.thelab.food.library.Food
import com.thelab.food.library.FoodOrigin
import com.thelab.food.library.Measure
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class ScanBarcodeScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val oats = Food("test-1", "Made-up oats", "Sample Brand", FoodOrigin.LABEL, Measure.GRAMS, BigDecimal(100), Nutrients.UNKNOWN, emptyList(), "36000291452")
    private val events = mutableListOf<String>()
    private var see: (String?) -> Unit = {}
    private var isLit = false
    private var onPhone: suspend (String) -> Food? = { barcode -> oats.takeIf { barcode == "0036000291452" } }
    private var online: suspend (String) -> CustomFood? = { null }

    private val pretendCamera: CameraView = { lit, onSee, _, modifier ->
        see = onSee
        isLit = lit
        Box(modifier.background(Color.DarkGray))
    }

    @Before
    fun allowCamera() = shadowOf(RuntimeEnvironment.getApplication() as Application).grantPermissions(Manifest.permission.CAMERA)

    private class TestLifecycleOwner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private fun show(owner: LifecycleOwner = TestLifecycleOwner(), camera: CameraView = pretendCamera) = compose.setContent {
        CompositionLocalProvider(LocalLifecycleOwner provides owner) { LabTheme {
            ScanBarcodeScreen(
                find = { onPhone(it) },
                findOnline = { online(it) },
                onBack = { events += "back" },
                onFound = { events += "found ${it.name}" },
                onUnknown = { barcode, food -> events += "unknown $barcode ${food?.name}" },
                camera = camera,
            )
        } }
    }

    private fun scan(barcode: String) = compose.runOnIdle { repeat(2) { see(barcode) } }

    @Test
    fun aKnownBarcodeOpensItsFoodOnce() {
        show()
        compose.onRoot().saveScreenshot("scan-barcode")
        scan("0036000291452")
        compose.runOnIdle { repeat(5) { see("0036000291452") } }
        compose.runOnIdle { assertEquals(listOf("found Made-up oats"), events) }
    }

    @Test
    fun anUnknownBarcodeLeadsStraightToAddingTheFood() {
        show()
        scan("4006381333931")
        compose.runOnIdle { assertEquals(listOf("unknown 4006381333931 null"), events) }
    }

    @Test
    fun whatIsFoundOnlineFillsInTheNewFood() {
        online = { CustomFood("Made-up bar", null, "4006381333931", "1 bar", 40_000, null, Nutrients.UNKNOWN) }
        show()
        scan("4006381333931")
        compose.runOnIdle { assertEquals(listOf("unknown 4006381333931 Made-up bar"), events) }
    }

    @Test
    fun withoutAConnectionTheFoodCanStillBeAdded() {
        online = { throw IOException("no signal") }
        show()
        scan("4006381333931")
        compose.onNodeWithText("Not on this phone").assertIsDisplayed()
        compose.onRoot().saveScreenshot("scan-no-connection")
        compose.onNodeWithText("Add it from the label").performClick()
        compose.runOnIdle { assertEquals(listOf("unknown 4006381333931 null"), events) }
    }

    @Test
    fun tryingAgainWorksOnceThereIsAConnection() {
        online = { throw IOException("no signal") }
        show()
        scan("4006381333931")
        compose.onNodeWithText("Try again").assertIsDisplayed()
        online = { null }
        compose.onNodeWithText("Try again").performClick()
        compose.runOnIdle { assertEquals(listOf("unknown 4006381333931 null"), events) }
    }

    @Test
    fun goingBackToTheCameraDoesNotWaitForASlowAnswer() {
        online = { withContext(NonCancellable) { CompletableDeferred<CustomFood?>().await() } }
        show()
        compose.onNodeWithText("Type the number").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("4006381333931")
        compose.onNodeWithText("Find food").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        scan("0036000291452")
        compose.runOnIdle { assertEquals(listOf("found Made-up oats"), events) }
    }

    @Test
    fun aFoodListThatCannotBeOpenedCanBeTriedAgain() {
        val works = onPhone
        onPhone = { throw IllegalStateException("the phone is full") }
        show()
        scan("0036000291452")
        compose.onNodeWithText("couldn't be opened", substring = true).assertIsDisplayed()
        onPhone = works
        compose.onNodeWithText("Try again").performClick()
        compose.runOnIdle { assertEquals(listOf("found Made-up oats"), events) }
    }

    @Test
    fun aTypedNumberSurvivesALostConnection() {
        online = { throw IOException("no signal") }
        show()
        compose.onNodeWithText("Type the number").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("4006381333931")
        compose.onNodeWithText("Find food").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("4006381333931").assertIsDisplayed()
    }

    @Test
    fun anAnswerThatComesAfterLeavingOpensNothing() {
        val answer = CompletableDeferred<CustomFood?>()
        online = { answer.await() }
        val owner = TestLifecycleOwner()
        show(owner = owner)
        scan("4006381333931")
        compose.onNodeWithText("Looking it up…").assertIsDisplayed()
        // What navigation does to a page while it fades out.
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        answer.complete(null)
        compose.runOnIdle { assertEquals(emptyList<String>(), events) }
    }

    @Test
    fun aFoodOnThePhoneIsNeverLookedUpOnline() {
        online = { error("asked online for $it") }
        show()
        scan("0036000291452")
        compose.runOnIdle { assertEquals(listOf("found Made-up oats"), events) }
    }

    @Test
    fun aStoreLabelSaysToSearchInstead() {
        online = { error("asked online for $it") }
        show()
        scan("0212345678903")
        compose.onNodeWithText("Search for the food by name instead", substring = true).assertIsDisplayed()
        // The camera keeps going, so the next package still works.
        scan("0036000291452")
        compose.runOnIdle { assertEquals(listOf("found Made-up oats"), events) }
    }

    @Test
    fun theLightTurnsOnAndOff() {
        show()
        compose.onNodeWithContentDescription("Turn on the light").performClick()
        compose.runOnIdle { assertEquals(true, isLit) }
        compose.onNodeWithContentDescription("Turn off the light").performClick()
        compose.runOnIdle { assertEquals(false, isLit) }
    }

    @Test
    fun aNumberCanBeTyped() {
        show()
        compose.onNodeWithText("Type the number").performClick()
        compose.onNodeWithText("Find food").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("03600029145")
        compose.onNodeWithText("Find food").performClick()
        compose.onNodeWithText("doesn't add up", substring = true).assertIsDisplayed()
        compose.onRoot().saveScreenshot("scan-type-number")
        compose.onNode(hasSetTextAction()).performTextInput("2")
        compose.onNodeWithText("Find food").performClick()
        compose.runOnIdle { assertEquals(listOf("found Made-up oats"), events) }
    }

    @Test
    fun withoutTheCameraItExplainsAndTypingStillWorks() {
        shadowOf(RuntimeEnvironment.getApplication() as Application).denyPermissions(Manifest.permission.CAMERA)
        show()
        compose.onNodeWithText("Scanning needs the camera").assertIsDisplayed()
        compose.onRoot().saveScreenshot("scan-no-permission")
        compose.onNodeWithText("Type the number").performClick()
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
    }

    @Test
    fun aCameraThatFailsCanBeTriedAgain() {
        var fail = {}
        show { _, _, onFail, _ -> fail = onFail }
        compose.runOnIdle { fail() }
        compose.onNodeWithText("The camera didn't open").assertIsDisplayed()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithContentDescription("Turn on the light").assertIsDisplayed()
    }
}
