package com.thelab.app

import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.LabFeature
import com.thelab.core.Navigator
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import kotlinx.serialization.Serializable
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

    private fun tapTab(label: String) = compose.onNode(hasText(label) and isSelectable()).performClick()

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
}

@Serializable
private data object FirstHome : NavKey

@Serializable
private data object FirstDetails : NavKey

@Serializable
private data object SecondHome : NavKey

private object FirstFeature : LabFeature {
    override val home = FirstHome
    override val label = "First"
    override val icon = R.drawable.ic_today

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<FirstHome> {
            LabScreen("First") {
                Button(onClick = { navigator.open(FirstDetails) }) { Text("Open details") }
            }
        }
        entry<FirstDetails> { OutlinedTextField(state = rememberTextFieldState()) }
    }

    @Composable
    override fun TodayCard(navigator: Navigator) = Unit
}

private object SecondFeature : LabFeature {
    override val home = SecondHome
    override val label = "Second"
    override val icon = R.drawable.ic_today

    override fun EntryProviderScope<NavKey>.screens(navigator: Navigator) {
        entry<SecondHome> { Text("Second home") }
    }

    @Composable
    override fun TodayCard(navigator: Navigator) = Unit
}
