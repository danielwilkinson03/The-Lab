package com.thelab.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.thelab.core.FeatureVisibility
import com.thelab.core.data.EXPERIMENT
import com.thelab.core.data.Experiment
import com.thelab.core.data.LIFE_PAUSE
import com.thelab.core.data.LabStore
import com.thelab.core.data.LifePause
import com.thelab.core.data.experiments
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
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

/** Made-up experiments in the real app. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class ExperimentScreensTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    private val today = LocalDate.now()
    private val store get() = LabStore.of(app.activity)

    private fun saved() = runBlocking { store.read { experiments() } }.map { it.data }

    /** One that began [daysAgo], with its workouts so far. */
    private fun running(daysAgo: Long, gain: Double = 0.05, change: (Experiment) -> Experiment = { it }) = runBlocking {
        val experiment = change(caffeine(today.minusDays(daysAgo)))
        store.edit {
            add(EXPERIMENT, experiment)
            addWorkouts(experiment, until = today, gain)
        }
    }

    private fun waitFor(text: String) =
        app.waitUntil(10_000) { app.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun tap(text: String) = app.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()

    /** Clicks the card, not a place on the screen: the cards above it on Today may still be read, and move it. */
    private fun openPatterns() {
        waitFor("What works for me")
        app.onNode(hasText("What works for me") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun tapBottom(text: String) = app.onNode(hasText(text) and hasClickAction()).performClick()
    private fun picture(name: String) = app.onNode(isRoot()).saveScreenshot(name)

    /** From Today, by way of "What works for me". */
    private fun openExperiments() {
        openPatterns()
        waitFor("Be more sure")
        tap("Be more sure")
        waitFor("Does it work for you?")
    }

    @Test
    fun oneIsStartedAndThenSeenOnToday() {
        openExperiments()
        picture("experiments-empty")
        tapBottom("New experiment")
        waitFor("It needs at least 8 workouts each way.")
        picture("experiment-new")
        tapBottom("Start today")
        waitFor("Week 1 of 8, day 1")
        assertEquals(1, saved().size)
        val experiment = saved().single()
        assertEquals(today, experiment.day)
        assertEquals(4, experiment.weeks.count { it })
        app.onNodeWithText("New experiment").assertDoesNotExist()
        repeat(2) { app.onNodeWithContentDescription("Back").performScrollTo().performClick() }
        waitFor("Week 1 of 8, day 1. On days you lift.")
        app.onNode(hasText(experiment.instruction(experiment.weeks.first())) and hasClickAction()).performScrollTo().performClick()
        waitFor("Stop this experiment")
        tap("Stop this experiment")
        waitFor("New experiment")
        assertEquals("nothing was tried yet", 0, saved().size)
    }

    @Test
    fun everythingThatCanBeTested() {
        openExperiments()
        tapBottom("New experiment")
        waitFor("What it measures")
        tap("Carbs the day before")
        app.onNode(hasSetTextAction()).performTextReplacement("20")
        tapBottom("Start today")
        waitFor("Type an amount between 50 and 999 g.")
        picture("experiment-new-carbs")
        tap("Bedtime")
        tap("10:30 PM")
        picture("experiment-new-bedtime")
        tap("Something else")
        tapBottom("Start today")
        waitFor("Type what you want to test.")
        app.onNode(hasSetTextAction()).performTextInput("Creatine")
        tapBottom("Start today")
        waitFor("takes weeks to wear off")
        picture("experiment-new-own")
        app.onNode(hasSetTextAction()).performTextReplacement("20 minute nap")
        tap("The day before")
        tap("6")
        tapBottom("Start today")
        waitFor("Week 1 of 6, day 1. For a workout tomorrow.")
        val experiment = saved().single()
        assertEquals("20 minute nap", experiment.name)
        assertTrue(experiment.dayBefore)
    }

    private fun halfway(name: String) {
        running(daysAgo = 23)
        waitFor("Week 4 of 8, day 3")
        picture("today-experiment-$name")
        tap("Have caffeine before lifting")
        waitFor("So far")
        app.onNode(hasContentDescription("Weeks so far: yes, no, no, yes. 4 to come.")).assertExists()
        // Two weeks without, and a week and two days with it. Nothing about how they went.
        app.onNode(hasText("5 workouts with it, 8 without.")).assertExists()
        app.onNode(hasText("% stronger", substring = true)).assertDoesNotExist()
        picture("experiment-running-$name")
        app.onNode(hasText("Yesterday went differently") and isToggleable()).performScrollTo().assertIsOff().performClick()
        app.waitUntil(5_000) { saved().single().leftOut == listOf(today.minusDays(1)) }
        app.waitUntil(5_000) { app.onAllNodes(hasText("Yesterday went differently") and isOn()).fetchSemanticsNodes().isNotEmpty() }
        app.onNodeWithText("How this works").performScrollTo()
        picture("experiment-running-$name-more")
    }

    @Test
    fun aRunningOneSaysWhichWeekItIs() = halfway("light")

    @Test
    @Config(qualifiers = "+night")
    fun aRunningOneInDarkMode() = halfway("dark")

    @Test
    fun aStoppedOneCanGoOn() {
        running(daysAgo = 23)
        waitFor("Week 4 of 8, day 3")
        tap("Have caffeine before lifting")
        waitFor("Stop this experiment")
        tap("Stop this experiment")
        waitFor("Stopped early")
        tap("Caffeine before lifting")
        waitFor("You stopped it after 23 days")
        picture("experiment-stopped")
        tapBottom("Go on with it")
        waitFor("Week 4 of 8, day 3")
        assertEquals(null, saved().single().lastDay)
    }

    private fun finished(name: String) {
        running(daysAgo = 57)
        waitFor("Your experiment is done")
        app.onNode(hasText("Looks real: about", substring = true)).assertExists()
        tap("Your experiment is done")
        waitFor("Earlier")
        picture("experiments-$name")
        tap("Caffeine before lifting")
        waitFor("Every workout")
        app.onNode(hasText("Looks real: about", substring = true) and hasText("stronger with caffeine", substring = true)).assertExists()
        app.onNode(hasText("of 16 better", substring = true) and hasText("No caffeine")).assertExists()
        picture("experiment-result-$name")
        app.onNodeWithContentDescription("Ask Claude").performScrollTo().performClick()
        app.onNode(hasText("From The Lab", substring = true) and hasText("Result: Looks real", substring = true) and hasText("- Caffeine: ", substring = true)).assertExists()
    }

    @Test
    fun theAnswer() = finished("light")

    @Test
    @Config(qualifiers = "+night")
    fun theAnswerInDarkMode() = finished("dark")

    @Test
    fun theAnswerInLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        app.activityRule.scenario.recreate()
        finished("large-text")
    }

    @Test
    fun noDifferenceIsAnAnswerToo() {
        running(daysAgo = 57, gain = 0.0)
        waitFor("No clear difference")
        tap("Your experiment is done")
        waitFor("Earlier")
        tap("Caffeine before lifting")
        waitFor("too small to stand out in 16 workouts with it and 16 without")
        picture("experiment-result-nothing")
        app.onNodeWithText("Add 2 more weeks").assertDoesNotExist()
    }

    @Test
    fun withTooFewWorkoutsItCanGoOnForTwoWeeks() {
        runBlocking { store.edit { add(EXPERIMENT, caffeine(today.minusDays(57))) } }
        waitFor("Too early to say")
        tap("Your experiment is done")
        waitFor("Earlier")
        tap("Caffeine before lifting")
        waitFor("Only 0 workouts with it")
        picture("experiment-too-few")
        tapBottom("Add 2 more weeks")
        waitFor("Week 9 of 10, day 1")
    }

    @Test
    fun onHoldItWaits() {
        runBlocking { store.edit { add(LIFE_PAUSE, LifePause(today.minusDays(2), null, LifePause.Reason.SICK, null)) } }
        running(daysAgo = 9)
        waitFor("Your experiment is on hold")
        tap("Your experiment is on hold")
        waitFor("The answer comes once every week is done.")
        app.onNode(hasContentDescription("Weeks so far: yes. 7 to come.")).assertExists()
        app.onNodeWithText("Today went differently").assertDoesNotExist()
    }

    @Test
    fun itCanBeHidden() {
        running(daysAgo = 23)
        waitFor("Have caffeine before lifting")
        FeatureVisibility.load(app.activity).setShown(EXPERIMENTS_PART.id, false)
        app.activityRule.scenario.recreate()
        waitFor("What works for me")
        app.onNodeWithText("Have caffeine before lifting").assertDoesNotExist()
        openPatterns()
        waitFor("How this works")
        app.onNodeWithText("Be more sure").assertDoesNotExist()
        assertEquals("it is still there", 1, saved().size)
    }
}
