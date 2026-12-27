package com.thelab.app

import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Habit
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.Nutrients
import com.thelab.core.data.SetType
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.patterns
import com.thelab.core.data.saveHabit
import com.thelab.core.data.setHabitDone
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.random.Random

/** Finds made-up patterns in the real app. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class PatternsScreenTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    private fun LocalDate.at(hour: Int): OffsetDateTime = atTime(hour, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime()

    /** Half a year of workouts every other day, which go better after a day with many carbs. */
    private fun fill() = runBlocking {
        val random = Random(4)
        val today = LocalDate.now()
        LabStore.of(app.activity).edit {
            addVersion(TARGETS, Targets(today.minusDays(190), Nutrients(2_700_000, 170_000, 300_000, 80_000, null), null, null))
            for (name in listOf("Stretch", "Read 10 pages")) saveHabit(Habit(today.minusDays(190), "made-up-${name.take(4).lowercase()}", name, DayOfWeek.entries.toList(), null))
            for (n in 1L..180L) {
                val day = today.minusDays(n)
                val carbs = if (random.nextBoolean()) random.nextLong(300, 380) else random.nextLong(200, 290)
                add(FOOD_ENTRY, FoodEntry(day, day.at(12), "Made-up day", null, "made_up", 1.0, "day", null, Nutrients((1_500 + 4 * carbs + random.nextLong(-300, 300)) * 1000, random.nextLong(140, 190) * 1000, carbs * 1000, 78_000, null)))
                for (habit in listOf("made-up-stre", "made-up-read")) if (random.nextInt(3) > 0) setHabitDone(habit, day, true)
                if (n % 2 == 0L) add(WORKOUT, pressing(day.plusDays(1), 80_000 + (180 - n) * 40 + (if (carbs >= 300) 2_000 else 0) + random.nextLong(-2_500, 2_500)))
            }
        }
    }

    private fun pressing(day: LocalDate, grams: Long): Workout {
        val press = Exercise("Example press", Muscle.CHEST, listOf(Muscle.TRICEPS), Equipment.BARBELL, Tracking.WEIGHT_REPS)
        val sets = List(3) { WorkoutSet("made-up-set-$it", SetType.WORKING, null, day.at(18), grams, 8, null, null, null) }
        return Workout(day, day.at(18), day.at(19), "Push", null, null, null, null, listOf(WorkoutExercise("exercise-1", null, "example-press", press, null, null, null, sets)))
    }

    private fun waitFor(text: String) =
        app.waitUntil(10_000) { app.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private val card = hasText("What works for me") and hasClickAction()

    private fun pictures(name: String) {
        fill()
        try {
            waitFor("of carbs the day before: better than usual in")
        } catch (e: ComposeTimeoutException) {
            // Seen once on GitHub and never again in hundreds of tries, so this says what the card showed instead.
            throw AssertionError("The card shows " + app.onNode(card).fetchSemanticsNode().config, e)
        }
        app.onNode(card).performScrollTo()
        app.onNode(isRoot()).saveScreenshot("today-patterns-$name")
        app.onNode(card).performClick()
        waitFor("How this works")
        app.onNode(isRoot()).saveScreenshot("patterns-$name")
        app.onNodeWithText("How this works").performScrollTo()
        app.onNode(isRoot()).saveScreenshot("patterns-$name-more")
    }

    @Test
    fun aPatternIsShownWithHowSureItIs() {
        pictures("light")
        app.onAllNodes(hasText("Your lifts were about", substring = true))[0].assertExists()
        app.onNode(hasText("\"Stretch\" the day before", substring = true)).assertExists()
        app.onNodeWithContentDescription("Ask Claude").performScrollTo().performClick()
        app.onNode(hasText("This is everything", substring = true)).assertExists()
        for (part in listOf("Better workouts:", "or more of carbs the day before: better than usual in", "A pattern doesn't prove a cause")) {
            app.onNode(hasText("From The Lab", substring = true) and hasText(part, substring = true)).assertExists()
        }
    }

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
    fun withoutHistoryItSaysWhatItNeeds() {
        waitFor("It needs a couple of months")
        app.onNode(card).performScrollTo().performClick()
        waitFor("Too early to tell. 0 workouts")
        app.onNode(isRoot()).saveScreenshot("patterns-empty")
        app.onNodeWithContentDescription("Ask Claude").assertDoesNotExist()
    }

    @Test
    fun itCanBeHidden() {
        waitFor("It needs a couple of months")
        app.onNodeWithContentDescription("Settings").performClick()
        app.onNode(hasText("What works for me") and isToggleable()).performScrollTo().performClick()
        app.onNodeWithContentDescription("Back").performScrollTo().performClick()
        waitFor("Weekly review")
        app.onNode(card).assertDoesNotExist()
    }

    @Test
    fun halfAYearIsReadQuickly() = runBlocking {
        fill()
        val store = LabStore.of(app.activity)
        store.read { patterns(LocalDate.now()) }
        val started = System.nanoTime()
        store.read { patterns(LocalDate.now()) }
        val took = (System.nanoTime() - started) / 1_000_000
        println("Half a year of patterns took $took ms")
        assertTrue("$took ms", took < 3_000)
    }
}
