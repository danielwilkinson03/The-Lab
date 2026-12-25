package com.thelab.app

import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.HABIT
import com.thelab.core.data.Habit
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.data.Weekday
import com.thelab.core.data.habits
import com.thelab.core.data.receiveProposals
import com.thelab.core.data.saveHabit
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.OffsetDateTime

/** Answers made-up suggestions with the real buttons. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class ProposalsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private var now = OffsetDateTime.parse("2031-04-05T12:30:00-05:00")
    private val today: LocalDate = LocalDate.parse("2031-04-05")
    private val old = Targets(
        LocalDate.parse("2031-03-01"), Nutrients(2_750_000, 175_000, 330_000, 80_000, null), Nutrients(2_950_000, 175_000, 377_500, 80_000, 35_000), null,
    )

    @Before
    fun fill() = runBlocking {
        store.edit {
            addVersion(TARGETS, old)
            add(FOOD_ENTRY, FoodEntry(today.minusDays(1), now.minusDays(1), "Rolled oats", null, "usda", 60.0, "g", 60_000, Nutrients(227_400, 7_900, 40_600, 3_900, 6_100)))
        }
        Unit
    }

    private fun receive(vararg proposals: String) = runBlocking {
        store.receiveProposals(Json.parseToJsonElement("""{"proposals":[${proposals.joinToString()}]}""").jsonObject, now)
    }

    private val burrito = """{"id":"food-0001","type":"food_entry","base_rev":null,"at":"2031-04-05T09:00:00-05:00",
        "reason":"You sent a photo of dinner. The calories are an estimate from its size.",
        "change":{"day":"2031-04-04","at":"2031-04-05T00:20:00-05:00","name":"Made-up burrito","brand":"Example Kitchen","source":"claude",
        "amount":1,"unit":"burrito","weight_mg":310000,"energy_cal":650000,"protein_mg":31000,"carbs_mg":78000,"fat_mg":22000,"fiber_mg":null}}"""

    private fun targets(id: String) = """{"id":"$id","type":"targets","base_rev":${runBlocking { store.read { inForce(TARGETS, today)!!.rev } }},
        "at":"2031-04-05T09:05:00-05:00","reason":"Your trend is rising faster than the 225 g a week you planned.",
        "change":{"every_day":{"energy_cal":2600000,"protein_mg":175000,"carbs_mg":292500,"fat_mg":80000,"fiber_mg":35000},
        "training_day":null,"rest_day":null}}"""

    private fun show() = compose.setContent { LabTheme { Surface { ProposalsScreen(onBack = {}, now = { now }) } } }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    /** Buttons rest for a moment after each answer. */
    private fun tapFirst(button: String) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(button) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(button).onFirst().performScrollTo().performClick()
    }

    private fun foods() = runBlocking { store.read { all(FOOD_ENTRY) } }.map { it.data.name }

    private fun targetsToday() = runBlocking { store.read { inForce(TARGETS, today) } }!!.data

    private fun foodThenTargets(name: String) {
        receive(burrito, targets("goal-0001"))
        show()
        waitFor("Made-up burrito")
        compose.onNodeWithText("Counts toward Fri, Apr 4, 2031").assertExists()
        compose.onNodeWithText("227 → 877 kcal").assertExists()
        compose.onNodeWithText("2,750 → 2,600 kcal").assertExists()
        compose.onNodeWithText("2,950 → 2,600 kcal").assertExists()
        compose.onNode(isRoot()).saveScreenshot("suggestions-$name")
        compose.onAllNodesWithText("Approve")[1].performScrollTo()
        compose.onNode(isRoot()).saveScreenshot("suggestions-$name-more")
    }

    @Test
    fun approvingAppliesOnlyThatSuggestion() {
        foodThenTargets("light")
        assertEquals("nothing happens before yes", listOf("Rolled oats"), foods())
        assertEquals(old, targetsToday())

        tapFirst("Approve")
        waitFor("Added to your food log.")
        assertEquals(listOf("Rolled oats", "Made-up burrito"), foods())
        assertEquals(old, targetsToday())

        tapFirst("Approve")
        waitFor("Your new targets start today.")
        assertEquals(2_600_000L, targetsToday().everyDay.energyCal)
        assertEquals(today, targetsToday().effectiveFrom)
        waitFor("Nothing waiting")
        compose.onNode(isRoot()).saveScreenshot("suggestions-answered")
    }

    @Test
    @Config(qualifiers = "+night")
    fun rejectingChangesNothing() {
        foodThenTargets("dark")
        repeat(2) {
            tapFirst("Reject")
            waitFor("Rejected. Nothing was changed.")
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Reject").fetchSemanticsNodes().size == 1 - it }
        }
        assertEquals(listOf("Rolled oats"), foods())
        assertEquals(old, targetsToday())
    }

    @Test
    fun largeTextStillFits() {
        RuntimeEnvironment.setFontScale(1.5f)
        foodThenTargets("large-text")
    }

    @Test
    fun aSuggestionThatNoLongerFitsCanOnlyBeRemoved() {
        receive(targets("goal-0001"))
        val mine = old.copy(effectiveFrom = today)
        runBlocking { store.edit { addVersion(TARGETS, mine) } }
        show()
        waitFor("This no longer fits")
        compose.onNodeWithText("Approve").assertDoesNotExist()
        compose.onNode(isRoot()).saveScreenshot("suggestions-out-of-date")
        compose.onNodeWithText("Remove").performClick()
        waitFor("Removed. Nothing was changed.")
        assertEquals(mine, targetsToday())
    }

    @Test
    fun aHabitShowsWhatChanges() {
        val old = Habit(today.minusDays(20), "made-up-walk", "Walk", Weekday.entries.toList(), null)
        runBlocking { store.edit { saveHabit(old) } }
        val rev = runBlocking { store.read { all(HABIT).single().rev } }
        fun habit(id: String, habitId: String?, base: Long?, change: String) = """{"id":"$id","type":"habit","base_rev":$base,
            "at":"2031-04-05T09:00:00-05:00","reason":"Every day turned out to be a lot.","change":{"habit_id":${habitId?.let { "\"$it\"" }},$change,"paused":false}}"""
        receive(
            habit("habit-0001", "made-up-walk", rev, """"name":"Evening walk","weekdays":["monday","wednesday","friday"],"times_a_week":null,"auto":null"""),
            habit("habit-0002", null, null, """"name":"Train","weekdays":null,"times_a_week":4,"auto":"workout""""),
        )
        show()
        waitFor("New habit")
        compose.onNodeWithText("Every day → Mon, Wed, Fri").assertExists()
        compose.onNodeWithText("Walk → Evening walk").assertExists()
        compose.onNodeWithText("4 times a week").assertExists()
        compose.onNode(isRoot()).saveScreenshot("suggestions-habits")
        tapFirst("Approve")
        waitFor("Your habit was changed.")
        tapFirst("Approve")
        waitFor("Added to your habits.")
        assertEquals(listOf("Evening walk", "Train"), runBlocking { store.read { habits(today) } }.map { it.habit.name })
    }

    @Test
    fun approvingTooLateSaysSo() {
        receive(burrito)
        show()
        waitFor("Made-up burrito")
        now = now.plusDays(20)
        tapFirst("Approve")
        waitFor("That suggestion can't be used any more. Nothing was changed.")
        assertEquals(listOf("Rolled oats"), foods())
    }

    @Test
    fun aDoubleTapNeverAnswersTheNextSuggestion() {
        receive(burrito, burrito.replace("food-0001", "food-0002").replace("Made-up burrito", "Second burrito"))
        show()
        waitFor("Second burrito")
        tapFirst("Approve")
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Approve").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Approve").performClick()
        waitFor("Added to your food log.")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Approve") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("Rolled oats", "Made-up burrito"), foods())
    }

    @Test
    fun aVeryLongNameIsShownWhole() {
        receive(burrito.replace("Made-up burrito", "Made-up burrito with everything on it ".repeat(2).trim() + " " + "x".repeat(24)))
        show()
        waitFor("with everything")
        compose.onNode(isRoot()).saveScreenshot("suggestions-long-name")
        compose.onNodeWithText("Approve").assertIsDisplayed()
    }

    @Test
    fun anEmptyInboxSaysHowItFills() {
        show()
        waitFor("Nothing waiting")
        compose.onNodeWithText("When you agree on a change", substring = true).assertIsDisplayed()
    }
}
