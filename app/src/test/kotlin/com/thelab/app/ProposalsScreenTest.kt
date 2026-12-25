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
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.HABIT
import com.thelab.core.data.Habit
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Program
import com.thelab.core.data.RECIPE
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.data.Tracking
import com.thelab.core.data.Weekday
import com.thelab.core.data.activeProgram
import com.thelab.core.data.follow
import com.thelab.core.data.habits
import com.thelab.core.data.programs
import com.thelab.core.data.receiveProposals
import com.thelab.core.data.saveHabit
import com.thelab.core.data.saveProgram
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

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

    private fun ingredient(name: String, amount: Double, unit: String, grams: Double?, kcal: Int, protein: Int, carbs: Int, fat: Int, brand: String? = null) =
        """{"name":"$name","brand":${brand?.let { "\"$it\"" }},"source":"claude","amount":$amount,"unit":"$unit","measure":"${if (grams == null) "serving" else "g"}",
        "unit_size":${if (grams == null) 1.0 else grams / amount},"per":${grams ?: amount},
        "nutrients":{"energy_cal":${kcal * 1000},"protein_mg":${protein * 1000},"carbs_mg":${carbs * 1000},"fat_mg":${fat * 1000},"fiber_mg":${if (grams == null) null else 2000}}}"""

    private val chili = """{"id":"dish-0001","type":"recipe","base_rev":null,"at":"2031-04-05T09:00:00-05:00",
        "reason":"From the link you sent. It doesn't say how much oil, so I assumed one tablespoon.",
        "change":{"name":"Made-up turkey chili","servings":4,"cooked_weight_mg":null,"ingredients":[
        ${ingredient("Ground turkey, 93% lean, raw", 1.0, "1 lb", 453.6, 680, 85, 0, 36, "Example Farm")},
        ${ingredient("Olive oil", 1.0, "1 tbsp", 13.5, 119, 0, 0, 13)},
        ${ingredient("Garlic", 3.0, "1 clove", 10.0, 15, 1, 3, 0)},
        ${ingredient("Kidney beans", 400.0, "g", 400.0, 508, 35, 91, 2)},
        ${ingredient("Spice mix", 1.0, "1 packet", null, 90, 3, 15, 2)}]}}"""

    private fun recipes() = runBlocking { store.read { all(RECIPE) } }.map { it.data.name }

    private fun aRecipeIsShownWhole(name: String) {
        receive(chili)
        show()
        waitFor("Made-up turkey chili")
        compose.onNodeWithText("5 ingredients, makes 4 servings").assertExists()
        compose.onNodeWithText("353 kcal", substring = true).assertExists()
        compose.onNodeWithText("3 × 1 clove (10 g) · 15 kcal", substring = true).assertExists()
        compose.onNodeWithText("Unknown: fiber. Not listed for Spice mix.").assertExists()
        compose.onNode(isRoot()).saveScreenshot("suggestions-recipe-$name")
        compose.onNodeWithText("Approve").performScrollTo()
        compose.onNode(isRoot()).saveScreenshot("suggestions-recipe-$name-more")
        assertEquals("nothing happens before yes", emptyList<String>(), recipes())
    }

    @Test
    fun anApprovedRecipeIsSavedAndNotLogged() {
        aRecipeIsShownWhole("light")
        tapFirst("Approve")
        waitFor("Added to your recipes.")
        assertEquals(listOf("Made-up turkey chili"), recipes())
        assertEquals("a recipe isn't something eaten", listOf("Rolled oats"), foods())
        receive(chili.replace("dish-0001", "dish-0002"))
        waitFor("You already have a recipe with this name.")
        tapFirst("Reject")
        waitFor("Rejected. Nothing was changed.")
        assertEquals(1, recipes().size)
    }

    @Test
    @Config(qualifiers = "+night")
    fun aRecipeFitsWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        aRecipeIsShownWhole("dark-large-text")
    }

    @Test
    fun aHabitShowsWhatChanges() {
        val old = Habit(today.minusDays(20), "made-up-walk", "Walk", Weekday.entries.toList(), null)
        runBlocking { store.edit { saveHabit(old) } }
        val rev = runBlocking { store.read { all(HABIT).single().rev } }
        fun habit(id: String, habitId: String?, base: Long?, change: String) = """{"id":"$id","type":"habit","base_rev":$base,
            "at":"2031-04-05T09:00:00-05:00","reason":"Every day turned out to be a lot.","change":{"habit_id":${habitId?.let { "\"$it\"" }},$change,"paused":false}}"""
        receive(
            habit("habit-0001", "made-up-walk", rev, """"name":"Evening walk","weekdays":["monday","wednesday","friday"],"times_a_week":null,"auto":null,"goal":{"amount":20,"unit":"minutes","step":5}"""),
            habit("habit-0002", null, null, """"name":"Train","weekdays":null,"times_a_week":4,"auto":"workout""""),
        )
        show()
        waitFor("New habit")
        compose.onNodeWithText("Every day → Mon, Wed, Fri").assertExists()
        compose.onNodeWithText("Walk → Evening walk").assertExists()
        compose.onNodeWithText("4 times a week").assertExists()
        compose.onNodeWithText("one tick → 20 minutes a day, 5 for each tap").assertExists()
        compose.onNode(isRoot()).saveScreenshot("suggestions-habits")
        tapFirst("Approve")
        waitFor("Your habit was changed.")
        tapFirst("Approve")
        waitFor("Added to your habits.")
        assertEquals(listOf("Evening walk", "Train"), runBlocking { store.read { habits(today) } }.map { it.habit.name })
    }

    private fun set(from: Int, to: Int) = PlannedSet(SetType.WORKING, repsMin = from.toLong(), repsMax = to.toLong())

    private fun planned(id: String, name: String, sets: Int, note: String? = null, superset: Int? = null) = PlannedExercise(
        "plan-$id", "made-up-$id", Exercise(name, Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS), List(sets) { set(8, 12) }, superset, note = note,
    )

    private fun program(id: String, base: Long?, change: String) = """{"id":"$id","type":"program","base_rev":$base,
        "at":"2031-04-05T09:00:00-05:00","reason":"Your bench has stood still for three weeks, and you have less time on Fridays.","change":$change}"""

    private fun exercise(id: String?, name: String, sets: Int, rest: Int? = null) = """{"id":${id?.let { "\"plan-$it\"" }},"exercise_id":"made-up-${id ?: "new"}",
        "exercise":{"name":"$name","main_muscle":"chest","other_muscles":[],"equipment":"barbell","tracking":"weight_reps"},
        "sets":[${List(sets) { """{"type":"working","reps_min":6,"reps_max":10,"weight_g":null,"percent_tenths":null,"rir_tenths":20,"seconds":null,"distance_cm":null}""" }.joinToString()}],
        "superset":null,"rest_s":$rest,"progression":null}"""

    @Test
    fun aProgramShowsEverythingThatChanges() {
        val upper = Routine("made-up-upper", "Upper", listOf(planned("bench", "Bench press", 3, note = "Feet flat"), planned("row", "Row", 3), planned("fly", "Fly", 2)))
        val old = Program(today.minusDays(20), "made-up-program", "Upper lower", Program.Order.NEXT_IN_LINE, listOf(upper, Routine("made-up-lower", "Lower", listOf(planned("squat", "Squat", 3)))))
        runBlocking { store.edit { saveProgram(old, old.effectiveFrom); follow(old.programId, old.effectiveFrom) } }
        val rev = runBlocking { store.read { all(PROGRAM).single().rev } }
        val row = Json { encodeDefaults = true }.encodeToJsonElement(upper.exercises[1]).jsonObject.let { JsonObject(it - "note") }
        val change = { id: String?, routine: String?, follow: Boolean ->
            """{"program_id":${id?.let { "\"$it\"" }},"name":"${if (id == null) "Short days" else "Upper lower"}","order":"next_in_line","cycle_weeks":1,"week_now":null,"follow":$follow,
            "routines":[{"id":${routine?.let { "\"$it\"" }},"name":"Upper","weekdays":[],"week":null,"exercises":[
            ${exercise(if (id == null) null else "bench", "Bench press", 4, rest = 150)}${if (id == null) "" else ",$row"},${exercise(null, "Dip", 2)}]}]}"""
        }
        receive(program("prog-0001", rev, change(old.programId, "made-up-upper", false)), program("prog-0002", null, change(null, null, true)))
        show()
        waitFor("Change a program")
        waitFor("Sets: 3 × 8–12 → 4 × 6–10 · 2 in reserve")
        compose.onNodeWithText("Rest: as usual → 2:30").assertExists()
        compose.onNodeWithText("Stays the same: Row").assertExists()
        compose.onNodeWithText("Added: Dip").assertExists()
        compose.onNodeWithText("Removed: Fly").assertExists()
        compose.onNodeWithText("Removed: Lower").assertExists()
        compose.onNodeWithText("You start following it instead of Upper lower.").assertExists()
        compose.onNode(isRoot()).saveScreenshot("suggestions-program")
        compose.onNodeWithText("New program").performScrollTo()
        compose.onAllNodesWithText("Approve")[1].performScrollTo()
        compose.onNode(isRoot()).saveScreenshot("suggestions-program-new")

        val saved = { runBlocking { store.read { programs(today) } }.map { it.data } }
        assertEquals("nothing happens before yes", listOf(old), saved())
        tapFirst("Approve")
        waitFor("Your program was changed.")
        assertEquals("Feet flat", saved().single().routines.single().exercises.first().note)
        tapFirst("Approve")
        waitFor("Added to your programs.")
        assertEquals("Short days", runBlocking { store.read { activeProgram(today) } }!!.data.name)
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
