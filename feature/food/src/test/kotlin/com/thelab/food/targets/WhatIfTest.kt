package com.thelab.food.targets

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.Editor
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.TARGETS
import com.thelab.core.data.TargetCheck
import com.thelab.core.data.Targets
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeighIn
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.checkTargets
import com.thelab.core.data.nutrientsFor
import com.thelab.core.data.startPhase
import com.thelab.core.data.weekStart
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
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
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sin

/** Trying other calories, on made-up food and weights. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class WhatIfTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.now()
    private var left = false

    /** Steady weeks before today at 80 kg. With [phase] and 2,750 kcal, its targets assume that 2,530 kcal are burned. */
    private fun start(
        phase: Goal.Phase = Goal.Phase.BULK,
        pace: Long = 200,
        goalWeightG: Long? = 82_000,
        targets: Targets = Targets(today, nutrientsFor(2_750_000, 160, 80), null, null),
        weighed: Boolean = true,
    ) = runBlocking {
        store.edit {
            set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY))
            val day = today.minusDays(40)
            addVersion(GOAL, Goal(day, phase, pace, goalWeightG))
            addVersion(TARGETS, targets.copy(effectiveFrom = day))
            if (weighed) for (n in 20L downTo 0) weigh(today.minusDays(n), 80_000)
        }
    }

    private fun Editor.weigh(day: LocalDate, grams: Long) = add(WEIGH_IN, WeighIn(day, day.atTime(0, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime(), grams))

    /** Five weeks of food and weigh-ins, enough to learn what is burned. */
    private fun fillWeeks() = runBlocking {
        store.edit {
            set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.MONDAY))
            val day = today.minusDays(40)
            addVersion(GOAL, Goal(day, Goal.Phase.BULK, 200, 84_000))
            addVersion(TARGETS, Targets(day, nutrientsFor(2_830_000, 160, 80), null, null))
            for (n in 35L downTo 1) {
                val on = today.minusDays(n)
                weigh(on, 80_000 + (35 - n) * 22L + (500 * sin(n * 2.3)).toLong())
                val at = on.atTime(7, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime()
                add(FOOD_ENTRY, FoodEntry(on, at, "Everything", null, "quick_add", null, null, null, Nutrients.UNKNOWN.copy(energyCal = 2_850_000 + (n % 5 - 2) * 120_000L)))
            }
        }
    }

    private fun page() = runBlocking { store.read { whatIfPage(today) } }!!

    private fun goals() = runBlocking { store.read { all(GOAL) } }.map { it.data }

    private fun targets() = runBlocking { store.read { all(TARGETS) } }.map { it.data }

    private fun show() = compose.setContent {
        LabTheme {
            LabHued(LabHue.GREEN) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    WhatIfScreen(object : Navigator {
                        override fun open(screen: NavKey) = Unit
                        override fun back() {
                            left = true
                        }
                    })
                }
            }
        }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    /** Like a finger on the slider, in steps of 50 kcal. */
    private fun slideTo(kcal: Int) {
        compose.onNodeWithContentDescription("Calories a day").performSemanticsAction(SemanticsActions.SetProgress) { it(kcal / 50f) }
        waitFor("%,d kcal".format(kcal))
    }

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    @Test
    fun eatingMoreMovesTheDayOfTheGoal() {
        start()
        val page = page()
        assertEquals("what the targets assume", 2_530_000L, page.burnedCal)
        // 2 kg at 200 g a week is 70 days.
        val now = page.trying(2_750_000)
        assertEquals(today.plusDays(70), now.season.current!!.reachesGoalOn)
        assertEquals("These are your calories now.", page.comparison(now))
        // 220 kcal more is twice the pace.
        val more = page.trying(2_970_000)
        assertEquals(Goal(today, Goal.Phase.BULK, 400, 82_000), more.goal)
        assertEquals(today.plusDays(35), more.season.current!!.reachesGoalOn)
        assertEquals("5 weeks sooner than with your 2,750 kcal now.", page.comparison(more))
        assertEquals("82.0 kg by about ${today.plusDays(35).text(today)}", page.outcome(more))
        assertEquals("5 weeks later than with your 2,970 kcal now.", page.copy(targets = page.targets.copy(everyDay = nutrientsFor(2_970_000, 160, 80))).run { comparison(trying(2_750_000)) })
        assertEquals("the block goes on, and doesn't start over", today.minusDays(40), more.season.current!!.from)
    }

    @Test
    fun eatingLessHoldsAndThenLosesAndDropsTheGoalWeight() {
        start()
        val page = page()
        // 20 kcal under what is burned is as close as the slider gets.
        val hold = page.trying(2_550_000)
        assertEquals(Goal(today, Goal.Phase.MAINTAIN, 0, null), hold.goal)
        assertEquals("You'd stay at about 80.0 kg", page.outcome(hold))
        assertEquals("Hold my weight at 2,550 kcal", page.useText(hold))
        val cut = page.trying(2_200_000)
        assertEquals(Goal(today, Goal.Phase.CUT, -300, null), cut.goal)
        assertEquals("Away from your goal of 82.0 kg", page.outcome(cut))
        assertEquals("Start a cut at 2,200 kcal", page.useText(cut))
        assertTrue(page.effect(cut), "Your goal weight of 82.0 kg would be dropped." in page.effect(cut))
        assertEquals("With your 2,750 kcal now: 82.0 kg by about ${today.plusDays(70).text(today)}.", page.comparison(cut))
        assertEquals(1_530_000L..3_280_000L, page.range)
    }

    @Test
    fun neverTriesLessThanTheAppSuggests() {
        start(Goal.Phase.CUT, -400, 78_000, Targets(today, nutrientsFor(1_500_000, 120, 40), null, null))
        assertEquals(1_940_000L, page().burnedCal)
        assertEquals(1_200_000L..2_690_000L, page().range)
    }

    @Test
    fun aPlannedBlockComesFirst() {
        start()
        runBlocking { store.edit { startPhase(Goal(today.plusDays(28), Goal.Phase.CUT, -400, null), Targets(today.plusDays(28), nutrientsFor(2_100_000, 160, 80), null, null), today) } }
        val page = page()
        val now = page.trying(2_750_000)
        assertEquals("Your cut on ${today.plusDays(28).text(today)} comes before 82.0 kg", page.outcome(now))
        assertEquals("28 days up and 28 days down", 80_000 + 800 - 1600L, now.season.expectedOn(today.plusDays(56)))
        assertEquals(80_800L, now.season.planned.single().startWeightG)
    }

    @Test
    fun withoutAGoalWeightItSaysWhereItLeads() {
        start(goalWeightG = null)
        val page = page()
        assertEquals("About 85.2 kg by ${today.plusWeeks(26).text(today)}", page.outcome(page.trying(2_750_000)))
        assertEquals("With your 2,750 kcal now: about 85.2 kg by ${today.plusWeeks(26).text(today)}.", page.comparison(page.trying(2_970_000)))
        assertEquals("0.5% of the weight is still advised", "Gain 0.4 kg a week.", page.paceLine(page.trying(2_970_000)))
        assertEquals("Gain 0.43 kg a week. That's fast, and adds more fat.", page.paceLine(page.trying(3_000_000)))
    }

    @Test
    fun withoutAPhaseThereIsNothingToTry() {
        assertNull(runBlocking { store.read { whatIfPage(today) } })
        show()
        waitFor("Choose a phase on the Targets page first")
        compose.onAllNodesWithText("from today", substring = true).assertCountEquals(0)
    }

    @Test
    fun withoutAWeightItStillSaysThePace() {
        start(weighed = false)
        show()
        waitFor("Log your weight in the Weight tab")
        compose.onAllNodesWithText("Gain 0.2 kg a week.").assertCountEquals(1)
    }

    @Test
    fun slidingSavesNothingAndUsingItKeepsThePast() {
        start()
        val before = goals() to targets()
        show()
        waitFor("These are your calories now.")
        compose.onNodeWithText("Use 2,750 kcal from today").assertIsNotEnabled()
        slideTo(3_000)
        compose.onNodeWithContentDescription("50 kcal less").performClick()
        waitFor("Use 2,950 kcal from today")
        assertEquals(before, goals() to targets())
        compose.onNodeWithText("Use 2,950 kcal from today").assertIsEnabled().performClick()
        compose.waitUntil(10_000) { left }
        assertEquals(before.first + Goal(today, Goal.Phase.BULK, 382, 82_000), goals())
        assertEquals("protein and fat stay", before.second + Targets(today, nutrientsFor(2_950_000, 160, 80), null, null), targets())
    }

    @Test
    fun trainingAndRestDaysMoveAlong() {
        start(targets = Targets(today, nutrientsFor(2_750_000, 160, 80), nutrientsFor(2_900_000, 160, 80), nutrientsFor(2_550_000, 160, 80)))
        val page = page()
        runBlocking { store.edit { use(page.trying(2_850_000), page, today) } }
        assertEquals(listOf(2_850_000L, 3_000_000L, 2_650_000L), targets().last().run { listOf(everyDay, trainingDay!!, restDay!!) }.map { it.energyCal })
    }

    @Test
    fun aChangeMadeMeanwhileWins() {
        start()
        val page = page()
        runBlocking { store.edit { addVersion(TARGETS, Targets(today, nutrientsFor(2_600_000, 160, 80), null, null)) } }
        val before = goals() to targets()
        runBlocking { store.edit { use(page.trying(2_950_000), page, today) } }
        assertEquals(before, goals() to targets())
    }

    @Test
    fun theWeeklyUpdateKeepsWhatWasChosen() {
        fillWeeks()
        val page = page()
        assertTrue(page.learned)
        // Chosen in an earlier week, so that the update looks at it now.
        val day = today.weekStart(WeekStart.MONDAY).minusDays(1)
        val trial = page.trying(3_100_000)
        runBlocking { store.edit { startPhase(trial.goal.copy(effectiveFrom = day), page.targets.copy(effectiveFrom = day, everyDay = nutrientsFor(3_100_000, 160, 80)), day) } }
        val check = runBlocking { store.read { checkTargets(today, WeekStart.MONDAY) } }
        assertTrue("$check", check is TargetCheck.OnTrack)
    }

    @Test
    @Config(qualifiers = "+night")
    fun pictures() {
        fillWeeks()
        show()
        waitFor("These are your calories now.")
        picture("what-if-now")
        slideTo(3_000)
        picture("what-if-more")
        slideTo(2_100)
        compose.onNodeWithText("Start a cut at 2,100 kcal").assertIsDisplayed()
        picture("what-if-less")
        compose.onNodeWithText("If you use it").performScrollTo()
        picture("what-if-effect")
    }

    @Test
    fun light() {
        fillWeeks()
        show()
        waitFor("These are your calories now.")
        slideTo(3_050)
        picture("what-if-light")
    }

    @Test
    @Config(qualifiers = "+night", fontScale = 1.5f)
    fun largeText() {
        fillWeeks()
        show()
        waitFor("These are your calories now.")
        slideTo(3_050)
        picture("what-if-large-text")
    }
}
