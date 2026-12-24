package com.thelab.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import java.math.BigDecimal
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Example pages with made-up numbers, showing how the shared pieces look together. None of this is in the app. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class SampleScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private fun saveBoth(suffix: String) {
        var lifting by mutableStateOf(false)
        compose.setContent { Page { if (lifting) SampleSet() else SampleDay() } }
        compose.onNodeWithText("142.4 / 175.0 g").assertIsDisplayed()
        compose.onNode(isRoot()).saveScreenshot("sample-food-$suffix")
        lifting = true
        compose.onNodeWithText("Log set").assertIsDisplayed()
        compose.onNode(isRoot()).saveScreenshot("sample-set-$suffix")
    }

    @Test
    fun light() = saveBoth("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = saveBoth("dark")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        saveBoth("large-text")
    }

    @Test
    fun padTypesIntoTheSelectedNumberAndSurvivesAndroidClosingTheApp() {
        val tester = StateRestorationTester(compose)
        tester.setContent { Page { SampleSet() } }
        compose.onNodeWithContentDescription("Add 2.5").performClick()
        compose.onNodeWithText("62.5").assertIsDisplayed()
        compose.onNodeWithText("Reps").performClick()
        compose.onNodeWithContentDescription("1").performClick()
        compose.onNodeWithContentDescription("2").performClick()
        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("62.5").assertIsDisplayed()
        compose.onNodeWithText("12").assertIsDisplayed()
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onNode(isRoot()).saveScreenshot("sample-set-typed")
        compose.onNodeWithContentDescription("Log set").performClick()
        compose.onNodeWithText("Logged 62.5 × 1").assertIsDisplayed()

        compose.onNodeWithText("Weight").performClick()
        for (key in "12345") compose.onNodeWithContentDescription("$key").performClick()
        compose.onNodeWithContentDescription("Decimal point").performClick()
        for (key in "67") compose.onNodeWithContentDescription("$key").performClick()
        compose.onNodeWithText("12345.67").assertIsDisplayed()
        compose.onNode(isRoot()).saveScreenshot("sample-set-long-number")
    }
}

@Composable
private fun Page(content: @Composable () -> Unit) {
    LabTheme { Surface(color = MaterialTheme.colorScheme.background, content = content) }
}

@Composable
private fun SampleDay() {
    LabScreen(
        title = "Sample day",
        bottom = {
            LabSecondaryButton("Copy yesterday", onClick = {})
            LabButton("Add food", onClick = {})
        },
    ) {
        LabCard(title = "Left today") {
            Text("1,250 kcal", style = MaterialTheme.typography.displaySmall)
            LabHint("1,550 of 2,800 eaten")
        }
        LabCard(title = "Macros") {
            val macros = LabTheme.macros
            LabProgress("Calories", BigDecimal("1550"), BigDecimal("2800"), "kcal", 0, color = macros.calories)
            LabProgress("Protein", BigDecimal("142.35"), BigDecimal("175"), "g", 1, color = macros.protein)
            LabProgress("Carbs", BigDecimal("188"), BigDecimal("340"), "g", 1, color = macros.carbs)
            LabProgress("Fat", BigDecimal("86"), BigDecimal("80"), "g", 1, color = macros.fat)
            LabProgress("Fiber", BigDecimal("21"), null, "g", 1)
        }
        LabCard(title = "Options") {
            LabSwitchRow("Training day", checked = true, onChange = {}, description = "Uses your training day targets")
            LabSwitchRow("Finished logging", checked = false, onChange = {})
        }
    }
}

@Composable
private fun SampleSet() {
    val weight = rememberNumberEntry(BigDecimal("60"))
    val reps = rememberNumberEntry(BigDecimal("8"), maxDecimals = 0, maxDigits = 3)
    var typingReps by rememberSaveable { mutableStateOf(false) }
    var logged by rememberSaveable { mutableStateOf("Last time: 60 × 8") }
    LabScreen(
        title = "Sample lift",
        onBack = {},
        bottom = {
            LabNumberPad(
                entry = if (typingReps) reps else weight,
                action = "Log set",
                onAction = { logged = "Logged ${weight.text} × ${reps.text}" },
                step = if (typingReps) BigDecimal.ONE else BigDecimal("2.5"),
            )
        },
    ) {
        LabCard(title = "Set 2 of 4") { LabHint(logged) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LabNumberField("Weight", weight, !typingReps, { typingReps = false }, Modifier.weight(1f), unit = "lb")
            LabNumberField("Reps", reps, typingReps, { typingReps = true }, Modifier.weight(1f))
        }
    }
}
