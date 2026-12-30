package com.thelab.app

import android.app.NotificationManager
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.thelab.core.Voice
import com.thelab.core.data.AutoMode
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.Habit
import com.thelab.core.data.HabitGoal
import com.thelab.core.data.LOW_DAYS
import com.thelab.core.data.LabStore
import com.thelab.core.data.LifePause
import com.thelab.core.data.Muscle
import com.thelab.core.data.NUTRITION_DAY
import com.thelab.core.data.Nutrients
import com.thelab.core.data.NutritionDay
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.SetGoal
import com.thelab.core.data.SetType
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.data.Tracking
import com.thelab.core.data.WEEKLY_TARGETS
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeighIn
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.endLifePause
import com.thelab.core.data.saveHabit
import com.thelab.core.data.saveSetGoals
import com.thelab.core.data.setHabitAmount
import com.thelab.core.data.setHabitDone
import com.thelab.core.data.setMode
import com.thelab.core.data.startLifePause
import com.thelab.core.data.weekStart
import com.thelab.core.openAppAt
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** Looks back on made-up weeks in the real app. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class WeeklyReviewTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    /** The first day of last week. */
    private val start: LocalDate = LocalDate.now().weekStart(WeekStart.MONDAY).minusWeeks(1)

    private fun LocalDate.at(hour: Int): OffsetDateTime = atTime(hour, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime()

    /** Last week has some of everything, and the four weeks before it have weigh-ins. */
    private fun fill() = runBlocking {
        LabStore.of(app.activity).edit {
            set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.MONDAY))
            addVersion(GOAL, Goal(start.minusDays(28), Goal.Phase.BULK, 227, null))
            addVersion(TARGETS, Targets(start.minusDays(28), Nutrients(2_750_000, 175_000, 330_000, 80_000, null), null, null))
            for (n in 0L..34L) if (n % 7 != 5L) add(WEIGH_IN, WeighIn(start.minusDays(28).plusDays(n), start.minusDays(28).plusDays(n).at(7), 81_000 + 30 * n))
            for (n in 0L..4L) add(FOOD_ENTRY, FoodEntry(start.plusDays(n), start.plusDays(n).at(12), "Made-up day", null, "made_up", 1.0, "day", null, Nutrients(2_600_000 + 50_000 * n, 168_000 + 4_000 * n, 300_000, 78_000, null)))
            for ((n, kg) in listOf(1L to 80_000L, 3L to 82_500L)) add(WORKOUT, pressing(start.plusDays(n), kg))
            saveSetGoals(listOf(SetGoal(listOf(Muscle.CHEST), 8), SetGoal(listOf(Muscle.SIDE_DELTS), 4)), null, start.minusDays(28))
            saveHabit(Habit(start.minusDays(14), "made-up-stretch", "Stretch", DayOfWeek.entries.toList(), null))
            saveHabit(Habit(start.minusDays(14), "made-up-read", "Read 10 pages before going to bed", null, 3))
            saveHabit(Habit(start.minusDays(14), "made-up-water", "Water", DayOfWeek.entries.toList(), null, goal = HabitGoal(8, "glasses")))
            for ((n, glasses) in listOf(0L to 8, 2L to 9, 3L to 5)) setHabitAmount("made-up-water", start.plusDays(n), glasses)
            for (n in listOf(-3L, -1L, 0L, 1L, 2L, 4L, 5L)) setHabitDone("made-up-stretch", start.plusDays(n), true)
            for (n in listOf(1L, 3L, 6L)) setHabitDone("made-up-read", start.plusDays(n), true)
        }
    }

    private fun pressing(day: LocalDate, grams: Long): Workout {
        val press = Exercise("Example press", Muscle.CHEST, listOf(Muscle.TRICEPS), Equipment.BARBELL, Tracking.WEIGHT_REPS)
        val sets = List(3) { WorkoutSet("made-up-set-$it", SetType.WORKING, null, day.at(18), grams, 8, null, null, null) }
        return Workout(day, day.at(18), day.at(19), "Push", null, null, null, null, listOf(WorkoutExercise("exercise-1", null, "example-press", press, null, null, null, sets)))
    }

    private fun waitFor(text: String) =
        app.waitUntil(10_000) { app.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun openReview() {
        fill()
        waitFor("Food on 5 days")
        app.onNode(hasText("Weekly review") and hasClickAction()).performScrollTo()
        app.onNode(isRoot()).saveScreenshot("today-weekly-review")
        app.onNode(hasText("Weekly review") and hasClickAction()).performClick()
        waitFor("Read 10 pages")
    }

    private fun pictures(name: String) {
        openReview()
        app.onNode(isRoot()).saveScreenshot("weekly-review-$name")
        app.onNode(hasText("Read 10 pages", substring = true)).performScrollTo()
        app.onNode(isRoot()).saveScreenshot("weekly-review-$name-more")
    }

    @Test
    fun theReviewTalksInTheChosenVoice() {
        Voice.choose(app.activity, Voice.SERGEANT)
        openReview()
        app.onNode(isRoot()).saveScreenshot("weekly-review-sergeant")
        app.onNodeWithText("new records", substring = true).assertExists()
        app.onNodeWithText("Nothing needs to change. Carry on as you are.").assertDoesNotExist()
        app.onNodeWithText("Week before").performClick()
        waitFor("Nothing logged.")
        app.onNodeWithText("orders", substring = true).assertDoesNotExist()
    }

    @Test
    fun lastWeekIsOnOnePage() {
        pictures("light")
        app.onNodeWithText("Daily average of the 5 days with a full food log").assertExists()
        app.onNodeWithText("Left out: 2 days without anything logged.").assertExists()
        app.onNodeWithText("6 of 7 days").assertExists()
        app.onNodeWithText("5 of 7 days").assertExists()
        app.onNodeWithText("3 of 3 times").assertExists()
        app.onNodeWithText("Short of your goal: Chest 6 of 8, Side delts 0 of 4").assertExists()
        app.onNodeWithText("2 of 7 days").assertExists()
        app.onNode(hasText("22 glasses in all", substring = true)).assertExists()
        app.onNodeWithText("Week after").assertIsEnabled().performClick()
        waitFor("This week so far")
        app.onNodeWithText("Week after").assertIsNotEnabled()
        app.onNode(isRoot()).saveScreenshot("weekly-review-this-week")
        repeat(2) { app.onNodeWithText("Week before").performClick(); app.waitForIdle() }
        waitFor("Nothing logged.")
        app.onNodeWithText("Short of your goal", substring = true).assertDoesNotExist()
    }

    /** Four more weeks of food, and two low days last week. */
    private fun fillCheckIn() {
        fill()
        runBlocking {
            LabStore.of(app.activity).edit {
                setMode(WEEKLY_TARGETS, AutoMode.ASK)
                for (n in 1L..28L) add(FOOD_ENTRY, FoodEntry(start.minusDays(n), start.minusDays(n).at(12), "Made-up day", null, "made_up", 1.0, "day", null, Nutrients(3_100_000, 170_000, 380_000, 90_000, null)))
                for ((n, kcal) in listOf(5L to 620_000L, 6L to 900_000L)) add(FOOD_ENTRY, FoodEntry(start.plusDays(n), start.plusDays(n).at(9), "Made-up breakfast", null, "made_up", 1.0, "bowl", null, Nutrients(kcal, 30_000, 80_000, 12_000, null)))
            }
        }
    }

    private fun openCheckIn(name: String) {
        fillCheckIn()
        waitFor("2 days look low")
        app.onNode(hasText("Weekly review") and hasClickAction()).performScrollTo()
        app.onNode(isRoot()).saveScreenshot("check-in-$name-today")
        app.onNode(hasText("Weekly review") and hasClickAction()).performClick()
        waitFor("Did you log everything?")
        app.onNode(isRoot()).saveScreenshot("check-in-$name")
    }

    private fun mark(day: LocalDate) = runBlocking { LabStore.of(app.activity).read { between(NUTRITION_DAY, day, day) } }.singleOrNull()?.data?.status

    private fun calories() = runBlocking { LabStore.of(app.activity).read { inForce(TARGETS, LocalDate.now()) } }!!.data.everyDay.energyCal

    @Test
    fun asksAboutLowDaysAndUsesTheAnswers() {
        openCheckIn("light")
        val (saturday, sunday) = start.plusDays(5) to start.plusDays(6)
        app.onAllNodesWithText("I missed some")[0].performScrollTo().performClick()
        waitFor("Partially logged, so it's left out of your averages")
        assertEquals(NutritionDay.Status.PARTIAL, mark(saturday))
        assertNull("only the day that was asked about", mark(sunday))
        app.waitUntil(5_000) { runCatching { app.onNodeWithText("That was all").assertIsEnabled() }.isSuccess }
        app.onNodeWithText("That was all").performScrollTo().performClick()
        waitFor("It counts as a full day.")
        assertEquals(NutritionDay.Status.COMPLETE, mark(sunday))
        app.onNode(isRoot()).saveScreenshot("check-in-answered")
        waitFor("Daily average of the 6 days with a full food log")

        app.waitUntil(5_000) { runCatching { app.onAllNodesWithText("Change my answer")[0].assertIsEnabled() }.isSuccess }
        app.onAllNodesWithText("Change my answer")[0].performScrollTo().performClick()
        waitFor("I missed some")
        assertNull(mark(saturday))
    }

    @Test
    fun oneTapTakesASuggestionAndUndoBringsItBack() {
        fillCheckIn()
        // Far from what the weeks before last week's end say, so it waits for a yes on any day of the week.
        runBlocking {
            LabStore.of(app.activity).edit {
                setMode(LOW_DAYS, AutoMode.OFF)
                addVersion(TARGETS, Targets(start.minusDays(28), Nutrients(1_900_000, 160_000, 145_000, 70_000, null), null, null))
                setMode(WEEKLY_TARGETS, AutoMode.DO_IT)
            }
        }
        waitFor("3 suggestions")
        app.onNode(hasText("Weekly review") and hasClickAction()).performScrollTo().performClick()
        waitFor("Use from today")
        app.onNodeWithText("Use from today").performScrollTo()
        app.onNode(isRoot()).saveScreenshot("check-in-suggestion")
        app.onNodeWithText("Use from today").performClick()
        waitFor("Done: Daily calories from 1,900 kcal")
        assertNotEquals(1_900_000L, calories())
        app.onNodeWithText("Undo").performScrollTo()
        app.onNode(isRoot()).saveScreenshot("check-in-taken")
        app.waitUntil(5_000) { runCatching { app.onNodeWithText("Undo").assertIsEnabled() }.isSuccess }
        app.onNodeWithText("Undo").performClick()
        app.waitUntil(5_000) { calories() == 1_900_000L }
    }

    @Test
    fun claudeSeesWhatIsAskedAndSuggested() {
        openCheckIn("claude")
        app.onNodeWithText("Review with Claude").performScrollTo().performClick()
        waitFor("like a coach")
        for (part in listOf("Days that look low", "620 kcal. You usually eat about 3,100 kcal.", "What the app suggests for the week ahead", "Make Water easier to keep", "whether you agree")) {
            app.onNode(hasText(part, substring = true) and hasText("My week from", substring = true)).assertExists()
        }
    }

    @Test
    fun suggestionsCanBeHiddenAndRestWhileOnHold() {
        fillCheckIn()
        waitFor("2 days look low")
        app.onNode(hasText("suggestion", substring = true)).assertExists()
        runBlocking { LabStore.of(app.activity).edit { startLifePause(LifePause.Reason.TRAVELING, LocalDate.now()) } }
        app.waitUntil(10_000) { app.onAllNodes(hasText("suggestion", substring = true)).fetchSemanticsNodes().isEmpty() }
        app.onNodeWithContentDescription("Settings").performClick()
        app.onNode(hasText("Suggestions for the week ahead") and isToggleable()).performScrollTo()
        app.onNode(isRoot()).saveScreenshot("settings-week-tips")
        app.onNode(hasText("Suggestions for the week ahead") and isToggleable()).performClick()
        app.onNodeWithContentDescription("Back").performScrollTo().performClick()
        runBlocking { LabStore.of(app.activity).edit { endLifePause(LocalDate.now()) } }
        waitFor("2 days look low")
        app.waitForIdle()
        app.onNode(hasText("suggestion", substring = true)).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "+night")
    fun checkInInDark() = openCheckIn("dark")

    @Test
    @Config(qualifiers = "+night")
    fun darkMode() = pictures("dark")

    @Test
    fun largeTextStillFits() {
        RuntimeEnvironment.setFontScale(1.5f)
        app.activityRule.scenario.recreate()
        pictures("large-text")
    }

    @Test
    fun claudeGetsTheSameNumbers() {
        openReview()
        app.onNodeWithContentDescription("Ask Claude").performClick()
        waitFor("This is everything that gets shared")
        app.onNode(isRoot()).saveScreenshot("weekly-review-ask-claude")
        for (part in listOf("Daily average of the 5 days", "Workouts: 2", "Short of your goal: Chest 6 of 8", "Weigh-ins: 6 of 7 days", "Stretch", "5 of 7 days")) {
            app.onNode(hasText(part, substring = true) and hasText("My week from", substring = true)).assertExists()
        }
    }

    @Test
    fun oneButtonAsksClaudeToGoThroughTheWeek() {
        openReview()
        app.onNodeWithText("Review with Claude").performClick()
        waitFor("like a coach")
        app.onNode(isRoot()).saveScreenshot("weekly-review-with-claude")
        app.onNode(hasText("to my targets, my program or my habits", substring = true) and hasText("Workouts: 2", substring = true)).assertExists()
        app.onNodeWithText("Share").performClick()
        val shared = shadowOf(app.activity).nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertTrue(shared.getStringExtra(Intent.EXTRA_TEXT)!!.startsWith("Go through my week with me, like a coach."))
    }

    @Test
    fun theNotificationOpensTheReviewAndItsButtonTheRequest() {
        fill()
        waitFor("Food on 5 days")
        fun tap(link: String) = app.activityRule.scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, shadowOf(openAppAt(it, link)).savedIntent) }
        tap(REVIEW_LINK)
        waitFor("Read 10 pages")
        app.onNodeWithText("Share").assertDoesNotExist()
        tap(COACHING_LINK)
        waitFor("like a coach")
        app.onNodeWithText("Cancel").performClick()
        // Looking at another week must not ask again.
        app.onNodeWithText("Week before").performClick()
        waitFor("Weigh-ins")
        app.waitForIdle()
        app.onNodeWithText("Share").assertDoesNotExist()
        app.onNodeWithContentDescription("Back").performClick()
        app.onNode(hasText("Today") and isHeading()).assertIsDisplayed()
    }

    @Test
    fun saysWhenAndroidKeepsTheNotificationAway() {
        shadowOf(app.activity.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        openReview()
        app.onNodeWithText("Allow notifications").performScrollTo()
        app.onNode(isRoot()).saveScreenshot("weekly-review-notifications-off")
    }

    @Test
    fun hiddenTabsAreLeftOutAndSoIsTheReviewItself() {
        fill()
        fun flip(switch: String) = app.onNode(hasText(switch) and isToggleable()).performScrollTo().performClick()
        // The switches are longer than the screen, so the arrow has scrolled away.
        fun leaveSettings() = app.onNodeWithContentDescription("Back").performScrollTo().performClick()
        app.onNodeWithContentDescription("Settings").performClick()
        flip("Workouts")
        leaveSettings()
        waitFor("Food on 5 days")
        app.onNode(hasText("workouts", substring = true)).assertDoesNotExist()
        app.onNode(hasText("Weekly review") and hasClickAction()).performScrollTo().performClick()
        waitFor("Read 10 pages")
        app.onNodeWithText("Lifting").assertDoesNotExist()
        app.onNodeWithText("Review with Claude").performClick()
        app.onNode(hasText("to my targets or my habits, and", substring = true)).assertExists()
        app.onNodeWithText("Cancel").performClick()
        app.onNodeWithContentDescription("Back").performClick()

        app.onNodeWithContentDescription("Settings").performScrollTo().performClick()
        app.onNodeWithText("Tell me when my week is ready").performScrollTo()
        app.onNode(isRoot()).saveScreenshot("settings-week-ready")
        flip("Weekly review")
        app.onNodeWithText("Tell me when my week is ready").assertDoesNotExist()
        leaveSettings()
        app.onNodeWithText("Weekly review").assertDoesNotExist()
    }

    @Test
    fun aCardOpensItsTab() {
        openReview()
        app.onNode(hasText("Habits") and hasClickAction() and !isSelectable()).performScrollTo().performClick()
        app.onNode(hasText("Habits") and isHeading()).assertIsDisplayed()
    }
}
