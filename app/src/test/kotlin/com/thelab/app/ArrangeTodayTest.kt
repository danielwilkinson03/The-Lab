package com.thelab.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.Nutrients
import com.thelab.core.data.SetType
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.data.Tracking
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeighIn
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.ui.LabTheme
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
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.math.sin

/** The owner puts cards on Today, takes them off and changes their order, with every real feature on made-up data. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class ArrangeTodayTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val today = LocalDate.now()
    private val visibility = FeatureVisibility()

    private fun show() = compose.setContent {
        CompositionLocalProvider(LocalFeatureVisibility provides visibility) { LabTheme { LabShell(FEATURES) } }
    }

    private fun openPage() {
        compose.onNodeWithContentDescription("Customize Today").performClick()
        compose.onNode(hasText("Customize Today") and isHeading()).assertIsDisplayed()
    }

    private fun switch(label: String) = compose.onNode(hasText(label) and isToggleable()).performScrollTo()

    private fun back() = compose.onNodeWithContentDescription("Back").performScrollTo().performClick()

    private fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    /** What a new start of the app would show. */
    private fun saved() = TodayLayout.load(app).arrange(FEATURES, visibility).on.map { it.label }

    private fun at(daysAgo: Int, hour: Int): OffsetDateTime = today.minusDays(daysAgo.toLong()).atTime(hour, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime()

    private val usual = listOf("What's next", "Food", "Water", "Weight", "Workouts", "Habits", "Your year in The Lab", "Weekly review", "What works for me", "Sick, traveling or swamped")

    private fun fill() = runBlocking {
        store.edit {
            addVersion(TARGETS, Targets(today.minusDays(60), Nutrients(2_500_000, 160_000, 300_000, 70_000, null), null, null))
            for (n in 40 downTo 0) {
                val day = today.minusDays(n.toLong())
                val wave = sin(n * 1.7)
                if (n % 11 != 5) add(FOOD_ENTRY, FoodEntry(day, at(n, 0), "Made-up food", null, "made_up", 1.0, "1 bowl", null, Nutrients(2_450_000 + (wave * 300_000).toLong(), 155_000 + (wave * 20_000).toLong(), 280_000, 70_000, null)))
                if (n % 4 != 0) add(WEIGH_IN, WeighIn(day, at(n, 0), 80_000 - n * 30L + (wave * 500).toLong()))
                if (n % 3 == 0) add(WORKOUT, workout(n))
            }
        }
    }

    private fun workout(daysAgo: Int): Workout {
        fun exercise(name: String, muscle: Muscle, grams: Long) = WorkoutExercise(
            "made-up-${muscle.name}-$daysAgo", null, "made-up-${muscle.name}", Exercise(name, muscle, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS), null, null, null,
            List(3) { WorkoutSet("made-up-${muscle.name}-$daysAgo-$it", SetType.WORKING, null, at(daysAgo, 0), grams, 8, null, null, null) },
        )
        return Workout(
            today.minusDays(daysAgo.toLong()), at(daysAgo, 0), at(daysAgo, 0), "Full body", null, null, null, null,
            listOf(exercise("Bench press", Muscle.CHEST, 70_000L + (40 - daysAgo) * 200), exercise("Squat", Muscle.QUADS, 100_000L + (40 - daysAgo) * 300)),
        )
    }

    @Test
    fun aCardCanBeTakenOffAndPutBack() {
        show()
        assertEquals(usual, saved())
        openPage()
        compose.onNode(isRoot()).saveScreenshot("customize-today-cards")
        compose.onNodeWithText("Back to the usual cards and order").performScrollTo().assertIsNotEnabled()
        switch("Weight").assertIsOn().performClick()
        switch("Weight").assertIsOff()
        assertEquals(usual - "Weight", saved())
        back()
        compose.onNodeWithText("No weigh-in yet today", substring = true).assertDoesNotExist()
        openPage()
        switch("Weight").performClick()
        assertEquals("It comes last", usual - "Weight" + "Weight", saved())
        back()
        waitFor("No weigh-in yet today")
    }

    @Test
    fun everyChartTrackerAndToolShowsWhatWasLogged() {
        fill()
        show()
        openPage()
        val extra = listOf("Strength goals", "Plate clubs", "Calories over time", "Protein over time", "Calories burned over time", "Weight over time", "A lift over time", "Sets this week", "Body map", "Calendars", "Log food", "Work out plates")
        for (label in extra) switch(label).assertIsOff().performClick()
        for (label in usual) switch(label).performClick()
        assertEquals(extra, saved())
        back()
        waitFor("a day on average")
        waitFor("Dots are weigh-ins")
        waitFor("Best set of each workout")
        for ((n, title) in listOf("Strength goals", "Protein over time", "Weight over time", "Squat", "Calendars", "Work out plates").withIndex()) {
            compose.onAllNodes(hasText(title, substring = true))[0].performScrollTo()
            compose.waitForIdle()
            compose.onNode(isRoot()).saveScreenshot("today-extra-cards-$n")
        }
        // The lift that was picked stays, and a tool opens its page on top of Today.
        // The chips scroll sideways, so this scrolls the page to the title above them.
        compose.onNodeWithText("Estimated max over time").performScrollTo()
        compose.onNode(hasText("Squat") and isSelectable()).performClick()
        compose.waitForIdle()
        assertEquals("made-up-QUADS", app.getSharedPreferences("today_lift", 0).getString("exercise", null))
        compose.onNode(hasText("Work out plates")).performScrollTo().performClick()
        waitFor("Add your gym")
        back()
        compose.onNodeWithText("Quick add").performScrollTo().performClick()
        waitFor("Protein")
    }

    private fun rowsInOrder() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNodes()
        .sortedBy { it.positionInRoot.y }.map { it.config[SemanticsProperties.Text].first().text }

    private fun drag(label: String, rows: Float) {
        val row = compose.onNode(hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
        row.performTouchInput {
            val handle = Offset(right - 20f, centerY)
            down(handle)
            // In root terms the finger moves on steadily, while the row follows it.
            val step = height * rows / 40
            repeat(40) { moveBy(Offset(0f, step)) }
            up()
        }
        compose.waitForIdle()
    }

    @Test
    fun cardsAreDraggedIntoAnotherOrder() {
        show()
        openPage()
        compose.onNodeWithText("Order").performClick()
        assertEquals(usual, rowsInOrder())
        compose.onNode(isRoot()).saveScreenshot("customize-today-order")
        drag("Habits", -4f)
        val moved = listOf("What's next", "Habits", "Food", "Water", "Weight", "Workouts") + usual.drop(6)
        assertEquals(moved, rowsInOrder())
        assertEquals(moved, saved())
        // Far past the end, it stays last.
        drag("Habits", 20f)
        assertEquals(usual - "Habits" + "Habits", saved())
        compose.onNodeWithText("Back to the usual cards and order").performScrollTo().performClick()
        assertEquals(usual, saved())
        compose.onNodeWithText("Undo: back to my own page").performClick()
        assertEquals(usual - "Habits" + "Habits", saved())
    }

    @Test
    fun aScreenReaderCanMoveCards() {
        show()
        openPage()
        compose.onNodeWithText("Order").performClick()
        val row = compose.onNode(hasText("Weight") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNode()
        compose.runOnUiThread { row.config.getOrNull(SemanticsActions.CustomActions)!!.first { it.label == "Move up" }.action() }
        compose.waitForIdle()
        assertEquals(listOf("What's next", "Food", "Weight", "Water"), saved().take(4))
    }

    @Test
    fun aHiddenTabKeepsThePlaceOfItsCard() {
        val layout = TodayLayout()
        fun cards() = layout.arrange(FEATURES, visibility).on
        fun card(label: String) = cardsOf(FEATURES).first { it.label == label }
        visibility.setShown("weight", false)
        assertEquals(usual - "Weight", cards().map { it.label })
        layout.move(card("Workouts"), card("What's next"), FEATURES, visibility)
        assertEquals(listOf("Workouts", "What's next", "Food", "Water", "Habits"), cards().map { it.label }.take(5))
        visibility.setShown("weight", true)
        assertEquals(listOf("Workouts", "What's next", "Food", "Weight", "Water", "Habits"), cards().map { it.label }.take(6))
    }

    @Test
    fun aCardThatIsNewInTheAppShowsUpLast() {
        // Saved before the app had a Habits card.
        val layout = TodayLayout(TodayLayout.Choice(listOf("weight.today", "food.today"), off = cardsOf(emptyList()).map { it.id }.toSet() + "workouts.today"))
        assertEquals(listOf("Weight", "Food", "Habits"), layout.arrange(FEATURES, visibility).on.map { it.label }.filter { it in listOf("Weight", "Food", "Workouts", "Habits") })
    }

    @Test
    fun puttingACardOnTodayShowsThePartItBelongsTo() {
        val layout = TodayLayout()
        val card = cardsOf(FEATURES).first { it.label == "Calendars" }
        visibility.setShown("habits.calendars", false)
        layout.turnOn(card, FEATURES, visibility)
        assertTrue(visibility.isShown("habits.calendars"))
        assertTrue(layout.arrange(FEATURES, visibility).on.any { it.id == card.id })
        layout.turnOff(card, FEATURES, visibility)
        assertTrue("Only the card goes away", visibility.isShown("habits.calendars"))
    }

    @Test
    fun anEmptyPageSaysHowToFillIt() {
        show()
        openPage()
        for (label in usual) switch(label).performClick()
        back()
        compose.onNodeWithText("Nothing is on this page", substring = true).assertIsDisplayed()
        compose.onNode(hasContentDescription("Customize Today")).assertIsDisplayed()
    }
}
