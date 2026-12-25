package com.thelab.core.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.DayOfWeek
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class HabitsTest {
    private val store = LabStore(app)
    private val today = day("2031-04-05") // A Saturday.
    private val everyDay = DayOfWeek.entries.toList()
    private val id = "habit-0001"

    init {
        edit { set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY)) }
    }

    private fun <T> edit(block: Editor.() -> T) = runBlocking { store.edit(block) }

    private fun habit(from: LocalDate, weekdays: List<DayOfWeek>? = everyDay, times: Int? = null, auto: AutoTick? = null, paused: Boolean = false) =
        Habit(from, id, "Example", weekdays, times, auto, paused)

    private fun check(vararg days: LocalDate) = edit { days.forEach { setHabitDone(id, it, true) } }

    private fun now(on: LocalDate = today) = runBlocking {
        store.read {
            val one = habit(id, on)!!
            assertEquals("the list and the habit's own page agree", habits(on).single().strength, one.strength)
            one
        }
    }

    private fun eat(on: LocalDate, proteinMg: Long?, energyCal: Long? = 2_000_000) = edit {
        add(FOOD_ENTRY, FoodEntry(on, on.atTime(12, 0).atOffset(AT.offset), "Example", null, "quick_add", null, null, null, Nutrients.UNKNOWN.copy(energyCal = energyCal, proteinMg = proteinMg)))
    }

    private fun targets(from: LocalDate, proteinG: Long) =
        edit { addVersion(TARGETS, Targets(from, Nutrients.UNKNOWN.copy(energyCal = 2_000_000, proteinMg = proteinG * 1000), null, null)) }

    private fun workout(on: LocalDate, ended: Boolean = true, done: Boolean = true) = edit {
        val at = on.atTime(18, 0).atOffset(AT.offset)
        val press = Exercise("Example press", Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
        val set = WorkoutSet("set-0001", SetType.WORKING, null, at.takeIf { done }, 80_000, 8, null, null, null)
        add(WORKOUT, Workout(on, at, at.plusHours(1).takeIf { ended }, "Example", null, null, null, null, listOf(WorkoutExercise("exercise-1", null, "example-press", press, null, null, null, listOf(set)))))
    }

    private val water = habit(today.minusDays(10)).copy(goal = HabitGoal(8, "glasses"))

    @Test
    fun aDayWithAGoalIsDoneOnceEnoughIsCounted() {
        edit { saveHabit(water) }
        repeat(7) { edit { addToHabit(id, today, 1) } }
        assertEquals(7, now().amountOn(today))
        assertFalse(now().isDoneToday)
        assertEquals("a part of it doesn't count as done", 0, now().strength)
        edit { addToHabit(id, today, 1) }
        assertTrue(now().isDoneToday)
        assertTrue(now().strength > 0)
        edit { addToHabit(id, today, 1) }
        assertEquals("more is fine", 9, now().amountOn(today))
        edit { addToHabit(id, today, -2) }
        assertFalse(now().isDoneToday)
        edit { addToHabit(id, today, -20) }
        assertEquals("never below nothing", 0, now().amountOn(today))
        assertTrue("and nothing leaves no record", runBlocking { store.read { all(HABIT_COUNT) } }.isEmpty())
        edit { setHabitAmount(id, today.minusDays(3), 8); setHabitAmount(id, today.minusDays(2), 3) }
        assertEquals(setOf(today.minusDays(3)), now().done)
        assertTrue("a part is still a miss", today.minusDays(2) in now().missed)
    }

    @Test
    fun tapsThatComeAtTheSameTimeAllCount() {
        edit { saveHabit(water) }
        runBlocking { List(20) { async { store.edit { addToHabit(id, today, 1) } } }.awaitAll() }
        assertEquals(20, now().amountOn(today))
    }

    /** Old ticks keep their meaning, whichever way a habit is changed. */
    @Test
    fun changingWhatMakesADayDoneLeavesPastDaysAlone() {
        edit { saveHabit(habit(today.minusDays(10))) }
        check(today.minusDays(9), today.minusDays(8))
        edit { saveHabit(water.copy(effectiveFrom = today.minusDays(6))) }
        assertEquals(setOf(today.minusDays(9), today.minusDays(8)), now().done)
        assertNull(now().goalOn(today.minusDays(8)))
        edit { setHabitAmount(id, today.minusDays(5), 8) }
        edit { saveHabit(water.copy(effectiveFrom = today.minusDays(3), goal = HabitGoal(12, "glasses"))) }
        assertTrue("8 was enough that day", today.minusDays(5) in now().done)
        edit { setHabitAmount(id, today, 12) }
        edit { saveHabit(habit(today)) }
        assertTrue("dropping the goal doesn't undo today", now().isDoneToday)
        edit { setHabitDone(id, today, false) }
        assertFalse("but the owner can", now().isDoneToday)
        assertEquals(setOf(today.minusDays(9), today.minusDays(8), today.minusDays(5)), now().done)
    }

    @Test
    fun aTickFromBeforeTheGoalCanStillBeTakenAwayToday() {
        edit { saveHabit(habit(today)); setHabitDone(id, today, true); saveHabit(water.copy(effectiveFrom = today)) }
        assertTrue(now().isDoneToday)
        edit { addToHabit(id, today, -1) }
        assertFalse(now().isDoneToday)
    }

    @Test
    fun aWeekKnowsWhatWasCounted() {
        edit { saveHabit(water.copy(effectiveFrom = day("2031-04-01"))) }
        edit { setHabitAmount(id, day("2031-04-02"), 8); setHabitAmount(id, today, 5) }
        val week = runBlocking { store.read { habitWeeks(today, 1, today) } }.single().weeks.single()
        assertEquals("Monday was before it was made", listOf(null, 0, 8, 0, 0, 5), week.amounts)
        assertEquals(13, week.counted)
        assertEquals(1, week.done)
    }

    @Test
    fun oneMissedDayLowersTheScoreWithoutResettingIt() {
        val start = today.minusDays(60)
        edit { saveHabit(habit(start)) }
        check(*start.daysThrough(today.minusDays(2)).toTypedArray())
        val before = now(today.minusDays(1)).strength
        val after = now(today).strength
        assertEquals(96, before)
        assertEquals("yesterday was missed", 91, after)
        check(today, today.plusDays(1))
        assertEquals("and doing it again makes up for it", 92, now(today.plusDays(1)).strength)
        assertEquals(setOf(today.minusDays(1)), now().missed)
    }

    @Test
    fun todayOnlyCountsOnceItIsDone() {
        edit { saveHabit(habit(today.minusDays(3))) }
        check(today.minusDays(3), today.minusDays(2), today.minusDays(1))
        val evening = now(today.minusDays(1)).strength
        assertEquals(evening, now().strength)
        assertTrue(now().missed.isEmpty())
        assertTrue(now().isForToday)
        check(today)
        assertTrue(now().strength > evening)
        edit { setHabitDone(id, today, false) }
        assertEquals("a tick by mistake leaves no trace", evening, now().strength)
    }

    @Test
    fun daysWithoutAPlanCostNothingAndExtraOnesHelp() {
        val weekdays = listOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)
        edit { saveHabit(habit(day("2031-03-03"), weekdays)) }
        check(day("2031-03-31"), day("2031-04-03"))
        val thursday = now(day("2031-04-03"))
        assertTrue(thursday.isForToday)
        assertEquals("nothing is planned on Friday and Saturday", thursday.strength, now().strength)
        assertFalse(now().isForToday)
        assertEquals((3..27).map { day("2031-03-01").withDayOfMonth(it) }.filter { it.dayOfWeek in weekdays }.toSet(), now().missed)
        check(today)
        assertTrue(now().strength > thursday.strength)
        assertTrue("it stays on the list once ticked", now().isForToday)
    }

    @Test
    fun timesAWeekCanBeAnyDaysAndIsOnlyShortWhenTheWeekIsOver() {
        val monday = day("2031-03-24")
        edit { saveHabit(habit(monday, weekdays = null, times = 3)) }
        check(monday, monday.plusDays(1), monday.plusDays(2))
        val done = now(monday.plusDays(2))
        assertFalse("three of three, so tomorrow has nothing left", now(monday.plusDays(3)).isForToday)
        assertEquals("a full week costs nothing", done.strength, now(monday.plusDays(7)).strength)
        assertEquals(0, now(monday.plusDays(7)).doneThisWeek)

        check(day("2031-04-04"))
        val saturday = now()
        assertEquals(1, saturday.doneThisWeek)
        assertTrue(saturday.isForToday)
        assertTrue("no single day was missed", saturday.missed.isEmpty())
        assertEquals("Sunday can still help", saturday.strength, now(today.plusDays(1)).strength)
        assertTrue("two short", now(today.plusDays(2)).strength < saturday.strength)
        check(today)
        assertTrue("one short", now(today.plusDays(2)).strength in 1..<saturday.strength + 5)
    }

    @Test
    fun aWeekThatStartedHalfwayIsNeverShort() {
        edit { saveHabit(habit(today, weekdays = null, times = 5)) }
        check(today)
        assertEquals(now().strength, now(day("2031-04-13")).strength)
        assertTrue("the first full week is", now(day("2031-04-14")).strength < now().strength)
    }

    @Test
    fun aPauseCostsNothingAndKeepsHistory() {
        val start = today.minusDays(30)
        edit { saveHabit(habit(start)) }
        check(*start.daysThrough(today.minusDays(20)).toTypedArray())
        val before = now(today.minusDays(20)).strength
        edit { saveHabit(habit(today.minusDays(19), paused = true)) }
        assertEquals(before, now().strength)
        assertFalse(now().isForToday)
        assertTrue(now().missed.isEmpty())
        edit { saveHabit(habit(today)) }
        assertTrue(now().isForToday)
        assertEquals(before, now().strength)
        assertEquals(11, now().done.size)
    }

    @Test
    fun aPauseOfYearsDoesNotWearTheScoreDown() {
        val start = today.minusDays(900)
        edit { saveHabit(habit(start)) }
        check(*start.daysThrough(start.plusDays(59)).toTypedArray())
        val before = now(start.plusDays(59)).strength
        edit { saveHabit(habit(start.plusDays(60), paused = true)) }
        assertEquals(before, now().strength)
    }

    @Test
    fun aHabitSavedWhileThePhonesDateWasAheadAppliesNow() {
        edit { saveHabit(habit(today.plusDays(1))) }
        assertTrue(now().isForToday)
        edit { saveHabit(habit(today, paused = true)) }
        assertTrue(now().habit.paused)
        assertTrue(now(today.plusDays(3)).missed.isEmpty())
    }

    @Test
    fun daysWithoutATargetAreNotMissed() {
        edit { saveHabit(habit(today.minusDays(6), auto = AutoTick.PROTEIN)) }
        targets(today.minusDays(2), 150)
        assertEquals(setOf(today.minusDays(2), today.minusDays(1)), now().missed)
    }

    @Test
    fun onlyTheOwnersOwnDaysCanBeChanged() {
        edit {
            saveHabit(habit(today.minusDays(9)))
            saveHabit(habit(today.minusDays(6), auto = AutoTick.WEIGH_IN))
            saveHabit(habit(today.minusDays(3)))
            for (n in listOf(5L, 2L)) add(WEIGH_IN, WeighIn(today.minusDays(n), today.minusDays(n).atTime(7, 0).atOffset(AT.offset), 80_000))
        }
        val changeable = (0L..9L).filter { now().canChange(today.minusDays(it)) }
        assertEquals(listOf(0L, 1L, 2L, 3L, 7L, 8L, 9L), changeable)
        assertEquals(setOf(today.minusDays(5)), now().done)
    }

    @Test
    fun aNewScheduleLeavesPastDaysAsTheyWere() {
        val start = today.minusDays(10)
        edit { saveHabit(habit(start)) }
        val before = now().missed
        assertEquals(10, before.size)
        edit { saveHabit(habit(today, listOf(DayOfWeek.MONDAY))) }
        assertEquals(before, now().missed)
        edit { saveHabit(habit(today, listOf(DayOfWeek.MONDAY))) }
        assertEquals("saving without a change adds nothing", 2, runBlocking { store.read { all(HABIT) } }.size)
        edit { saveHabit(habit(today.minusDays(5), listOf(DayOfWeek.FRIDAY))) }
        assertEquals("a change always applies, even if the phone's date went back", listOf(DayOfWeek.FRIDAY), now().habit.weekdays)
    }

    @Test
    fun aDayFromBeforeTheHabitWasMadeCanBeTicked() {
        edit { saveHabit(habit(today)) }
        check(today.minusDays(3))
        assertEquals(setOf(today.minusDays(3)), now().done)
        assertTrue("but nothing was planned then", now().missed.isEmpty())
        assertEquals(5, now().strength)
    }

    @Test
    fun yearsOfHistoryStayVisible() {
        val start = today.minusDays(1200)
        edit { saveHabit(habit(start)) }
        check(start, today)
        assertEquals(setOf(start, today), now().done)
        assertEquals(1199, now().missed.size)
    }

    @Test
    fun proteinTicksItselfByTheTargetOfThatDay() {
        edit { saveHabit(habit(today.minusDays(4), auto = AutoTick.PROTEIN)) }
        assertTrue(now().needsTarget)
        targets(today.minusDays(4), 150)
        targets(today.minusDays(1), 180)
        assertFalse(now().needsTarget)
        eat(today.minusDays(4), 149_960) // Shows as 150.0.
        eat(today.minusDays(3), 149_900)
        eat(today.minusDays(2), null)
        eat(today.minusDays(1), 160_000)
        eat(today, 100_000)
        assertEquals(setOf(today.minusDays(4)), now().done)
        eat(today, 80_000)
        edit { set(NUTRITION_DAY, NutritionDay(today, NutritionDay.Status.PARTIAL)) }
        assertEquals("enough is enough, even if more was eaten", setOf(today.minusDays(4), today), now().done)
        targets(today, 200)
        assertEquals("past days keep their target", setOf(today.minusDays(4)), now().done)
    }

    @Test
    fun caloriesNeedAWholeDayWithinTenPercent() {
        edit { saveHabit(habit(today.minusDays(5), auto = AutoTick.CALORIES)) }
        targets(today.minusDays(5), 150)
        eat(today.minusDays(5), null, 1_800_000)
        eat(today.minusDays(4), null, 2_201_000)
        eat(today.minusDays(3), null, 2_000_000)
        eat(today.minusDays(3), null, null)
        eat(today.minusDays(2), null, 2_000_000)
        edit { set(NUTRITION_DAY, NutritionDay(today.minusDays(2), NutritionDay.Status.PARTIAL)) }
        eat(today.minusDays(1), null, 2_200_000)
        assertEquals(setOf(today.minusDays(5), today.minusDays(1)), now().done)
    }

    @Test
    fun loggingWeighingAndTrainingTickThemselves() {
        fun with(rule: AutoTick) = now().also { edit { saveHabit(habit(today.minusDays(3), auto = rule)) } }.let { now().done }
        edit { saveHabit(habit(today.minusDays(3))) }
        eat(today.minusDays(4), null)
        eat(today.minusDays(3), null)
        eat(today.minusDays(2), null)
        edit {
            set(NUTRITION_DAY, NutritionDay(today.minusDays(2), NutritionDay.Status.PARTIAL))
            set(NUTRITION_DAY, NutritionDay(today.minusDays(1), NutritionDay.Status.FASTED))
            add(WEIGH_IN, WeighIn(today, today.atTime(7, 0).atOffset(AT.offset), 80_000))
        }
        workout(today.minusDays(1))
        workout(today, ended = false)
        workout(today.minusDays(2), done = false)
        assertEquals("not from before the habit was made", setOf(today.minusDays(3), today.minusDays(1)), with(AutoTick.FOOD_LOGGED))
        assertEquals(setOf(today), with(AutoTick.WEIGH_IN))
        assertEquals(setOf(today.minusDays(1)), with(AutoTick.WORKOUT))
    }

    @Test
    fun switchingToAutomaticKeepsTheOwnersTicks() {
        edit { saveHabit(habit(today.minusDays(5))) }
        check(today.minusDays(5), today)
        edit { saveHabit(habit(today, auto = AutoTick.WEIGH_IN)) }
        assertEquals(setOf(today.minusDays(5), today), now().done)
    }

    private fun weeks(last: LocalDate, count: Int, on: LocalDate = today) = runBlocking { store.read { habitWeeks(last, count, on).single().weeks } }

    @Test
    fun aWeekLooksBackWithTheScheduleOfThatWeek() {
        val monday = day("2031-03-24")
        edit { saveHabit(habit(monday.plusDays(2), listOf(DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))) }
        check(monday, monday.plusDays(2))
        edit { saveHabit(habit(monday.plusDays(7), weekdays = null, times = 3)) }
        check(day("2031-04-01"), today)

        val (before, now) = weeks(today, 5).also { assertEquals("none from before it began", 2, it.size) }
        assertEquals(listOf(HabitDay.EXTRA, HabitDay.NONE, HabitDay.DONE, HabitDay.NONE, HabitDay.MISSED, HabitDay.NONE, HabitDay.NONE), before.days)
        assertEquals(listOf(1, 2, 1), listOf(before.done, before.planned, before.extra))
        assertEquals("the week isn't over", 6, now.days.size)
        assertEquals(listOf(2, 3, 0), listOf(now.done, now.planned, now.extra))
        assertEquals("the same as on its own page", now().strength, now.strength)
        assertEquals(listOf(before), weeks(monday, 1))
    }

    @Test
    fun aFinishedWeekKeepsItsStrengthLater() {
        edit { saveHabit(habit(day("2031-03-24"), weekdays = null, times = 4)) }
        check(day("2031-03-25"), day("2031-03-26"))
        val nextMorning = now(day("2031-03-31")).strength
        assertEquals(nextMorning, weeks(day("2031-03-30"), 1, on = day("2031-03-31")).single().strength)
        check(day("2031-04-02"))
        assertEquals(nextMorning, weeks(day("2031-03-30"), 1).single().strength)
    }

    @Test
    fun habitsKeepTheirOrderAndUnknownOnesAreNull() {
        for (name in listOf("first", "second")) edit { saveHabit(habit(today.minusDays(1)).copy(habitId = "habit-$name", name = name)) }
        edit { saveHabit(habit(today).copy(habitId = "habit-first", name = "renamed")) }
        assertEquals(listOf("renamed", "second"), runBlocking { store.read { habits(today).map { it.habit.name } } })
        assertNull(runBlocking { store.read { habit("habit-gone", today) } })
    }

    @Test
    fun habitsThatMakeNoSenseAreNeverSaved() {
        val good = habit(today)
        for (bad in listOf(good.copy(name = " "), good.copy(weekdays = emptyList()), good.copy(weekdays = null), good.copy(timesAWeek = 3), habit(today, null, 8))) {
            assertTrue("$bad", runCatching { edit { saveHabit(bad) } }.isFailure)
        }
    }
}
