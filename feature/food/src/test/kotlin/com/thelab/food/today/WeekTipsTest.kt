package com.thelab.food.today

import com.thelab.core.FeatureVisibility
import com.thelab.core.WeekTip
import com.thelab.core.data.AutoMode
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.LOW_DAYS
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeighIn
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.nutrientsFor
import com.thelab.core.data.setMode
import com.thelab.core.data.weekReview
import com.thelab.food.WeekPlan
import com.thelab.food.targets.PlanBigDay
import com.thelab.food.targets.TARGETS_PART
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/** What a made-up week leads to. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class WeekTipsTest {
    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val monday = LocalDate.of(2031, 4, 7)
    private val from = monday.minusDays(7)

    private fun tips(hidden: Set<String> = emptySet()): List<WeekTip> =
        runBlocking { store.read { foodWeekTips(weekReview(monday, 1), monday, FeatureVisibility(hidden)) } }

    /** A target of 2,500 kcal with 160 g protein, and a week with this much on each day. */
    private fun week(phase: Goal.Phase, vararg eaten: Pair<Long, Long>, goalWeightG: Long? = null) = runBlocking {
        store.edit {
            set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY))
            addVersion(GOAL, Goal(from.minusDays(14), phase, if (phase == Goal.Phase.CUT) -400 else 200, goalWeightG))
            addVersion(TARGETS, Targets(from.minusDays(14), nutrientsFor(2_500_000, 160, 80), null, null))
            add(FOOD_ENTRY, food(from.minusDays(3), "Rice bowl", 2_500, 160))
            eaten.forEachIndexed { n, (kcal, protein) ->
                val day = from.plusDays(n.toLong())
                add(WEIGH_IN, WeighIn(day, day.atTime(7, 0).atOffset(ZoneOffset.UTC), 80_000))
                add(FOOD_ENTRY, food(day, "Skyr", 200, 30))
                add(FOOD_ENTRY, food(day, "Rice bowl", kcal - 200, protein - 30))
            }
        }
    }

    private fun food(day: LocalDate, name: String, kcal: Long, protein: Long) =
        FoodEntry(day, day.atTime(12, 0).atOffset(ZoneOffset.UTC), name, null, "made_up", 1.0, "bowl", null, Nutrients(kcal * 1000, protein * 1000, 200_000, 60_000, null))

    @Test
    fun anOrdinaryWeekHasNone() {
        week(Goal.Phase.BULK, *Array(7) { 2_450L to 155L })
        assertEquals(emptyList<String>(), tips().map { it.title })
    }

    @Test
    fun tooLittleProteinNamesFoodsThatHelp() {
        week(Goal.Phase.BULK, *Array(7) { 2_450L to 120L })
        val tip = tips().single()
        assertEquals("Eat about 40 g more protein a day", tip.title)
        assertEquals("You averaged 120 of 160 g. Of what you often eat, Skyr has the most protein for the calories.", tip.why)
        assertEquals(emptyList<WeekTip>(), tips(hidden = setOf(TARGETS_PART.id)))
    }

    @Test
    fun aBulkThatEatsTooLittleIsToldHowMuch() {
        week(Goal.Phase.BULK, *Array(7) { 2_100L to 158L })
        val tip = tips().single()
        assertEquals("Eat about 400 kcal more a day" to WeekPlan, tip.title to tip.open)
    }

    @Test
    fun oneBigDayInACutIsWorthSavingFor() {
        week(Goal.Phase.CUT, 2_600L to 160L, 2_600L to 160L, 2_600L to 160L, 2_600L to 160L, 2_600L to 160L, 4_300L to 160L, 2_600L to 160L)
        val tip = tips().single()
        assertEquals("Save up for Saturday" to PlanBigDay("2031-04-12"), tip.title to tip.open)
        assertTrue(tip.why, tip.why.startsWith("Saturday was 1,800 kcal over its target"))
    }

    @Test
    fun aCutThatEatsTooMuchEveryDayGetsAPlan() {
        week(Goal.Phase.CUT, *Array(7) { 2_800L to 160L })
        assertEquals(listOf("Eat about 300 kcal less a day"), tips().map { it.title })
    }

    @Test
    fun averagesWaitUntilLowDaysAreAnswered() {
        week(Goal.Phase.BULK, *Array(6) { 2_450L to 120L }, 600L to 40L)
        assertEquals(emptyList<String>(), tips().map { it.title })
        runBlocking { store.edit { setMode(LOW_DAYS, AutoMode.OFF) } }
        assertEquals(1, tips().count { it.id == "food.protein" })
    }

    @Test
    fun aWeekWithFewLoggedDaysSaysWhatTheAppNeeds() {
        week(Goal.Phase.BULK, *Array(3) { 2_450L to 100L })
        assertEquals(listOf("Log all your food on at least 5 days"), tips().map { it.title })
    }

    @Test
    fun aReachedGoalWeightAsksForWhatIsNext() {
        week(Goal.Phase.BULK, *Array(7) { 2_450L to 155L }, goalWeightG = 79_500)
        assertEquals(listOf("Choose your next phase"), tips().map { it.title })
        runBlocking { store.edit { addVersion(GOAL, Goal(monday.plusDays(10), Goal.Phase.CUT, -400, null)) } }
        assertEquals("one is planned already", emptyList<WeekTip>(), tips())
    }
}
