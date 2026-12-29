package com.thelab.workouts.demo

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.LabStore
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.library.ExercisePicker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Everything around the moving body. Drawing it needs a phone, see `scripts/phone_check.py`. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class DemoTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val visibility = FeatureVisibility()
    private var screens by mutableStateOf(listOf<NavKey>())

    private val navigator = object : Navigator {
        override fun open(screen: NavKey) {
            screens = screens + screen
        }

        override fun back() {
            screens = screens.dropLast(1)
        }
    }

    /** With [first] nothing, the picker is open. */
    private fun show(first: NavKey?) {
        screens = listOfNotNull(first)
        val entries = entryProvider<NavKey> { with(WorkoutsFeature) { screens(navigator) } }
        compose.setContent {
            val holder = rememberSaveableStateHolder()
            LabTheme {
                CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        holder.SaveableStateProvider(screens.size) {
                            if (screens.isEmpty()) ExercisePicker("Swap", navigator, onBack = {}, onPick = {}) else entries(screens.last()).Content()
                        }
                    }
                }
            }
        }
    }

    private fun count(what: SemanticsMatcher) = compose.onAllNodes(what).fetchSemanticsNodes().size
    private fun waitFor(what: SemanticsMatcher) = compose.waitUntil(10_000) { count(what) > 0 }
    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    @Test
    fun everyDemoBelongsToAnExerciseOfTheApp() {
        val exercises = runBlocking { LabStore.of(app).read { ExerciseLibrary.of(app).all(this, LocalDate.now()) } }.map { it.id }.toSet()
        val demos = demosOf(app)
        assertEquals(emptySet<String>(), demos.keys - exercises)
        assertTrue("${demos.size} demos", demos.size >= 418)
    }

    @Test
    fun aMistakeCanBeShownAndLeftAgain() {
        show(ExerciseInfo("std-barbell-bench-press"))
        waitFor(hasText("How to do it"))
        waitFor(hasText("The right way"))
        compose.onNodeWithText("The right way").assertIsSelected()
        picture("exercise-demo")
        compose.onNodeWithText("Elbows flare out").performScrollTo().performClick()
        compose.onNodeWithText("Elbows flare out").assertIsSelected()
        compose.onNodeWithText("The right way").performClick()
        compose.onNodeWithText("The right way").assertIsSelected()
        compose.onNodeWithText("Pause").performClick()
        compose.onNodeWithText("Play").performClick()
        compose.onNodeWithText("Half speed").performClick()
        waitFor(hasText("Full speed"))
    }

    @Test
    fun aDemoThatDiffersSaysSo() {
        show(ExerciseInfo("std-paused-bench-press"))
        waitFor(hasText("Shown without the pause", substring = true))
    }

    @Test
    fun anExerciseWithoutADemoShowsNone() {
        show(ExerciseInfo("std-ab-wheel-rollout"))
        waitFor(hasText("About"))
        assertEquals(0, count(hasText("How to do it")))
    }

    @Test
    fun anExerciseCanBeLookedAtBeforeItIsPicked() {
        show(null)
        waitFor(hasText("Common exercises first"))
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput("pendulum squat")
        waitFor(hasContentDescription("How to do Pendulum squat"))
        picture("exercise-picker-demos")
        compose.onAllNodes(hasContentDescription("How to do Pendulum squat")).onFirst().performClick()
        waitFor(hasText("How to do it"))
        assertEquals(listOf<NavKey>(ExerciseInfo("std-pendulum-squat")), screens)
    }

    @Test
    fun theSwitchHidesAllOfIt() {
        visibility.setShown(DEMOS_PART.id, false)
        show(null)
        waitFor(hasText("Common exercises first"))
        assertEquals(0, count(hasContentDescription("How to do", substring = true)))
        compose.runOnIdle { screens = listOf(WorkoutsHome, ExerciseInfo("std-barbell-bench-press")) }
        waitFor(hasText("About"))
        assertEquals(0, count(hasText("How to do it")))
    }
}
