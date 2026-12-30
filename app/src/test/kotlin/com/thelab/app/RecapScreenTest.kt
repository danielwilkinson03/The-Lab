package com.thelab.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Habit
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeighIn
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.saveHabit
import com.thelab.core.data.setHabitDone
import com.thelab.core.data.yearRecap
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.SEND_TO_FRIENDS
import com.thelab.core.ui.ShareCard
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** Looks back on a made-up year. The year is always the one before today's, which is over whenever this runs. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class RecapScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val visibility = FeatureVisibility()
    private val year = LocalDate.now().year - 1

    private fun show() = compose.setContent {
        CompositionLocalProvider(LocalFeatureVisibility provides visibility) { LabTheme { LabShell(FEATURES) } }
    }

    private fun LocalDate.at(hour: Int): OffsetDateTime = atTime(hour, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime()

    /** [years] full ones. */
    private fun fill(years: Int = 1, from: LocalDate = LocalDate.of(year - years + 1, 1, 1)) = runBlocking {
        store.edit {
            set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.MONDAY))
            saveHabit(Habit(from, "made-up-stretch", "Stretch", DayOfWeek.entries.toList(), null))
            saveHabit(Habit(from, "made-up-read", "Read 10 pages before going to bed", DayOfWeek.entries.toList(), null))
            var n = 0L
            var day = from
            while (day.year <= year) {
                for ((k, name) in listOf("Greek yogurt", "Eggs", "Chicken, rice and vegetables", "Overnight oats").withIndex()) {
                    if ((n * 7 + k) % (k + 3) != 0L) add(FOOD_ENTRY, FoodEntry(day, day.at(8 + 3 * k), name, null, "made_up", 1.0, "1 bowl", null, Nutrients(700_000, 45_000, 80_000, 20_000, null)))
                }
                if (n % 3 != 1L) add(WEIGH_IN, WeighIn(day, day.at(7), 79_000 + n * 12 + n % 5 * 100))
                if (n % 5 != 0L) setHabitDone("made-up-stretch", day, true)
                if (n % 2 == 0L) setHabitDone("made-up-read", day, true)
                if (n % 2 == 0L && n % 90 > 12) add(WORKOUT, workout(day, n))
                day = day.plusDays(1)
                n++
            }
        }
    }

    private fun workout(day: LocalDate, n: Long): Workout {
        fun lift(id: String, name: String, muscle: Muscle, grams: Long) = WorkoutExercise(
            "exercise-$id", null, "made-up-$id", Exercise(name, muscle, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS), null, null, null,
            List(4) { WorkoutSet("made-up-set-$id-$it", SetType.WORKING, null, day.at(18), grams, 6, null, null, null) },
        )
        val spring = (n - 70).coerceIn(0, 80)
        val run = Exercise("Treadmill", Muscle.QUADS, emptyList(), Equipment.OTHER, Tracking.DISTANCE_TIME, cardio = true)
        val cardio = WorkoutExercise("exercise-run", null, "made-up-run", run, null, null, null, listOf(WorkoutSet("made-up-set-run", SetType.WORKING, null, day.at(18), null, null, null, 1_200, 300_000)))
        return Workout(
            day, day.at(18), day.at(19), "Full body", null, null, null, null,
            listOfNotNull(
                lift("squat", "Barbell squat", Muscle.QUADS, 100_000 + spring * 200 + n / 40 * 500), lift("bench", "Bench press", Muscle.CHEST, 70_000 + n / 30 * 750),
                lift("row", "Cable row", Muscle.LATS, 60_000 + n / 50 * 500), lift("calf", "Calf raise", Muscle.CALVES, 80_000).takeIf { n % 8 == 0L }, cardio.takeIf { n % 10 == 0L },
            ),
        )
    }

    private fun waitFor(text: String) = compose.waitUntil(20_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun openYear() {
        compose.onNode(hasText("Weekly review") and hasClickAction()).performScrollTo().performClick()
        waitFor("Look back further")
        compose.onNodeWithText("Look back further").performScrollTo().performClick()
        waitFor("Look back on $year")
        compose.onNodeWithText("Look back on $year").performScrollTo().performClick()
    }

    private fun pictures(name: String) {
        fill()
        show()
        openYear()
        waitFor("workouts done")
        for ((n, words) in listOf("workouts done", "You moved", "of cardio", "Barbell squat max", "new records", "days logged", "Most logged food", "Your weight trend", "Stretch", "Your lifter type").withIndex()) {
            waitFor(words)
            compose.waitForIdle()
            compose.onNode(isRoot()).saveScreenshot("recap-$name-$n")
            if (n < 9) compose.onNodeWithText("Next card").performClick()
        }
    }

    @Test
    fun aYearIsTappedThrough() {
        pictures("light")
        compose.onNodeWithText("An idea for ${year + 1}: your shoulders had no sets of their own.", substring = true).assertExists()
        compose.onNodeWithText("Card before").performClick()
        waitFor("Your steadiest habit")
        // A tap on the card itself goes on too.
        compose.onNodeWithText("Your steadiest habit").performClick()
        waitFor("Your lifter type")
        compose.onNodeWithContentDescription("Ask Claude").performScrollTo().performClick()
        for (part in listOf("My year from", "- You moved:", "- Most logged food:", "- Your lifter type:")) compose.onNode(hasText(part, substring = true) and hasText("From The Lab", substring = true)).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Done").performClick()
        waitFor("Look back on $year")
        compose.onNode(isRoot()).saveScreenshot("recap-list")
        compose.onNodeWithText("March").performScrollTo().performClick()
        waitFor("workouts done")
        compose.onNodeWithText("Card before").assertIsNotEnabled()
        compose.onNode(isRoot()).saveScreenshot("recap-month")
    }

    @Test
    fun aCardGoesToFriends() {
        fill()
        show()
        openYear()
        waitFor("workouts done")
        compose.onNodeWithText("Next card").performClick()
        waitFor("You moved")
        compose.waitForIdle()
        compose.onNodeWithContentDescription(SEND_TO_FRIENDS).performClick()
        waitFor("I moved")
        compose.onNodeWithText("$year").assertExists()
        compose.onNode(isRoot()).saveScreenshot("recap-to-friends")
        compose.onNode(hasText("Weights") and hasClickAction()).performClick()
        waitFor("sets done")
        compose.onNodeWithText("pounds").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("You moved")
    }

    /** Every card a year can have, in the words friends read. */
    @Test
    fun friendsReadItInTheFirstPerson() = runBlocking {
        fill()
        val cards = store.read { yearRecap(year, LocalDate.now()) }.cards(Shown(visibility))
        val subjects = cards.map { it.toShare("$year")!! }
        assertEquals(10, subjects.size)
        fun words(card: ShareCard) = listOfNotNull(card.title, card.big, card.unit) + card.extras.flatMap { it.lines }
        for (subject in subjects) {
            println(words(subject.card))
            println("  without weights: ${subject.withoutWeights?.let(::words)}")
            for (line in words(subject.card) + subject.withoutWeights?.let(::words).orEmpty()) assertFalse(line, Regex("\\b(you|your)\\b", RegexOption.IGNORE_CASE).containsMatchIn(line))
            for (line in words(subject.withoutWeights ?: subject.card)) assertFalse(line, Regex("\\d lb|pounds|kcal").containsMatchIn(line))
        }
        val few = store.read { yearRecap(year, LocalDate.now()) }.copy(firstDay = LocalDate.of(year, 12, 24)).cards(Shown(visibility))
        assertEquals("the card about little data stays here", null, few.first().toShare("$year"))
    }

    @Test
    @Config(qualifiers = "+night")
    fun darkMode() = pictures("dark")

    @Test
    fun largeTextStillFits() {
        RuntimeEnvironment.setFontScale(1.5f)
        pictures("large-text")
    }

    @Test
    fun fewDaysSaySo() {
        fill(from = LocalDate.of(year, 12, 24))
        show()
        openYear()
        waitFor("Only the start")
        compose.onNodeWithText("8 days").assertIsDisplayed()
        compose.onNodeWithText("starts on Dec 24", substring = true).assertIsDisplayed()
        compose.onNode(isRoot()).saveScreenshot("recap-few-days")
        compose.onNodeWithText("Bring over MacroFactor history").performClick()
        waitFor("MacroFactor")
        compose.onNode(hasText("Only the start")).assertDoesNotExist()
    }

    @Test
    fun hiddenTabsAreLeftOut() {
        fill()
        for (id in listOf("workouts", "weight")) visibility.setShown(id, false)
        show()
        openYear()
        waitFor("days logged")
        compose.onNodeWithText("Next card").performClick()
        waitFor("Most logged food")
        compose.onNodeWithText("Next card").performClick()
        waitFor("Your steadiest habit")
        compose.onNodeWithText("Done").assertExists()
    }

    @Test
    fun todayShowsItOnlyWhenOneJustEndedWithSomethingInIt() {
        fill(from = LocalDate.of(year, 11, 20))
        var day by mutableStateOf(LocalDate.of(year + 1, 1, 2))
        val opened = mutableListOf<NavKey>()
        val navigator = object : Navigator {
            override fun open(screen: NavKey) { opened += screen }
            override fun back() = Unit
        }
        compose.setContent { CompositionLocalProvider(LocalFeatureVisibility provides visibility) { LabTheme { RecapTodayCard(navigator, day) } } }
        waitFor("Your year as cards to tap through.")
        compose.onNodeWithText("$year in The Lab").performClick()
        assertEquals(listOf<NavKey>(RecapPage(year)), opened)
        day = LocalDate.of(year, 12, 3)
        waitFor("Your month as cards to tap through.")
        // Nothing was logged in October, and later in a month nothing is new.
        for (none in listOf(LocalDate.of(year, 11, 3), LocalDate.of(year, 12, 12))) {
            day = none
            compose.waitUntil(10_000) { compose.onAllNodes(hasText("in The Lab", substring = true)).fetchSemanticsNodes().isEmpty() }
        }
    }

    @Test
    fun itCanBeHidden() {
        show()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNode(hasText("Your year in The Lab") and isToggleable()).performScrollTo().performClick()
        compose.onNodeWithContentDescription("Back").performScrollTo().performClick()
        compose.onNode(hasText("Weekly review") and hasClickAction()).performScrollTo().performClick()
        compose.onNode(hasText("Weekly review") and isHeading()).assertExists()
        waitFor("This week so far")
        compose.onNodeWithText("Look back further").assertDoesNotExist()
    }

    @Test
    fun threeYearsAreReadQuickly() = runBlocking {
        fill(years = 3)
        store.read { yearRecap(year, LocalDate.now()) }
        val started = System.nanoTime()
        store.read { yearRecap(year, LocalDate.now()) }
        val took = (System.nanoTime() - started) / 1_000_000
        println("A year after two others took $took ms")
        assertTrue("$took ms", took < 3_000)
    }
}
