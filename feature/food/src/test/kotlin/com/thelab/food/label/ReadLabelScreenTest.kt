package com.thelab.food.label

import android.Manifest
import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.thelab.core.data.CUSTOM_FOOD
import com.thelab.core.data.CustomFood
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.ui.LabTheme
import com.thelab.food.custom.EditFoodScreen
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.math.BigDecimal

/** Adds a food with a pretend camera. All numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class ReadLabelScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val tester by lazy { StateRestorationTester(compose) }
    private val app get() = RuntimeEnvironment.getApplication() as Application
    private val whole = LabelNumbers(ServingSize("1 bar", BigDecimal(60), false), BigDecimal(250), BigDecimal(9), BigDecimal(23), BigDecimal("3.5"), BigDecimal(20))
    private var see: (LabelNumbers) -> Unit = {}
    private var fail: () -> Unit = {}
    private var savedId: String? = null

    @Before
    fun allowCamera() = shadowOf(app).grantPermissions(Manifest.permission.CAMERA)

    private fun show(start: CustomFood? = null) = tester.setContent {
        LabTheme {
            Surface(color = MaterialTheme.colorScheme.background) {
                EditFoodScreen(null, "0012345678905", onBack = {}, onSaved = { savedId = it }, start = start) { _, onSee, onFail, modifier ->
                    see = onSee
                    fail = onFail
                    Box(modifier.background(Color.DarkGray))
                }
            }
        }
    }

    private fun openCamera() = compose.onNodeWithText("Read the label with the camera").performScrollTo().performClick()

    private fun save(): CustomFood {
        compose.onNodeWithText("Save food").performClick()
        compose.waitUntil(5_000) { compose.waitForIdle(); savedId != null }
        return runBlocking { LabStore.of(app).read { get(CUSTOM_FOOD, savedId!!) }!!.data }
    }

    @Test
    fun aReadLabelFillsInTheFormAndIsOnlySavedAfterAskingToSave() {
        show()
        compose.onNodeWithText("Name").performTextInput("Peanut bar")
        openCamera()
        compose.onNodeWithText("Use what it has").assertIsNotEnabled()
        compose.runOnIdle { repeat(2) { see(whole.copy(protein = null)) } }
        compose.onNode(isRoot()).saveScreenshot("read-label")
        compose.runOnIdle { repeat(2) { see(whole) } }
        compose.onNodeWithText("Check every number before saving", substring = true).assertIsDisplayed()
        compose.onNode(isRoot()).saveScreenshot("read-label-filled-in")
        tester.emulateSavedInstanceStateRestore()
        assertEquals(null, savedId)
        assertEquals(CustomFood("Peanut bar", null, "12345678905", "1 bar", 60_000, null, Nutrients(250_000, 20_000, 23_000, 9_000, 3_500)), save())
    }

    @Test
    fun whatCouldNotBeReadKeepsWhatWasThere() {
        show(CustomFood("Made-up drink", null, null, "1 can", null, 330_000, Nutrients(100_000, 1_000, 25_000, 0, 2_000)))
        openCamera()
        compose.runOnIdle { repeat(2) { see(LabelNumbers(calories = BigDecimal(110), carbs = BigDecimal(27))) } }
        compose.onNodeWithText("Use what it has").performClick()
        compose.onNodeWithText("It couldn't read the serving size, fat, fiber, protein.", substring = true).assertIsDisplayed()
        assertEquals(CustomFood("Made-up drink", null, "12345678905", "1 can", null, 330_000, Nutrients(110_000, 1_000, 27_000, 0, 2_000)), save())
    }

    @Test
    fun readingASecondTimeReplacesTheFirst() {
        show()
        compose.onNodeWithText("Name").performTextInput("Peanut bar")
        for (calories in listOf(250, 260)) {
            openCamera()
            compose.runOnIdle { repeat(2) { see(whole.copy(calories = BigDecimal(calories))) } }
        }
        assertEquals(260_000L, save().nutrients.energyCal)
    }

    @Test
    fun readingTheSameLabelAgainUndoesATypo() {
        show()
        compose.onNodeWithText("Name").performTextInput("Peanut bar")
        repeat(2) {
            openCamera()
            compose.runOnIdle { repeat(2) { see(whole) } }
            if (it == 0) {
                compose.onNodeWithText("Calories").performScrollTo().performClick()
                compose.onNodeWithContentDescription("7").performClick()
            }
        }
        assertEquals(250_000L, save().nutrients.energyCal)
    }

    @Test
    fun goingBackChangesNothing() {
        show()
        compose.onNodeWithText("Name").performTextInput("Peanut bar")
        openCamera()
        compose.runOnIdle { repeat(2) { see(whole.copy(fat = null)) } }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Peanut bar").assertIsDisplayed()
        compose.onNodeWithText("Still needs calories.").assertIsDisplayed()
    }

    @Test
    fun aLabelThatIsHardToReadGetsAdvice() {
        show()
        openCamera()
        compose.mainClock.advanceTimeBy(9_000)
        compose.onNodeWithText("Nothing readable yet", substring = true).assertIsDisplayed()
    }

    @Test
    fun withoutTheCameraTypingStillWorks() {
        show()
        openCamera()
        compose.runOnIdle { fail() }
        compose.onNodeWithText("The camera didn't open").assertIsDisplayed()
        assertNotNull(compose.onNode(hasText("type the numbers instead", substring = true)).fetchSemanticsNode())
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Use what it has").assertIsDisplayed()
    }
}
