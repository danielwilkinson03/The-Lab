package com.thelab.food.targets

import android.app.AlarmManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.Program
import com.thelab.core.data.TARGETS
import com.thelab.core.data.TARGET_SHIFT
import com.thelab.core.data.TargetCheck
import com.thelab.core.data.TargetShift
import com.thelab.core.data.WEEKLY_TARGETS
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.setMode
import com.thelab.core.data.AutoMode
import com.thelab.core.data.Targets
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeighIn
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.activeProgram
import com.thelab.core.data.follow
import com.thelab.core.data.nutrientsFor
import com.thelab.core.data.saveProgram
import com.thelab.core.data.season
import com.thelab.core.data.startPhase
import com.thelab.core.data.weekStart
import com.thelab.core.data.checkTargets
import com.thelab.core.data.weekStart
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.inFull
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.sin

/** Uses the real screens on made-up food and weights. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class TargetsTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.now()
    private val bulkDay = today.minusDays(40)
    private val bulk = Goal(bulkDay, Goal.Phase.BULK, 200, 84_000)
    private val bulkTargets = Targets(bulkDay, nutrientsFor(2_750_000, 160, 80), null, null)

    /** Five weeks of a bulk: about 2,850 kcal a day and a slow gain, with ups and downs on the scale. */
    private fun fillWeeks(mode: AutoMode = AutoMode.ASK, targets: Targets = bulkTargets, skipFood: (Int) -> Boolean = { false }) = runBlocking {
        store.edit {
            setMode(WEEKLY_TARGETS, mode)
            set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.MONDAY))
            addVersion(GOAL, bulk)
            addVersion(TARGETS, targets)
            for (n in 35 downTo 1) {
                val day = today.minusDays(n.toLong())
                val at = day.atTime(7, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime()
                add(WEIGH_IN, WeighIn(day, at, 80_000 + (35 - n) * 22L + (500 * sin(n * 2.3)).toLong()))
                val eaten = 2_850_000 + (n % 5 - 2) * 120_000L
                if (!skipFood(n)) add(FOOD_ENTRY, FoodEntry(day, at, "Everything", null, "quick_add", null, null, null, Nutrients.UNKNOWN.copy(energyCal = eaten)))
            }
        }
    }

    private fun goals() = runBlocking { store.read { all(GOAL) } }.map { it.data }

    private fun targets() = runBlocking { store.read { all(TARGETS) } }.map { it.data }

    private fun show(first: NavKey = TargetsHome, visibility: FeatureVisibility = FeatureVisibility()) = compose.setContent {
        var screens by remember { mutableStateOf(listOf(first)) }
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                screens = screens + screen
            }

            override fun back() {
                screens = if (screens.size > 1) screens.dropLast(1) else listOf(TargetsHome)
            }
        }
        CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
            LabTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    when (val screen = screens.last()) {
                        is EditTargets -> EditTargetsScreen(screen, navigator)
                        EditDayTargets -> EditDayTargetsScreen(navigator)
                        is PlanBigDay -> BigDayScreen(screen, navigator)
                        ChoosePhase -> ChoosePhaseScreen(navigator)
                        SeasonHome -> SeasonScreen(navigator)
                        is PlanBlock -> ChoosePhaseScreen(navigator, screen)
                        else -> TargetsScreen(navigator)
                    }
                }
            }
        }
    }

    private fun waitFor(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performClick()
    }

    private fun key(description: String) = compose.onNodeWithContentDescription(description).performClick()

    private fun type(keys: String) = keys.forEach { key(if (it == '.') "Decimal point" else "$it") }

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    @Test
    fun startsABulkFromNothing() {
        runBlocking { store.edit { set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.MONDAY)) } }
        show()
        waitFor("Start with a phase")
        picture("targets-empty")
        tap("Choose a phase")
        waitFor("Calories you burn a day")
        key("Next")
        waitFor("Type the calories you burn a day")
        picture("targets-phase-first")
        type("2800")
        key("Next")
        type("0.5")
        key("Next")
        key("Next")
        waitFor("Protein")
        // Half a pound a week is 250 kcal a day.
        compose.onNodeWithText("3050").assertIsDisplayed()
        assertEquals("nothing is saved before Start", 0, goals().size)
        picture("targets-numbers-first")
        key("Start")
        waitFor("Gain 0.5 lb a week")
        assertEquals(listOf(Goal(today, Goal.Phase.BULK, 227, null)), goals())
        assertEquals(3_050_000L, targets().single().everyDay.energyCal)
        picture("targets-started")
    }

    @Test
    fun theWeeklyUpdateExplainsItselfAndWaitsForAYes() {
        fillWeeks()
        show()
        waitFor("This week's update")
        waitFor("You burn about")
        picture("targets-update-light")
        assertEquals(listOf(bulkTargets), targets())
        compose.onNodeWithText("Use from today").performClick()
        waitFor("Your targets were set this week.")
        val (old, new) = targets()
        assertEquals(bulkTargets, old)
        assertEquals(today, new.effectiveFrom)
        assertTrue(new.everyDay.energyCal!! > old.everyDay.energyCal!! - 300_000)
        assertEquals(160_000L, new.everyDay.proteinMg)
        val change = runBlocking { store.read { automaticChanges(today, 5, WEEKLY_TARGETS) } }.single()
        assertEquals("Daily calories from ${kcal(old.everyDay.energyCal!!)} to ${kcal(new.everyDay.energyCal!!)}", change.data.title)
        assertTrue(change.canUndo && !change.data.byItself)
        compose.onNodeWithText("Calories burned").performScrollTo()
        picture("targets-burned-light")
    }

    /** What the app does at the start, after each save and when a week begins. */
    private fun look() = runBlocking { WeeklyTargets.update(RuntimeEnvironment.getApplication()) }

    private fun changes() = runBlocking { store.read { automaticChanges(today, 5, WEEKLY_TARGETS) } }

    @Test
    fun theWeeklyUpdateAppliesByItselfAndCanBeUndone() {
        fillWeeks(AutoMode.DO_IT)
        look()
        look()
        val (old, new) = targets()
        assertEquals("looking twice changes it once", 2, targets().size)
        assertEquals(bulkTargets to today, old to new.effectiveFrom)
        val change = changes().single()
        assertTrue(change.data.byItself)
        show()
        waitFor("Updated by itself today.")
        waitFor(change.data.title)
        waitFor(change.data.why)
        picture("targets-updated-by-itself")
        assertTrue(change.data.why in askAbout(runBlocking { store.read { targetsPage(today) } }, today)!!)
        compose.onNodeWithText("Undo").performScrollTo().performClick()
        waitFor("Your targets were set this week.")
        assertEquals(bulkTargets.copy(effectiveFrom = today), targets().last())
        look()
        assertEquals("what was undone stays undone", 3, targets().size)
    }

    @Test
    @Config(qualifiers = "+night")
    fun updatedByItselfInDark() {
        fillWeeks(AutoMode.DO_IT)
        look()
        show()
        waitFor("Updated by itself today.")
        picture("targets-updated-by-itself-dark")
    }

    @Test
    fun aBigChangeWaitsForAYes() {
        val high = Targets(bulkDay, nutrientsFor(3_800_000, 160, 80), null, null)
        fillWeeks(AutoMode.DO_IT, high)
        look()
        assertEquals(listOf(high), targets())
        show()
        waitFor("This is a big change, so it waits for your OK.")
        picture("targets-update-big")
        compose.onNodeWithText("Use from today").performScrollTo().performClick()
        waitFor("Your targets were set this week.")
        assertTrue(!changes().single().data.byItself)
    }

    @Test
    fun theWeeklyUpdateAsksAboutALowDayFirst() {
        // The one that began last, because the question is only there for the first three days of a week.
        val startsOn = WeekStart.entries.maxBy { today.weekStart(it) }
        val first = today.weekStart(startsOn)
        val low = first.minusDays(2)
        fillWeeks(AutoMode.DO_IT) { today.minusDays(it.toLong()) == low }
        val at = low.atTime(9, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime()
        runBlocking { store.edit { set(PREFERENCES, Preferences(WeightUnit.LB, startsOn)); add(FOOD_ENTRY, FoodEntry(low, at, "Breakfast", null, "quick_add", null, null, null, Nutrients.UNKNOWN.copy(energyCal = 400_000))) } }
        val check = runBlocking { store.read { checkTargets(first, startsOn) } } as TargetCheck.Update
        assertEquals(TargetCheck.Waits.LOW_DAYS, check.waits)
        // On a Thursday or Friday no week is that new.
        if (today >= first.plusDays(3)) return
        look()
        assertEquals(listOf(bulkTargets), targets())
        show()
        waitFor("Did you log everything?")
        picture("targets-low-day")
        compose.onNodeWithText("I missed some").performClick()
        waitFor("Partially logged, so it's left out")
        look()
        assertEquals(2, targets().size)
        assertTrue(changes().single().data.byItself)
    }

    @Test
    fun askAndOffAreNeverAppliedByThemselves() {
        for (mode in listOf(AutoMode.ASK, AutoMode.OFF)) {
            if (mode == AutoMode.ASK) fillWeeks(mode) else runBlocking { store.edit { setMode(WEEKLY_TARGETS, mode) } }
            look()
            assertEquals(listOf(bulkTargets), targets())
        }
    }

    @Test
    fun looksAgainWhenTheNextWeekBegins() {
        fillWeeks(AutoMode.DO_IT)
        look()
        val alarm = shadowOf(RuntimeEnvironment.getApplication().getSystemService(AlarmManager::class.java)).nextScheduledAlarm!!
        val next = Instant.ofEpochMilli(alarm.triggerAtMs).atZone(ZoneId.systemDefault())
        assertEquals(DayOfWeek.MONDAY to LocalTime.MIDNIGHT, next.dayOfWeek to next.toLocalTime())
        assertTrue(next.toLocalDate() > today && next.toLocalDate() <= today.plusDays(7))
    }

    @Test
    fun noWeeklyUpdateWhenItIsOff() {
        fillWeeks()
        runBlocking { store.edit { setMode(WEEKLY_TARGETS, AutoMode.OFF) } }
        show()
        waitFor("Calories burned")
        compose.onNodeWithText("This week's update").assertDoesNotExist()
        compose.onNodeWithText("Next update").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "+night")
    fun dark() {
        fillWeeks()
        show()
        waitFor("You burn about")
        picture("targets-update-dark")
        tap("Change phase")
        waitFor("Lose a week")
        picture("targets-phase-dark")
    }

    @Test
    fun largeTextStillFits() {
        RuntimeEnvironment.setFontScale(1.5f)
        fillWeeks()
        show()
        waitFor("You burn about")
        picture("targets-update-large-text")
        tap("Change phase")
        waitFor("Lose a week")
        picture("targets-phase-large-text")
        key("Next")
        key("Next")
        waitFor("Protein")
        picture("targets-numbers-large-text")
    }

    @Test
    fun switchingToACutKeepsThePast() {
        fillWeeks()
        show()
        tap("Change phase")
        waitFor("Lose a week")
        picture("targets-phase-light")
        type("1")
        key("Next")
        type("190")
        key("Next")
        waitFor("not below your weight now")
        type("165")
        key("Next")
        waitFor("Protein")
        picture("targets-numbers-light")
        // A double tap must not start it twice or leave the page it returns to.
        val start = compose.onNodeWithContentDescription("Start").fetchSemanticsNode()
        compose.runOnUiThread { repeat(2) { start.config[SemanticsActions.OnClick].action!!() } }
        waitFor("Lose 1 lb a week")
        assertEquals(2, goals().size)
        waitFor("Goal weight 165.0 lb, in about")
        picture("targets-cut")
        assertEquals(bulk, goals().first())
        assertEquals(bulkTargets, targets().first())
        assertEquals(Goal(today, Goal.Phase.CUT, -454, 74_843), goals().last())
        assertEquals(bulk to bulkTargets, runBlocking { store.read { inForce(GOAL, today.minusDays(1))!!.data to inForce(TARGETS, today.minusDays(1))!!.data } })
    }

    @Test
    fun aPhaseCanBePlannedAndDroppedWithoutThePlanner() {
        fillWeeks()
        show(visibility = FeatureVisibility(setOf(SEASON_PART.id)))
        tap("Change phase")
        tap("Start later")
        waitFor("OK")
        tap("OK")
        waitFor("From ")
        key("Next")
        // Above today's weight, which is fine: the bulk comes first.
        type("183")
        key("Next")
        waitFor("Protein")
        key("Plan")
        waitFor("Planned: lose")
        assertEquals(today.plusWeeks(4), goals().last().effectiveFrom)
        assertEquals(today.plusWeeks(4), targets().last().effectiveFrom)
        compose.onNodeWithText("Drop this plan").performScrollTo()
        picture("targets-planned")
        tap("Drop this plan")
        compose.waitUntil(10_000) { goals().size == 1 }
        assertEquals(listOf(bulkTargets), targets())
    }

    /** Two programs, the first one followed. */
    private fun programs() = runBlocking {
        store.edit {
            for (name in listOf("Bulk, 5 days", "Cut, 4 days")) saveProgram(Program(today, "program-${name.take(3).lowercase()}", name, Program.Order.NEXT_IN_LINE, emptyList()), today)
            follow("program-bul", today)
        }
    }

    private fun followed(day: LocalDate) = runBlocking { store.read { activeProgram(day) } }?.data?.name

    @Test
    fun aWholeCycleCanBePlannedChangedAndDropped() {
        fillWeeks()
        programs()
        show()
        tap("Bulk and cut plan")
        // At 200 g a week the goal weight is about 16 weeks away.
        waitFor("185.2 lb by about")
        picture("season-one-block")
        tap("Plan next block")
        waitFor("Plan a block")
        waitFor("You'd weigh about 185.")
        val cutDay = runBlocking { store.read { season(today) } }.nextStart()
        compose.onNodeWithText("Cut, 4 days").performScrollTo().performClick()
        picture("season-plan-block")
        type("1")
        key("Next")
        type("175")
        key("Next")
        waitFor("Protein")
        key("Plan")
        waitFor("Cut from")
        assertEquals(Goal(cutDay, Goal.Phase.CUT, -454, 79_379), goals().last())
        assertEquals("Bulk, 5 days", followed(cutDay.minusDays(1)))
        assertEquals("Cut, 4 days", followed(cutDay))

        tap("Plan next block")
        // The day the goal weight is reached, or a fraction of a day's change past it.
        waitFor("You'd weigh about 17")
        tap("Maintain")
        tap("Next")
        waitFor("Protein")
        key("Plan")
        waitFor("Maintain from")
        picture("season-light")
        compose.onNodeWithText("Maintain from", substring = true).performScrollTo()
        picture("season-light-below")

        val before = goals()
        compose.onAllNodesWithText("Change").onFirst().performScrollTo().performClick()
        waitFor("Change this block")
        compose.onNodeWithText("175").assertExists()
        type("0.5")
        key("Next")
        key("Next")
        waitFor("Protein")
        key("Plan")
        waitFor("Lose 0.5 lb a week")
        waitFor("Too short for your goal weight")
        assertEquals(3, goals().size)
        assertEquals("the others stay as they were", listOf(before[0], before[2]), listOf(goals()[0], goals()[2]))
        assertEquals("the program comes along", "Cut, 4 days", followed(cutDay))
        picture("season-too-short")

        compose.onAllNodesWithText("Drop this plan").onFirst().performScrollTo().performClick()
        compose.waitUntil(10_000) { goals().size == 2 }
        assertEquals("Bulk, 5 days", followed(cutDay))
        assertEquals(bulk, goals().first())
        assertEquals(bulkTargets, targets().first())
    }

    /** A finished cut, a bulk going on, and two planned blocks. */
    private fun fillCycle() {
        fillWeeks()
        programs()
        runBlocking {
            store.edit {
                addVersion(GOAL, Goal(today.minusDays(100), Goal.Phase.CUT, -400, null))
                for (n in 100 downTo 41) {
                    val day = today.minusDays(n.toLong())
                    add(WEIGH_IN, WeighIn(day, day.atTime(7, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime(), 80_000 + (n - 41) * 60L))
                }
                val cut = today.plusWeeks(12)
                startPhase(Goal(cut, Goal.Phase.CUT, -454, null), Targets(cut, nutrientsFor(2_100_000, 170, 60), null, null), today, "program-cut")
                startPhase(Goal(cut.plusWeeks(9), Goal.Phase.MAINTAIN, 0, null), Targets(cut.plusWeeks(9), nutrientsFor(2_600_000, 160, 80), null, null), today)
            }
        }
    }

    @Test
    fun theTimelineShowsThePastAndWhatToExpect() {
        fillCycle()
        show(SeasonHome)
        waitFor("Expected weight")
        picture("season-cycle")
        compose.onNodeWithContentDescription("Chart of your weight trend", substring = true).performTouchInput { click(Offset(width * 0.8f, height / 2f)) }
        waitFor("expected")
        compose.onNodeWithText("Before this").performScrollTo()
        waitFor("Cut, ${today.minusDays(100).text(today)} to ${bulkDay.minusDays(1).text(today)}: −")
        picture("season-cycle-below")
        val page = runBlocking { store.read { seasonPage(today) } }
        val text = askAbout(page, programsShown = true)!!
        for (words in page.season.ahead.flatMap { page.about(it, programsShown = true) } + "Lifting program: Cut, 4 days") {
            assertTrue(words, compose.onAllNodes(hasText(words)).fetchSemanticsNodes().isNotEmpty())
            assertTrue("$words in: $text", words in text)
        }
    }

    @Test
    @Config(qualifiers = "+night")
    fun theTimelineInTheDarkWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        fillCycle()
        show(SeasonHome)
        waitFor("Expected weight")
        picture("season-dark-large-text")
    }

    @Test
    fun theProgramsShowWithoutScrollingWhileCaloriesAreStillTyped() {
        programs()
        runBlocking {
            store.edit {
                addVersion(GOAL, bulk)
                addVersion(TARGETS, bulkTargets)
                add(WEIGH_IN, WeighIn(today, today.atTime(7, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime(), 80_000))
            }
        }
        show(PlanBlock())
        waitFor("Calories you burn a day")
        compose.onNodeWithText("Cut, 4 days").assertIsDisplayed()
        picture("season-plan-block-no-estimate")
    }

    @Test
    fun withWorkoutsHiddenNothingMentionsPrograms() {
        fillCycle()
        show(SeasonHome, visibility = FeatureVisibility(setOf(WORKOUTS_ID)))
        waitFor("Expected weight")
        compose.onNodeWithText("Lifting program", substring = true).assertDoesNotExist()
        tap("Plan next block")
        waitFor("Plan a block")
        compose.onNodeWithText("Lifting program").assertDoesNotExist()
    }

    @Test
    fun weeksWithTooLittleDataAreFlagged() {
        fillWeeks { it in 2..4 }
        show()
        waitFor("There's too little logged to judge your targets")
        waitFor("food on 4 of 7 days, 7 weigh-ins")
        compose.onNodeWithText("Weeks with too little data").performScrollTo()
        picture("targets-too-little-data")
        compose.onNodeWithText("Use from today").assertDoesNotExist()
    }

    @Test
    fun askClaudeSharesTheNumbersOnThePage() {
        fillWeeks()
        show()
        waitFor("You burn about")
        compose.onNodeWithContentDescription("Ask Claude").performClick()
        waitFor("This is everything that gets shared.")
        compose.onNode(isDialog()).saveScreenshot("targets-ask-claude")
        val page = runBlocking { store.read { targetsPage(today) } }
        val text = askAbout(page, today)!!
        compose.onNodeWithText(text).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        val update = (page.check as TargetCheck.Update).new.everyDay
        for (shown in listOf("2,750 kcal", bulkTargets.everyDay.macros(), update.macros(), kcal(update.energyCal!!), "Goal weight 185.2 lb, in about", "You burn about", "Over the last 28 days")) {
            assertTrue(shown, compose.onAllNodes(hasText(shown, substring = true)).fetchSemanticsNodes().isNotEmpty())
            assertTrue("$shown in: $text", shown in text)
        }
        assertTrue("haven't accepted" in text)
        assertEquals("asking changes nothing", listOf(bulkTargets), targets())
    }

    @Test
    fun askClaudeSaysHowOldTheWeightIs() {
        val day = today.minusDays(60)
        runBlocking {
            store.edit {
                addVersion(GOAL, bulk)
                addVersion(TARGETS, bulkTargets)
                add(WEIGH_IN, WeighIn(day, day.atTime(7, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime(), 80_000))
            }
        }
        val text = askAbout(runBlocking { store.read { targetsPage(today) } }, today)!!
        assertTrue(text, "from weigh-ins up to ${day.inFull()}" in text)
    }

    @Test
    fun changingByHandStartsTodayAndNeedsRoomForTheMacros() {
        fillWeeks()
        show()
        waitFor("Change by hand")
        compose.onNodeWithText("Change by hand").performScrollTo().performClick()
        waitFor("Carbs")
        type("1000")
        key("Save")
        waitFor("Protein and fat alone come to 1,360 kcal")
        type("2900")
        key("Save")
        waitFor("Your targets were set this week.")
        assertEquals(listOf(bulkTargets, Targets(today, nutrientsFor(2_900_000, 160, 80), null, null)), targets())
    }

    @Test
    fun separateTrainingAndRestDaysShowAndCanBeUndone() {
        fillWeeks()
        val different = bulkTargets.copy(effectiveFrom = today, trainingDay = nutrientsFor(2_950_000, 165, 80), restDay = nutrientsFor(2_500_000, 160, 80))
        runBlocking { store.edit { addVersion(TARGETS, different) } }
        show()
        waitFor("Rest day targets, until you log a set")
        compose.onNodeWithText("2,500 kcal").assertExists()
        compose.onNodeWithText("Training days: 2,950 kcal", substring = true).assertExists()
        compose.onNode(isRoot()).saveScreenshot("targets-training-and-rest")
        compose.onNodeWithText("Use 2,750 kcal every day").performScrollTo().performClick()
        compose.waitUntil(10_000) { targets().last() == bulkTargets.copy(effectiveFrom = today) }
        // The screen follows a moment after the save.
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Rest day targets", substring = true)).fetchSemanticsNodes().isEmpty() }
        waitFor("2,750 kcal")
    }

    @Test
    fun trainingAndRestDaysCanBeTyped() {
        fillWeeks()
        show()
        waitFor("Set training and rest days")
        compose.onNodeWithText("Set training and rest days").performScrollTo()
        picture("targets-set-days-button")
        tap("Set training and rest days")
        waitFor("Training days a week")
        picture("targets-days-first")
        type("3100")
        // No program and no workouts say how many days a week, so the app asks.
        key("Save")
        waitFor("Type how many days a week you train")
        type("9")
        key("Save")
        waitFor("Type how many days a week you train")
        type("4")
        compose.onAllNodesWithText("Calories")[1].performScrollTo().performClick()
        type("1000")
        key("Save")
        waitFor("On a rest day, protein and fat alone come to 1,360 kcal")
        picture("targets-days-refused")
        assertEquals("nothing is saved yet", listOf(bulkTargets), targets())
        type("2700")
        waitFor("179 kcal more than now")
        compose.onNodeWithText("On a rest day,", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Average day").performScrollTo()
        picture("targets-days-typed")
        key("Save")
        waitFor("Rest day targets, until you log a set")
        val typed = Targets(today, nutrientsFor(2_929_000, 160, 80), nutrientsFor(3_100_000, 160, 80), nutrientsFor(2_700_000, 160, 80))
        assertEquals("the past keeps its targets", listOf(bulkTargets, typed), targets())
        compose.onNodeWithText("Change by hand").performScrollTo()
        picture("targets-days-saved")

        // Coming back shows what was typed, and saving it unchanged adds nothing.
        tap("Change by hand")
        waitFor("Average day")
        compose.onNodeWithText("3100").assertExists()
        compose.onNodeWithText("2700").assertExists()
        compose.onNode(hasText("Training days a week") and hasText("4")).assertExists()
        key("Save")
        waitFor("Rest day targets, until you log a set")
        assertEquals(2, targets().size)
    }

    @Test
    fun aPlannedPhaseKeepsItsOwnTargets() {
        fillWeeks()
        val planned = bulkTargets.copy(effectiveFrom = today.plusDays(20))
        runBlocking { store.edit { addVersion(TARGETS, planned) } }
        show(EditDayTargets)
        waitFor("has its own targets, which stay as they are")
        type("3000")
        compose.onNodeWithText("Training days a week").performScrollTo().performClick()
        type("3")
        key("Save")
        compose.waitUntil(10_000) { targets().size == 3 }
        assertEquals(planned, targets().last())
    }

    @Test
    fun theDaysPageCanBeHidden() {
        fillWeeks()
        runBlocking { store.edit { addVersion(TARGETS, bulkTargets.copy(effectiveFrom = today, trainingDay = nutrientsFor(2_950_000, 165, 80))) } }
        show(visibility = FeatureVisibility(setOf(DAY_TARGETS_PART.id)))
        waitFor("Training days: 2,950 kcal")
        compose.onNodeWithText("Change by hand").performScrollTo().performClick()
        waitFor("These are for an average day.")
    }

    @Test
    @Config(qualifiers = "+night")
    fun trainingAndRestDaysInDark() {
        fillWeeks()
        show(EditDayTargets)
        waitFor("Training days a week")
        picture("targets-days-dark")
    }

    @Test
    fun trainingAndRestDaysInLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        fillWeeks()
        show(EditDayTargets)
        waitFor("Training days a week")
        picture("targets-days-large-text")
    }

    private val nextMonday = today.plusWeeks(1).weekStart(WeekStart.MONDAY)

    private fun shifts() = runBlocking { store.read { all(TARGET_SHIFT) } }.map { it.data }

    private fun LocalDate.chip() = format(DateTimeFormatter.ofPattern("EEE d", Locale.US))

    @Test
    fun aBigDayCanBePlannedChangedAndDropped() {
        fillWeeks()
        show()
        waitFor("Plan a big day")
        compose.onNodeWithText("Plan a big day").performScrollTo().performClick()
        tap("Next week")
        waitFor("Weekly total 19,250 kcal")
        compose.onNodeWithText("3,500 kcal").assertExists()
        compose.onAllNodesWithText("2,600 kcal").assertCountEquals(5)
        picture("big-day-first")
        type("900")
        waitFor("3,650 kcal")
        key("Save")
        waitFor("Change it")
        val saturday = nextMonday.plusDays(5)
        assertEquals((0L..4L).map { TargetShift(nextMonday.plusDays(it), -180_000) } + TargetShift(saturday, 900_000), shifts())
        waitFor("${saturday.chip()}: 3,650 kcal")
        compose.onNodeWithText("Change it").performScrollTo()
        picture("big-day-planned")
        assertTrue("3,650 kcal. Big day: 900 kcal more than usual" in askAbout(runBlocking { store.read { targetsPage(today) } }, today)!!)

        tap("Change it")
        waitFor("Go back to your usual targets")
        compose.onNodeWithText("Go back to your usual targets").performScrollTo()
        picture("big-day-change")
        compose.onNodeWithText("Go back to your usual targets").performClick()
        waitFor("Plan a big day")
        assertEquals(emptyList<TargetShift>(), shifts())
        assertEquals("the targets themselves never changed", listOf(bulkTargets), targets())
    }

    @Test
    fun aBigDaySaysWhatDoesNotFit() {
        fillWeeks()
        show(PlanBigDay(nextMonday.plusDays(1).toString()))
        waitFor("Weekly total 19,250 kcal")
        // Only Monday comes before Tuesday.
        type("2000")
        waitFor("${nextMonday.chip()} would go down to 750 kcal. The app doesn't go below 1,200 kcal.")
        picture("big-day-refused")
        key("Save")
        assertEquals(emptyList<TargetShift>(), shifts())
        key("Delete")
        waitFor("Your week")
        // The first is the chip for the day itself, and the last the line in the week.
        compose.onAllNodesWithText(nextMonday.chip())[1].performScrollTo().performClick()
        waitFor("Pick at least one day to eat less on.")
    }

    @Test
    fun theBigDayPageCanBeHidden() {
        fillWeeks()
        runBlocking { store.edit { set(TARGET_SHIFT, TargetShift(today, 700_000)) } }
        show(visibility = FeatureVisibility(setOf(BIG_DAY_PART.id)))
        waitFor("Big day: 700 kcal more than usual")
        waitFor("3,450 kcal")
        compose.onNodeWithText("Save for a big day").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "+night")
    fun aBigDayInDark() {
        fillWeeks()
        show(PlanBigDay(nextMonday.plusDays(5).toString()))
        waitFor("Weekly total")
        picture("big-day-dark")
        compose.onNodeWithText("Weekly total", substring = true).performScrollTo()
        picture("big-day-dark-week")
    }

    @Test
    fun aBigDayInLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        fillWeeks()
        show(PlanBigDay(nextMonday.plusDays(5).toString()))
        waitFor("Weekly total")
        picture("big-day-large-text")
    }
}
