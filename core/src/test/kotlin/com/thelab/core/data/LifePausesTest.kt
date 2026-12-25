package com.thelab.core.data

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
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class LifePausesTest {
    private val store = LabStore(app)
    private val monday = day("2031-04-07")
    private val bulk = Goal(monday.minusDays(60), Goal.Phase.BULK, 250, null)
    private val targets = Targets(monday.minusDays(60), nutrientsFor(2_975_000, 160, 80), nutrientsFor(3_200_000, 160, 80), nutrientsFor(2_800_000, 160, 80))

    private fun <T> read(block: Reader.() -> T): T = runBlocking { store.read(block) }
    private fun edit(block: Editor.() -> Unit) = runBlocking { store.edit(block) }

    init {
        edit { set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY)) }
    }

    private fun start(on: LocalDate) = edit { startLifePause(LifePause.Reason.SICK, on) }
    private fun end(on: LocalDate) = edit { endLifePause(on) }
    private fun targetOn(day: LocalDate) = read { dayTargets(day) }

    /** Everything saved but the pauses themselves. */
    private fun theRest() = read { everything() }.filter { it.kind != LIFE_PAUSE.name }

    @Test
    fun oneSwitchTurnsItOnAndOff() {
        start(monday)
        start(monday.plusDays(1))
        assertEquals("a second tap changes nothing", listOf(monday), read { lifePauses() }.map { it.day })
        end(monday.plusDays(3))
        assertEquals(listOf(monday to monday.plusDays(2)), read { lifePauses() }.map { it.day to it.lastDay })
        assertNull(read { lifePause() })
        end(monday.plusDays(5))
        assertEquals("ending nothing changes nothing", monday.plusDays(2), read { lifePauses() }.single().lastDay)
        start(monday.plusDays(6))
        end(monday.plusDays(6))
        assertEquals("one that was a mistake is gone", 1, read { lifePauses() }.size)
    }

    @Test
    fun caloriesGoToMaintenanceAndComeBackAsTheyWere() {
        edit { addVersion(GOAL, bulk); addVersion(TARGETS, targets) }
        val before = theRest()
        start(monday)
        // Gaining 250 g a week takes 275 kcal a day.
        assertEquals(DayTargets(targets.movedTo(2_700_000, monday).everyDay, DayType.ON_HOLD), targetOn(monday))
        assertEquals("protein stays", 160_000L, targetOn(monday)!!.nutrients.proteinMg)
        assertEquals("for as long as it lasts", DayType.ON_HOLD, targetOn(monday.plusDays(30))!!.type)
        assertEquals("days before it keep theirs", 2_800_000L, targetOn(monday.minusDays(1))!!.nutrients.energyCal)
        assertEquals(TargetCheck.OnHold, read { checkTargets(monday.plusDays(8), WeekStart.MONDAY) })
        end(monday.plusDays(8))
        assertEquals(DayTargets(targets.restDay!!, DayType.REST), targetOn(monday.plusDays(8)))
        assertEquals("days in it keep maintenance", DayType.ON_HOLD, targetOn(monday.plusDays(7))!!.type)
        assertEquals("nothing else was touched", before, theRest())
    }

    @Test
    fun aPlannedCutWaitsForTheEndOfThePause() {
        edit {
            addVersion(GOAL, bulk); addVersion(TARGETS, targets)
            startPhase(Goal(monday.plusDays(3), Goal.Phase.CUT, -400, null), Targets(monday.plusDays(3), nutrientsFor(2_200_000, 160, 60), null, null), monday)
        }
        start(monday)
        assertEquals(2_700_000L, targetOn(monday.plusDays(4))!!.nutrients.energyCal)
        end(monday.plusDays(5))
        assertEquals(2_200_000L, targetOn(monday.plusDays(5))!!.nutrients.energyCal)
    }

    @Test
    fun maintenanceIsWhatIsBurnedOnceThatIsKnown() {
        edit { addVersion(GOAL, bulk); addVersion(TARGETS, targets) }
        assertEquals(2_700_000L, read { maintenance(monday) })
        edit {
            for (day in monday.minusDays(28).daysThrough(monday.minusDays(1))) {
                val at = day.atTime(7, 0).atOffset(ZoneOffset.UTC)
                add(WEIGH_IN, WeighIn(day, at, 80_000))
                add(FOOD_ENTRY, oats("$day", at).copy(energyCal = 2_640_000))
            }
        }
        assertEquals(2_640_000L, read { maintenance(monday) })
        edit { addVersion(GOAL, Goal(monday, Goal.Phase.MAINTAIN, 0, null)) }
        assertEquals("already holding weight, so nothing changes", 2_975_000L, read { maintenance(monday) })
    }

    @Test
    fun withoutTargetsThereIsNothingToChange() {
        start(monday)
        assertNull(read { lifePause() }!!.energyCal)
        assertNull(targetOn(monday))
        edit { addVersion(TARGETS, Targets(monday, Nutrients.UNKNOWN.copy(proteinMg = 150_000), null, null)) }
        assertEquals(DayTargets(Nutrients.UNKNOWN.copy(proteinMg = 150_000), null), targetOn(monday))
    }

    @Test
    fun habitsArePausedWithoutAMissAndGoOnAsTheyWere() {
        val from = monday.minusDays(20)
        edit { saveHabit(Habit(from, "habit-daily", "Stretch", DayOfWeek.entries.toList(), null)) }
        edit {
            saveHabit(Habit(from, "habit-weekly", "Read", null, 3))
            for (day in from.daysThrough(monday.minusDays(1))) setHabitDone("habit-daily", day, true)
        }
        val before = theRest()
        val strength = read { habit("habit-daily", monday) }!!.strength
        start(monday)
        val on = read { habits(monday.plusDays(9)) }
        assertTrue(on.all { it.isOnHold && !it.isForToday && it.missed.isEmpty() })
        assertEquals("nothing is lost", strength, on.first().strength)
        assertFalse("each habit itself isn't paused", on.any { it.habit.paused })
        end(monday.plusDays(9))
        val back = read { habits(monday.plusDays(9)) }
        assertTrue(back.all { it.isForToday })
        assertEquals(strength, back.first().strength)
        assertEquals(before, theRest())
        assertEquals("a miss counts again from the first day back", setOf(monday.plusDays(9)), read { habit("habit-daily", monday.plusDays(10)) }!!.missed)
        assertEquals("the list and the habit's own page agree", back.first().strength, read { habit("habit-daily", monday.plusDays(9)) }!!.strength)
    }

    @Test
    fun aHabitDoneAnywayIsExtra() {
        edit { saveHabit(Habit(monday.minusDays(7), "habit-daily", "Stretch", DayOfWeek.entries.toList(), null)) }
        edit {
            saveHabit(Habit(monday.minusDays(7), "habit-weekly", "Read", null, 3))
            setHabitDone("habit-daily", monday.plusDays(1), true)
            setHabitDone("habit-weekly", monday.plusDays(1), true)
        }
        start(monday)
        end(monday.plusDays(4))
        val (daily, weekly) = read { habitWeeks(monday, 1, monday.plusDays(7)) }.map { it.weeks.single() }
        assertEquals("----mmm", daily.days.joinToString("") { if (it == HabitDay.MISSED) "m" else "-" })
        assertEquals(HabitDay.EXTRA, daily.days[1])
        assertEquals(4, daily.daysOnHold)
        assertEquals("a week with a pause asks for no more than was done", 1 to 1, weekly.done to weekly.planned)
    }

    @Test
    fun aProgramWithFixedDaysHoldsItsPlace() {
        val weeks = (1..3).map { Routine("routine-$it", "Week $it", emptyList(), listOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), it) }
        edit {
            addVersion(PROGRAM, Program(monday, "program-1", "Example", Program.Order.WEEKDAYS, weeks, cycleWeeks = 3, cycleStart = monday))
            addVersion(ACTIVE_PROGRAM, ActiveProgram(monday, "program-1"))
        }
        fun planned(vararg weeks: Long) = weeks.map { week -> read { routinesFor(monday.plusWeeks(week)) }.singleOrNull()?.id?.last() ?: '-' }.joinToString("")
        assertEquals("12312", planned(0, 1, 2, 3, 4))
        start(monday.plusWeeks(1))
        assertEquals("1----", planned(0, 1, 2, 3, 4))
        assertNull("nobody knows when", read { nextPlannedDay(monday.plusWeeks(1)) })
        assertEquals("days in it are no training days", setOf(monday, monday.plusDays(4)), read { plannedDays(monday, monday.plusDays(20)) })
        end(monday.plusWeeks(2))
        assertEquals("the second week comes back", "1-231", planned(0, 1, 2, 3, 4))
        // From Tuesday until Friday: that Friday's own week still goes on as it was, and is taken again after it.
        edit { all(LIFE_PAUSE).forEach { delete(LIFE_PAUSE, it.id) } }
        start(monday.plusDays(8))
        end(monday.plusDays(12))
        assertEquals("122312", planned(0, 1, 2, 3, 4, 5))
        edit { all(LIFE_PAUSE).forEach { delete(LIFE_PAUSE, it.id) } }
        start(monday.plusDays(8))
        end(monday.plusDays(11))
        assertEquals("a few days don't move it", "12312", planned(0, 1, 2, 3, 4))
        assertEquals('2', read { routinesFor(monday.plusDays(11)) }.single().id.last())
    }

    @Test
    fun aLighterWeekInAPauseCountsOnce() {
        val off = Standstill(listOf(LighterWeek(monday.plusWeeks(1), monday.plusWeeks(1).plusDays(6))), listOf(LifePause(monday.plusWeeks(1), monday.plusWeeks(2).minusDays(1), LifePause.Reason.SWAMPED, null)))
        val program = Program(monday, "program-1", "Example", Program.Order.WEEKDAYS, emptyList(), cycleWeeks = 3, cycleStart = monday)
        assertEquals(2, program.weekOn(monday.plusWeeks(2), WeekStart.MONDAY, off))
        for (week in 1..3) assertEquals(week, program.withWeekNow(week, monday.plusWeeks(5), WeekStart.MONDAY, off).weekOn(monday.plusWeeks(5), WeekStart.MONDAY, off))
    }

    @Test
    fun theNextInLineStaysTheNext() {
        val routines = (1..2).map { Routine("routine-$it", "Day $it", emptyList(), emptyList(), null) }
        edit {
            addVersion(PROGRAM, Program(monday, "program-1", "Example", Program.Order.NEXT_IN_LINE, routines))
            addVersion(ACTIVE_PROGRAM, ActiveProgram(monday, "program-1"))
        }
        start(monday)
        assertEquals("routine-1", read { routinesFor(monday.plusDays(20)) }.single().id)
    }

    @Test
    fun theWeeklyReviewHasNoSingleTargetForAWeekThatWasPartlyOnHold() {
        edit {
            addVersion(TARGETS, Targets(monday.minusDays(60), nutrientsFor(2_975_000, 160, 80), null, null)); addVersion(GOAL, bulk)
            saveHabit(Habit(monday, "habit-daily", "Stretch", DayOfWeek.entries.toList(), null))
        }
        start(monday.plusDays(2))
        end(monday.plusDays(14))
        val partly = read { weekReview(monday.plusDays(14), 2) }
        assertTrue(partly.food.targetsChanged)
        val whole = read { weekReview(monday.plusDays(14), 1) }
        assertFalse(whole.food.targetsChanged)
        assertEquals(2_700_000L, whole.food.targets!!.energyCal)
        assertEquals("nothing was planned", emptyList<HabitWeek>(), whole.habits)
    }
}
