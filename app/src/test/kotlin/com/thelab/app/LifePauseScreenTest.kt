package com.thelab.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.Habit
import com.thelab.core.data.LabStore
import com.thelab.core.data.LifePause
import com.thelab.core.data.Muscle
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Program
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.data.Tracking
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeighIn
import com.thelab.core.data.follow
import com.thelab.core.data.lifePause
import com.thelab.core.data.lifePauses
import com.thelab.core.data.maintenance
import com.thelab.core.data.saveHabit
import com.thelab.core.data.saveProgram
import com.thelab.core.data.startLifePause
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Puts everything on hold in the real app, and brings it back. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class LifePauseScreenTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    private val store get() = LabStore.of(app.activity)
    private val today: LocalDate = LocalDate.now()

    /** A cut, a daily habit and a program that trains every day, all a month old. */
    private fun fill() = runBlocking {
        val start = today.minusDays(28)
        store.edit {
            addVersion(GOAL, Goal(start, Goal.Phase.CUT, -400, null))
            addVersion(TARGETS, Targets(start, Nutrients(2_100_000, 175_000, 200_000, 66_000, null), null, null))
            for (n in 0L..28L) add(WEIGH_IN, WeighIn(start.plusDays(n), start.plusDays(n).atTime(7, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime(), 82_000 - 40 * n))
            saveHabit(Habit(start, "made-up-stretch", "Stretch", DayOfWeek.entries.toList(), null))
            val press = PlannedExercise(
                "made-up-press", "example-press", Exercise("Example press", Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS),
                List(3) { PlannedSet(SetType.WORKING, repsMin = 8, repsMax = 12) },
            )
            val push = Routine("made-up-push", "Push", listOf(press), weekdays = DayOfWeek.entries.toList())
            saveProgram(Program(start, "made-up-program", "Push every day", Program.Order.WEEKDAYS, listOf(push)), start)
            follow("made-up-program", start)
        }
    }

    private fun pause(days: Long, reason: LifePause.Reason) = runBlocking { store.edit { startLifePause(reason, today.minusDays(days)) } }

    private fun waitFor(text: String) =
        app.waitUntil(10_000) { app.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntilGone(text: String) =
        app.waitUntil(10_000) { app.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isEmpty() }

    private fun picture(name: String) = app.onNode(isRoot()).saveScreenshot("on-hold-$name")

    private fun openTab(name: String) {
        app.onNodeWithContentDescription("Menu").performClick()
        app.onNode(hasText(name) and isSelectable()).performClick()
    }

    /** Straight on the card. Cards above it may still be loading and push it down, and then a tap on its place lands beside it. */
    private fun SemanticsNodeInteraction.tap() = performSemanticsAction(SemanticsActions.OnClick)

    private fun openPage() {
        waitFor("Sick, traveling or swamped?")
        app.onNodeWithText("Sick, traveling or swamped?").performScrollTo()
        picture("today-before")
        app.onNodeWithText("Sick, traveling or swamped?").tap()
        waitFor("What goes on hold")
        waitFor("Calories:")
    }

    @Test
    fun oneTapPutsEverythingOnHoldAndOneBringsItBack() {
        fill()
        waitFor("Next: Push")
        openPage()
        picture("page-before")
        // A cut eats less than what holds the weight, so on hold there is more to eat.
        val holds = runBlocking { store.read { maintenance(today) } }!!
        assertTrue("$holds", holds > 2_100_000)
        app.onNodeWithText("I'm sick").performClick()
        waitFor("On hold while you're sick")
        app.onNodeWithText("Since today.").assertIsDisplayed()
        picture("page")
        assertEquals(LifePause.Reason.SICK, runBlocking { store.read { lifePause() } }!!.reason)
        app.onNodeWithContentDescription("Back").performClick()
        waitFor("On hold while you're sick")
        app.onNodeWithText("Sick, traveling or swamped?").assertDoesNotExist()
        waitFor("Your program is on hold")
        app.onNodeWithText("I'm back").performScrollTo().performClick()
        waitFor("Sick, traveling or swamped?")
        waitFor("Next: Push")
        waitFor("of 2,100 kcal eaten")
        assertTrue("it started today, so there is nothing to remember", runBlocking { store.read { lifePauses() } }.isEmpty())
    }

    @Test
    fun everyTabSaysSo() {
        fill()
        pause(4, LifePause.Reason.TRAVELING)
        waitFor("On hold while you're traveling")
        waitFor("day 5")
        picture("today")
        openTab("Habits")
        waitFor("Stretch")
        waitFor("on hold")
        picture("habits")
        openTab("Workouts")
        waitFor("Your program is on hold while you're traveling")
        picture("workouts")
        openTab("Food")
        waitFor("On hold, so these calories hold your weight")
        picture("food")
        app.onNode(hasText("Cut") and hasClickAction()).performScrollTo().tap()
        waitFor("Once you're back")
        picture("targets")
    }

    @Test
    fun comingBackKeepsTheDaysThatWereOnHold() {
        fill()
        pause(4, LifePause.Reason.SWAMPED)
        waitFor("On hold while you're swamped")
        app.onNodeWithText("I'm back").performScrollTo().performClick()
        waitFor("Sick, traveling or swamped?")
        val saved = runBlocking { store.read { lifePauses() } }.single()
        assertEquals(today.minusDays(4) to today.minusDays(1), saved.day to saved.lastDay)
        assertNull(runBlocking { store.read { lifePause() } })
    }

    @Test
    fun theSwitchCanBeHiddenButNotWhileItIsOn() {
        fun flip() {
            app.onNodeWithContentDescription("Settings").performClick()
            app.onNode(hasText("Sick, traveling or swamped") and isToggleable()).performScrollTo()
            picture("settings")
            app.onNode(hasText("Sick, traveling or swamped") and isToggleable()).performClick()
            app.onNodeWithContentDescription("Back").performClick()
        }
        waitFor("Sick, traveling or swamped?")
        flip()
        waitUntilGone("Sick, traveling or swamped?")
        pause(1, LifePause.Reason.SICK)
        waitFor("On hold while you're sick")
        app.onNodeWithText("I'm back").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun claudeGetsWhatThePageSays() {
        fill()
        pause(1, LifePause.Reason.SICK)
        waitFor("On hold while you're sick")
        app.onNodeWithText("On hold while you're sick").performClick()
        waitFor("What's on hold")
        waitFor("Calories:")
        app.onNodeWithContentDescription("Ask Claude").performClick()
        waitFor("This is everything that gets shared")
        app.onNode(hasText("on hold while I'm sick", substring = true) and hasText("Calories:", substring = true)).assertExists()
    }

    @Test
    fun largeTextStillFits() {
        fill()
        RuntimeEnvironment.setFontScale(1.5f)
        app.activityRule.scenario.recreate()
        openPage()
        picture("page-large-text")
        app.onNodeWithText("I'm swamped").assertIsDisplayed()
    }
}
