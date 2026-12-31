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
import com.thelab.core.data.ACTIVE_PROGRAM
import com.thelab.core.data.EXERCISE
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.HABIT
import com.thelab.core.data.Habit
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PLANNED_FOOD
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
import com.thelab.core.data.WATER_ENTRY
import com.thelab.core.data.WATER_GOAL
import com.thelab.core.data.Weekday
import com.thelab.core.data.activeProgram
import com.thelab.core.data.follow
import com.thelab.core.data.habits
import com.thelab.core.data.oneTimeWorkouts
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
        waitFor("Added Made-up burrito")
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
        val row = Json { encodeDefaults = true }.encodeToJsonElement(upper.exercises[1]).jsonObject.let { JsonObject(it - "note" - "plan_id") }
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
        waitFor("Added Made-up burrito")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Approve") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("Rolled oats", "Made-up burrito"), foods())
    }

    @Test
    fun anEstimateSaysSoAndCanBeTakenBack() {
        receive(burrito.replace(""""source":"claude"""", """"source":"claude_estimate""""))
        show()
        waitFor("An estimate. The real numbers can be well off.")
        compose.onNode(isRoot()).saveScreenshot("suggestions-estimate")
        tapFirst("Approve")
        waitFor("Added Made-up burrito")
        assertEquals("claude_estimate", runBlocking { store.read { all(FOOD_ENTRY) } }.last().data.source)
        compose.onNode(isRoot()).saveScreenshot("suggestions-estimate-approved")
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(10_000) { foods() == listOf("Rolled oats") }
    }

    private fun eaten(name: String, amount: Int, unit: String, kcal: Int, protein: Int, carbs: Int, fat: Int, fiber: Int?, source: String = "claude_estimate") =
        """{"day":"2031-04-05","at":"2031-04-05T08:10:00-05:00","name":"$name","brand":null,"source":"$source","amount":$amount,"unit":"$unit","weight_mg":null,
        "energy_cal":${kcal * 1000},"protein_mg":${protein * 1000},"carbs_mg":${carbs * 1000},"fat_mg":${fat * 1000},"fiber_mg":${fiber?.times(1000)}}"""

    private val breakfast = """{"id":"meal-0001","type":"meal","base_rev":null,"at":"2031-04-05T09:00:00-05:00",
        "reason":"You typed breakfast. I assumed one teaspoon of butter on each toast and 2% milk in the coffee.",
        "change":{"foods":[${eaten("Eggs, scrambled", 3, "eggs", 220, 19, 2, 15, 0)},${eaten("Toast", 2, "slices", 160, 5, 30, 2, 2)},
        ${eaten("Butter", 2, "tsp", 68, 0, 0, 8, 0)},${eaten("Made-up protein shake", 1, "scoop", 120, 24, 3, 2, null, "claude")}]}}"""

    private fun aMealIsShownFoodByFood(name: String) {
        receive(breakfast)
        show()
        waitFor("Eggs, scrambled")
        compose.onNodeWithText("3 eggs · Estimate").assertExists()
        compose.onNodeWithText("1 scoop").assertExists()
        compose.onNodeWithText("at least 2.0 g").assertExists()
        compose.onNodeWithText("nothing logged → 568 kcal").assertExists()
        compose.onNode(isRoot()).saveScreenshot("suggestions-meal-$name")
        assertEquals("nothing happens before yes", listOf("Rolled oats"), foods())
    }

    @Test
    fun aMealIsAddedWithOneTapAndTakenBackWithOne() {
        aMealIsShownFoodByFood("light")
        tapFirst("Approve")
        waitFor("Added 4 foods")
        assertEquals(listOf("Rolled oats", "Eggs, scrambled", "Toast", "Butter", "Made-up protein shake"), foods())
        compose.onNode(isRoot()).saveScreenshot("suggestions-meal-approved")
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(10_000) { foods() == listOf("Rolled oats") }
    }

    @Test
    @Config(qualifiers = "+night")
    fun aMealFitsWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        aMealIsShownFoodByFood("dark-large-text")
    }

    private fun forTomorrow(food: String) = food.replace("\"day\":\"2031-04-05\",\"at\":\"2031-04-05T08:10", "\"day\":\"2031-04-06\",\"at\":\"2031-04-06T19:00")

    private val dinner get() = suggestion(
        "plan-0001", "planned_meal", null, "You asked for a dinner that fits tomorrow. Both foods are ones you often log.",
        """{"foods":[${forTomorrow(eaten("Salmon, baked", 1, "fillet", 350, 38, 0, 21, 0))},${forTomorrow(eaten("Rice, cooked", 1, "cup", 205, 4, 45, 0, 1, "claude"))}]}""",
    )
    private val bottle get() = suggestion("sips-0001", "water_entry", null, "You said you drank a bottle.", """{"day":"2031-04-05","at":"2031-04-05T11:10:00-05:00","name":"Bottle","volume_ul":499793}""")
    private val waterGoal get() = suggestion("sips-0002", "water_goal", null, "You want to drink more.", """{"volume_ul":2365882}""")

    private fun planned() = runBlocking { store.read { all(PLANNED_FOOD) } }.map { it.data.name }

    private fun drinks() = runBlocking { store.read { all(WATER_ENTRY) } }.size

    private fun aPlannedDinner(name: String) {
        receive(dinner)
        show()
        waitFor("Add to your meal plan")
        compose.onNodeWithText("Planned for Sun, Apr 6, 2031 at 7:00 PM").assertExists()
        compose.onNodeWithText("nothing → 555 kcal").assertExists()
        compose.onNode(isRoot()).saveScreenshot("suggestions-plan-$name")
        assertEquals("nothing happens before yes", emptyList<String>(), planned())
    }

    @Test
    fun aDinnerForTomorrowIsPlannedAndTakenBack() {
        aPlannedDinner("light")
        tapFirst("Approve")
        compose.waitUntil(10_000) { planned() == listOf("Salmon, baked", "Rice, cooked") }
        assertEquals("a plan isn't eaten yet", listOf("Rolled oats"), foods())
        waitFor("Undo")
        compose.onNode(isRoot()).saveScreenshot("suggestions-plan-approved")
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(10_000) { planned().isEmpty() }
    }

    @Test
    @Config(qualifiers = "+night")
    fun aPlannedDinnerFitsWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        aPlannedDinner("dark-large-text")
    }

    @Test
    fun waterAndItsGoalShowWhatChanges() {
        receive(bottle, waterGoal)
        show()
        waitFor("Add to your water")
        compose.onNodeWithText("nothing logged → 16.9 oz").assertExists()
        compose.onNodeWithText("no goal → 80 oz").assertExists()
        compose.onNode(isRoot()).saveScreenshot("suggestions-water")
        assertEquals("nothing happens before yes", 0, drinks())
        tapFirst("Approve")
        compose.waitUntil(10_000) { drinks() == 1 }
        waitFor("Undo")
        compose.onNode(isRoot()).saveScreenshot("suggestions-water-approved")
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(10_000) { drinks() == 0 }
        tapFirst("Approve")
        waitFor("Your new water goal starts today.")
        assertEquals(2_365_882L, runBlocking { store.read { inForce(WATER_GOAL, today) } }!!.data.volumeUl)
        assertEquals(listOf("Rolled oats"), foods())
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

    private val pullUp = """{"name":"Pull-up","main_muscle":"lats","other_muscles":["biceps"],"equipment":"bodyweight","tracking":"bodyweight_reps"}"""

    private fun suggestion(id: String, type: String, base: Long?, reason: String, change: String) =
        """{"id":"$id","type":"$type","base_rev":$base,"at":"2031-04-05T09:00:00-05:00","reason":"$reason","change":$change}"""

    private fun followed(): Long = runBlocking {
        val lower = Routine("made-up-lower", "Lower", listOf(planned("squat", "Squat", 3)))
        val home = Program(today.minusDays(20), "made-up-home", "Home days", Program.Order.NEXT_IN_LINE, listOf(Routine("made-up-any", "Any day", listOf(planned("row", "Row", 3)))))
        store.edit {
            saveProgram(Program(today.minusDays(20), "made-up-program", "Upper lower", Program.Order.NEXT_IN_LINE, listOf(lower)), today.minusDays(20))
            saveProgram(home, today.minusDays(20))
            follow("made-up-program", today.minusDays(20))
        }
        store.read { inForce(ACTIVE_PROGRAM, today) }!!.rev
    }

    private val hotel = suggestion(
        "once-0001", "planned_workout", null, "The hotel has no barbell, and you have 30 minutes.",
        """{"planned_workout_id":null,"day":"2031-04-06","name":"Hotel gym","program_id":"made-up-program","routine_id":"made-up-lower","exercises":[
        {"exercise_id":"std-pull-up","exercise":$pullUp,"sets":[{"type":"working","reps_min":5,"reps_max":8,"weight_g":null,"percent_tenths":null,"rir_tenths":null,"seconds":null,"distance_cm":null}],"superset":1,"rest_s":60},
        {"exercise_id":null,"exercise":{"name":"Suitcase squat","main_muscle":"quads","other_muscles":["glutes"],"equipment":"other","tracking":"weight_reps"},
        "sets":[{"type":"working","reps_min":12,"reps_max":15,"weight_g":null,"percent_tenths":null,"rir_tenths":20,"seconds":null,"distance_cm":null}],"superset":1,"rest_s":null}]}""",
    )

    private fun aWorkoutForOneDay(name: String) {
        followed()
        receive(hotel)
        show()
        waitFor("For tomorrow, just this once.")
        compose.onNodeWithText("Takes the place of Lower. Your program goes on after it, and stays as it is.").assertExists()
        compose.onNodeWithText("Superset: with Pull-up", substring = true).assertExists()
        compose.onNodeWithText("New in your list of exercises").assertExists()
        compose.onNodeWithText("Quads · also glutes", substring = true).assertExists()
        compose.onNode(isRoot()).saveScreenshot("suggestions-workout-$name")
        compose.onNodeWithText("Approve").performScrollTo()
        compose.onNode(isRoot()).saveScreenshot("suggestions-workout-$name-more")
    }

    @Test
    fun aWorkoutForOneDayIsShownWholeAndPlanned() {
        aWorkoutForOneDay("light")
        assertEquals("nothing happens before yes", 0, runBlocking { store.read { oneTimeWorkouts(today) } }.size)
        tapFirst("Approve")
        waitFor("Planned. Find it in the Workouts tab")
        assertEquals("Hotel gym", runBlocking { store.read { oneTimeWorkouts(today) } }.single().data.name)
        assertEquals(listOf("Suitcase squat"), runBlocking { store.read { all(EXERCISE) } }.map { it.data.name })
    }

    @Test
    @Config(qualifiers = "+night")
    fun aWorkoutForOneDayFitsWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        aWorkoutForOneDay("dark-large-text")
    }

    @Test
    fun anotherProgramAndExerciseSettingsShowWhatChanges() {
        val rev = followed()
        runBlocking { store.edit { set(EXERCISE_SETTINGS, "std-pull-up", ExerciseSettings(note = "Wide grip", restS = 120)) } }
        receive(
            suggestion("foll-0001", "active_program", rev, "You are home for two weeks.", """{"program_id":"made-up-home"}"""),
            suggestion(
                "sett-0001", "exercise_settings", null, "You said the rests feel too long.",
                """{"exercises":[{"exercise_id":"std-pull-up","exercise":$pullUp,"was":{"rest_s":120,"max_g":null,"suggest":true,"progression":null},
                "now":{"rest_s":90,"max_g":20000,"suggest":true,"goal":{"weight_g":45359,"since":"2031-04-05"},"progression":{"method":"weight","step_g":null,"good_workouts":2,"bad_workouts":null,"back_off_tenths":100}}}]}""",
            ),
        )
        show()
        waitFor("Follow another program")
        compose.onNodeWithText("Instead of Upper lower, from today on. That one stays saved.").assertExists()
        compose.onNodeWithText("Rest: 2:00 → 1:30").assertExists()
        compose.onNodeWithText("Strength goal: ", substring = true).assertExists()
        compose.onNodeWithText("Next weights: the usual rule → Adds", substring = true).assertExists()
        compose.onNodeWithText("Suggested weights", substring = true).assertDoesNotExist()
        compose.onNode(isRoot()).saveScreenshot("suggestions-follow-and-settings")
        tapFirst("Approve")
        waitFor("You're following Home days now.")
        tapFirst("Approve")
        waitFor("The settings were changed.")
        assertEquals("Home days", runBlocking { store.read { activeProgram(today) } }!!.data.name)
        assertEquals("Wide grip" to 90L, runBlocking { store.read { get(EXERCISE_SETTINGS, "std-pull-up") } }!!.data.let { it.note to it.restS })
    }

    @Test
    fun aNewPhaseShowsItsPaceAndTargets() {
        val base = runBlocking {
            store.edit {
                addVersion(GOAL, Goal(today.minusDays(30), Goal.Phase.BULK, 227, null))
                addVersion(GOAL, Goal(today.plusDays(30), Goal.Phase.MAINTAIN, null, null))
            }
            store.read { inForce(GOAL, today) }!!.rev
        }
        receive(
            suggestion(
                "goal-0001", "goal", base, "You want to be leaner by summer.",
                """{"phase":"cut","weekly_change_g":-454,"goal_weight_g":77111,"targets":{"every_day":{"energy_cal":2300000,"protein_mg":180000,"carbs_mg":215000,"fat_mg":80000,"fiber_mg":null},"training_day":null,"rest_day":null}}""",
            ),
        )
        show()
        waitFor("Start a new phase")
        compose.onNodeWithText("Bulk → Cut").assertExists()
        compose.onNodeWithText("2,750 → 2,300 kcal").assertExists()
        compose.onNodeWithText("The maintain phase you planned", substring = true).assertExists()
        compose.onNode(isRoot()).saveScreenshot("suggestions-phase")
        tapFirst("Approve")
        waitFor("Your new phase and its targets start today.")
        assertEquals(Goal.Phase.CUT, runBlocking { store.read { inForce(GOAL, today) } }!!.data.phase)
        assertEquals(2_300_000L, targetsToday().everyDay.energyCal)
        waitFor("New phase")
    }
}
