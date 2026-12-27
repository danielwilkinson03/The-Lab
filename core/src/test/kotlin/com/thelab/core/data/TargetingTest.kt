package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class TargetingTest {
    private val store = LabStore(app)
    private val bulk = Goal(day("2031-03-02"), Goal.Phase.BULK, 225, null)
    private val old = Targets(day("2031-03-02"), nutrientsFor(2_750_000, 160, 80), null, null)

    /** A Sunday. */
    private val today = day("2031-03-30")

    private fun <T> read(block: Reader.() -> T): T = runBlocking { store.read(block) }

    /** Four weeks of eating 2,900 kcal and gaining nothing, so 2,900 kcal burned. */
    private fun fourSteadyWeeks(foodUntil: LocalDate = today) = runBlocking {
        store.edit {
            addVersion(GOAL, bulk)
            addVersion(TARGETS, old)
            for (day in day("2031-03-02").daysThrough(day("2031-03-29"))) {
                val at = day.atTime(7, 0).atOffset(ZoneOffset.UTC)
                add(WEIGH_IN, WeighIn(day, at, 80_000))
                if (day < foodUntil) add(FOOD_ENTRY, oats("$day", at).copy(energyCal = 2_900_000))
            }
        }
    }

    @Test
    fun paceBecomesCalories() {
        // 0.25 kg a week is 1,925 kcal, or 275 a day.
        assertEquals(2_980_000, energyFor(2_705_000, 250))
        assertEquals(2_160_000, energyFor(2_705_000, -500))
        assertEquals(200L, usualPace(Goal.Phase.BULK, 80_000))
        assertEquals(-400L, usualPace(Goal.Phase.CUT, 80_000))
    }

    @Test
    fun carbsFillTheCaloriesThatAreLeft() {
        assertEquals(Nutrients(2_980_000, 160_000, 405_000, 80_000, null), nutrientsFor(2_980_000, 160, 80))
        assertEquals(0L, nutrientsFor(1_200_000, 200, 80).carbsMg)
        assertEquals(160L to 80L, usualProteinAndFat(2_980_000, 80_000))
        for (weight in listOf(null, 40_000L, 80_000L, 200_000L)) {
            val (protein, fat) = usualProteinAndFat(LEAST_CAL, weight)
            assertTrue(proteinAndFatCal(protein, fat) < LEAST_CAL)
        }
    }

    @Test
    fun anUpdateMovesCarbsThenFatAndNeverProtein() {
        val targets = Targets(bulk.effectiveFrom, nutrientsFor(1_800_000, 160, 70, 30_000), nutrientsFor(2_000_000, 160, 70), null)
        assertEquals(nutrientsFor(1_900_000, 160, 70, 30_000), targets.movedTo(1_900_000, today).everyDay)
        assertEquals(nutrientsFor(2_100_000, 160, 70), targets.movedTo(1_900_000, today).trainingDay)
        val low = targets.movedTo(1_300_000, today).everyDay
        assertEquals(Nutrients(1_300_000, 160_000, 50_000, 51_000, 30_000), low)
        val noRoom = Targets(today, nutrientsFor(1_800_000, 200, 60), null, null).movedTo(LEAST_CAL, today).everyDay
        assertEquals(Nutrients(LEAST_CAL, 200_000, 10_000, 40_000, null), noRoom)
        val allProtein = Targets(today, nutrientsFor(1_800_000, 300, 60), null, null).movedTo(LEAST_CAL, today).everyDay
        assertEquals(Nutrients(LEAST_CAL, 210_000, 0, 40_000, null), allProtein)
        assertNull(targets.movedTo(1_900_000, today).restDay)
        val onlyCalories = Targets(today, Nutrients.UNKNOWN.copy(energyCal = 2_000_000), null, null)
        assertEquals(Nutrients.UNKNOWN.copy(energyCal = 2_200_000), onlyCalories.movedTo(2_200_000, today).everyDay)
    }

    @Test
    fun suggestsAnUpdateOnceAWeekAndSavesNothing() {
        fourSteadyWeeks()
        val before = read { rev }
        val update = read { checkTargets(today, WeekStart.SUNDAY) } as TargetCheck.Update
        assertEquals(2_900_000L, update.burned.perDayCal)
        assertEquals(3_150_000L, update.new.everyDay.energyCal)
        assertEquals(160_000L, update.new.everyDay.proteinMg)
        assertEquals(old, update.old)
        assertEquals(before, read { rev })

        runBlocking { store.edit { addVersion(TARGETS, update.new) } }
        assertEquals(TargetCheck.Later(day("2031-04-06")), read { checkTargets(today.plusDays(3), WeekStart.SUNDAY) })
        assertEquals("last week keeps its targets", old, read { inForce(TARGETS, today.minusDays(1)) }!!.data)
    }

    @Test
    fun saysWhenThereIsTooLittleDataOrNothingToChange() {
        assertEquals(TargetCheck.NotSetUp, read { checkTargets(today, WeekStart.SUNDAY) })
        fourSteadyWeeks(foodUntil = day("2031-03-26"))
        val tooLittle = read { checkTargets(today, WeekStart.SUNDAY) } as TargetCheck.TooLittleData
        assertEquals(listOf(false, true, true, true), tooLittle.weeks.map { it.isEnough })
        runBlocking {
            store.edit {
                for (day in day("2031-03-26").daysThrough(day("2031-03-29"))) add(FOOD_ENTRY, oats("$day").copy(energyCal = 2_900_000))
                addVersion(TARGETS, old.copy(everyDay = nutrientsFor(3_120_000, 160, 80)))
            }
        }
        assertTrue(read { checkTargets(today, WeekStart.SUNDAY) } is TargetCheck.OnTrack)
    }

    @Test
    fun neverSuggestsTooLittleFood() {
        fourSteadyWeeks()
        runBlocking { store.edit { addVersion(GOAL, Goal(day("2031-03-02"), Goal.Phase.CUT, -2000, null)) } }
        val update = read { checkTargets(today, WeekStart.SUNDAY) } as TargetCheck.Update
        assertTrue(update.atLeast)
        assertEquals(LEAST_CAL, update.new.everyDay.energyCal)
    }

    private fun check(day: LocalDate) = read { checkTargets(day, WeekStart.SUNDAY) }

    private fun apply(update: TargetCheck.Update, day: LocalDate) = runBlocking {
        store.edit { doItself(WEEKLY_TARGETS, "New", "Because", day.atTime(6, 0).atOffset(ZoneOffset.UTC)) { addVersion(TARGETS, update.new) } }
    }

    @Test
    fun appliesByItselfUnlessTheOwnerWantsToBeAsked() {
        fourSteadyWeeks()
        val update = check(today) as TargetCheck.Update
        assertNull(update.waits)
        runBlocking { store.edit { setMode(WEEKLY_TARGETS, AutoMode.ASK) } }
        assertEquals(update.copy(waits = TargetCheck.Waits.CHOSEN), check(today))
        assertFalse(apply(update, today))
        runBlocking { store.edit { setMode(WEEKLY_TARGETS, AutoMode.OFF) } }
        assertEquals(TargetCheck.Off, check(today))
        assertEquals(listOf(old), read { all(TARGETS) }.map { it.data })
    }

    @Test
    fun aBigChangeNeedsAYes() {
        fourSteadyWeeks()
        for ((kcal, waits) in listOf(3_650L to null, 3_660L to TargetCheck.Waits.BIG, 2_650L to null, 2_640L to TargetCheck.Waits.BIG)) {
            runBlocking { store.edit { addVersion(TARGETS, old.copy(everyDay = nutrientsFor(kcal * 1000, 160, 80))) } }
            assertEquals("$kcal to 3150", waits, (check(today) as TargetCheck.Update).waits)
        }
    }

    @Test
    fun waitsThreeDaysToHearAboutALowDay() {
        fourSteadyWeeks()
        val friday = day("2031-03-28")
        runBlocking {
            store.edit {
                all(FOOD_ENTRY).filter { it.data.day == friday }.forEach { delete(FOOD_ENTRY, it.id) }
                add(FOOD_ENTRY, oats("$friday").copy(energyCal = 600_000))
            }
        }
        val asked = check(today) as TargetCheck.Update
        assertEquals(TargetCheck.Waits.LOW_DAYS, asked.waits)
        assertEquals(TargetCheck.Waits.LOW_DAYS, (check(today.plusDays(2)) as TargetCheck.Update).waits)
        assertNull("then it goes on by itself", (check(today.plusDays(3)) as TargetCheck.Update).waits)

        runBlocking { store.edit { set(NUTRITION_DAY, NutritionDay(friday, NutritionDay.Status.COMPLETE)) } }
        assertEquals("it was all", asked.copy(waits = null), check(today))
        runBlocking { store.edit { set(NUTRITION_DAY, NutritionDay(friday, NutritionDay.Status.PARTIAL)) } }
        val without = check(today) as TargetCheck.Update
        assertNull(without.waits)
        assertEquals("the day doesn't count", 2_900_000L, without.burned.perDayCal)
        assertTrue(asked.burned.perDayCal < without.burned.perDayCal)

        runBlocking { store.edit { clear(NUTRITION_DAY, friday); setMode(LOW_DAYS, AutoMode.OFF) } }
        assertNull("turned off, nothing waits", (check(today) as TargetCheck.Update).waits)
    }

    @Test
    fun whatTheOwnerUndidIsNotDoneAgainWithoutAYes() {
        fourSteadyWeeks()
        val saturday = today.plusDays(6)
        assertTrue(apply(check(today) as TargetCheck.Update, today))
        val done = read { updatedByItself(saturday, WeekStart.SUNDAY) }!!
        assertTrue(runBlocking { store.edit { undoAutomatic(done.id, saturday.atTime(20, 0).atOffset(ZoneOffset.UTC)) } })
        assertNull(read { updatedByItself(saturday, WeekStart.SUNDAY) })
        assertEquals(TargetCheck.Later(today.plusWeeks(1)), check(saturday))
        // The next morning is a new week.
        runBlocking {
            store.edit {
                for (day in today.daysThrough(saturday)) {
                    add(WEIGH_IN, WeighIn(day, day.atTime(7, 0).atOffset(ZoneOffset.UTC), 80_000))
                    add(FOOD_ENTRY, oats("$day").copy(energyCal = 2_900_000))
                }
            }
        }
        val again = check(today.plusWeeks(1)) as TargetCheck.Update
        assertEquals(TargetCheck.Waits.UNDONE, again.waits)
        // Other targets are a fresh start.
        runBlocking { store.edit { addVersion(TARGETS, old.copy(effectiveFrom = saturday, everyDay = nutrientsFor(2_800_000, 160, 80))) } }
        assertNull((check(today.plusWeeks(1)) as TargetCheck.Update).waits)
    }

    @Test
    fun targetsThatFitOnTheFirstDayOfTheWeekStayAllWeek() {
        fourSteadyWeeks()
        runBlocking { store.edit { addVersion(TARGETS, old.copy(everyDay = nutrientsFor(3_120_000, 160, 80))) } }
        assertTrue(check(today) is TargetCheck.OnTrack)
        val wednesday = today.plusDays(3)
        runBlocking {
            store.edit {
                // Much more food at the same weight, so more is burned.
                for (day in today.daysThrough(wednesday.minusDays(1))) {
                    add(WEIGH_IN, WeighIn(day, day.atTime(7, 0).atOffset(ZoneOffset.UTC), 80_000))
                    add(FOOD_ENTRY, oats("$day").copy(energyCal = 5_000_000))
                }
            }
        }
        assertTrue(check(wednesday) is TargetCheck.OnTrack)
        runBlocking { store.edit { setMode(WEEKLY_TARGETS, AutoMode.ASK) } }
        assertTrue("asking goes by today", check(wednesday) is TargetCheck.Update)
    }

    @Test
    fun switchingPhaseKeepsPastGoalsAndTargets() = runBlocking {
        fourSteadyWeeks()
        val before = store.read { all(GOAL) + all(TARGETS) }
        val cut = Goal(today, Goal.Phase.CUT, -400, 76_000)
        store.edit { startPhase(cut, Targets(today, nutrientsFor(2_460_000, 160, 70), null, null), today) }
        assertTrue(store.read { all(GOAL) + all(TARGETS) }.containsAll(before))
        for (past in day("2031-03-02").daysThrough(today.minusDays(1))) {
            assertEquals(bulk to old, store.read { inForce(GOAL, past)!!.data to inForce(TARGETS, past)!!.data })
        }
        assertEquals(cut, store.read { inForce(GOAL, today) }!!.data)
    }

    @Test
    fun aPlannedPhaseTakesOverOnItsDayAndCanBeReplacedOrDropped() = runBlocking {
        fourSteadyWeeks()
        val later = today.plusDays(30)
        fun cut(pace: Long) = Goal(later, Goal.Phase.CUT, pace, null)
        val targets = Targets(later, nutrientsFor(2_460_000, 160, 70), null, null)
        store.edit { startPhase(cut(-400), targets, today) }
        store.edit { startPhase(cut(-300), targets, today) }
        assertEquals(listOf(bulk, cut(-300)), store.read { all(GOAL) }.map { it.data })
        assertEquals(bulk, store.read { inForce(GOAL, later.minusDays(1)) }!!.data)
        assertEquals(targets, store.read { inForce(TARGETS, later) }!!.data)
        store.edit { cancelPhase(later, today) }
        assertEquals(listOf(bulk) to listOf(old), store.read { all(GOAL).map { it.data } to all(TARGETS).map { it.data } })
        assertTrue(runCatching { store.edit { cancelPhase(bulk.effectiveFrom, today) } }.isFailure)
    }

    @Test
    fun knowsHowFarTheGoalWeightIs() {
        val goal = bulk.copy(weeklyChangeG = 250, goalWeightG = 82_000)
        assertEquals(8L, goal.weeksLeft(80_000))
        assertEquals(9L, goal.weeksLeft(79_900))
        assertFalse(goal.isReached(81_900))
        assertTrue(goal.isReached(82_000))
        assertNull(goal.weeksLeft(82_000))
        val cut = Goal(today, Goal.Phase.CUT, -400, 76_000)
        assertEquals(10L, cut.weeksLeft(80_000))
        assertEquals(11L, cut.weeksLeft(80_100))
        assertNull(cut.weeksLeft(75_000))
    }
}
