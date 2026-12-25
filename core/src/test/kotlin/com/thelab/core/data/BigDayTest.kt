package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.DayOfWeek
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class BigDayTest {
    private val store = LabStore(app)
    private val monday = day("2031-03-31")
    private val saturday = monday.plusDays(5)
    private val workdays = (0L..4L).map(monday::plusDays).toSet()
    private val every = nutrientsFor(2_700_000, 175, 80)

    init {
        edit {
            set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY))
            addVersion(TARGETS, Targets(monday.minusDays(30), every, null, null))
        }
    }

    private fun <T> edit(block: Editor.() -> T) = runBlocking { store.edit(block) }

    private fun <T> read(block: Reader.() -> T) = runBlocking { store.read(block) }

    private fun week(today: LocalDate, on: LocalDate = today) = read { shiftedWeek(on, today) }

    private fun plan(today: LocalDate, big: LocalDate, extraCal: Long, from: Set<LocalDate>): ShiftedWeek {
        val new = (week(today, big).withBigDay(big, extraCal, from) as BigDayPlan.Fits).week
        edit { saveShifts(new) }
        assertEquals("what is saved is what was shown", new, week(today, big))
        return new
    }

    private fun calories() = read { dayTargets(monday, monday.plusDays(6)).let { all -> (0L..6L).map { all.on(monday.plusDays(it))!!.nutrients.energyCal!! / 1000 } } }

    @Test
    fun theWeekKeepsItsTotal() {
        plan(monday, saturday, 750_000, workdays)
        assertEquals(listOf(2550L, 2550, 2550, 2550, 2550, 3450, 2700), calories())
        assertEquals(2700L * 7, calories().sum())
        val saturdayTargets = read { dayTargets(saturday) }!!
        assertEquals(750_000L, saturdayTargets.shiftCal)
        assertEquals("protein and fat stay", listOf(175_000L, 80_000L), saturdayTargets.nutrients.run { listOf(proteinMg, fatMg) })
        assertEquals("carbs take the difference", every.carbsMg!! + 188_000, saturdayTargets.nutrients.carbsMg)
        assertEquals("other weeks stay", DayTargets(every, null), read { dayTargets(monday.plusDays(7)) })
        assertEquals("the targets themselves are not touched", listOf(every), read { all(TARGETS) }.map { it.data.everyDay })
    }

    @Test
    fun anUnevenAmountStillAddsUp() {
        for (extra in listOf(700_000L, 701_000, 1_000)) {
            val new = plan(monday, saturday, extra, workdays - monday - monday.plusDays(1))
            assertEquals(0L, new.days.sumOf { it.shiftCal })
        }
        val shares = plan(monday, saturday, 700_000, workdays - monday - monday.plusDays(1)).days.map { it.shiftCal / 1000 }
        assertEquals(listOf(0L, 0, -240, -230, -230, 700, 0), shares)
    }

    @Test
    fun aLaterDayCanMakeUpForIt() {
        plan(saturday, saturday, 300_000, setOf(monday.plusDays(6)))
        assertEquals(listOf(2700L, 2700, 2700, 2700, 2700, 3000, 2400), calories())
    }

    @Test
    fun changingItKeepsPastDaysAndCountsWhatTheySaved() {
        plan(monday, saturday, 750_000, workdays)
        val wednesday = monday.plusDays(2)
        assertEquals(300_000L, week(wednesday).savedCal)
        plan(wednesday, saturday, 900_000, workdays)
        assertEquals(listOf(2550L, 2550, 2500, 2500, 2500, 3600, 2700), calories())
        assertEquals(BigDayPlan.AlreadySaved(300_000), week(wednesday).withBigDay(saturday, 250_000, workdays))
        plan(wednesday, saturday, 300_000, emptySet())
        assertEquals("enough is saved already", listOf(2550L, 2550, 2700, 2700, 2700, 3000, 2700), calories())
        // Friday instead: Saturday goes back to usual.
        plan(wednesday, monday.plusDays(4), 500_000, workdays)
        assertEquals(listOf(2550L, 2550, 2600, 2600, 3200, 2700, 2700), calories())
    }

    @Test
    fun aSecondBigDayStillMakesUpForTheFirst() {
        plan(monday, monday, 600_000, workdays)
        val tuesday = monday.plusDays(1)
        plan(tuesday, saturday, 400_000, workdays + monday.plusDays(6))
        assertEquals(listOf(3300L, 2500, 2500, 2500, 2500, 3100, 2500), calories())
        assertEquals(2700L * 7, calories().sum())
    }

    @Test
    fun droppingItKeepsPastDays() {
        plan(monday, saturday, 750_000, workdays)
        val wednesday = monday.plusDays(2)
        assertTrue(week(wednesday).isPlanned)
        edit { dropBigDay(shiftedWeek(wednesday, wednesday)) }
        assertEquals(listOf(2550L, 2550, 2700, 2700, 2700, 2700, 2700), calories())
        assertFalse(week(wednesday).isPlanned)
    }

    @Test
    fun whatDoesNotFitIsNotPlanned() {
        assertEquals(BigDayPlan.NoDays, week(monday).withBigDay(saturday, 750_000, setOf(saturday)))
        assertEquals("a past day can't save", BigDayPlan.NoDays, week(saturday).withBigDay(saturday, 750_000, workdays))
        assertEquals(BigDayPlan.TooLittleLeft(monday, 1_190_000), week(monday).withBigDay(saturday, 1_510_000, setOf(monday)))
        assertTrue(week(monday).withBigDay(saturday, 1_500_000, setOf(monday)) is BigDayPlan.Fits)
        assertThrows(IllegalArgumentException::class.java) { edit { set(TARGET_SHIFT, TargetShift(monday, 0)) } }
    }

    @Test
    fun newTargetsMoveTheWholeWeekAlong() {
        plan(monday, saturday, 750_000, workdays)
        edit { addVersion(TARGETS, Targets(monday.plusDays(3), nutrientsFor(2_800_000, 175, 80), null, null)) }
        assertEquals(listOf(2550L, 2550, 2550, 2650, 2650, 3550, 2800), calories())
        edit { addVersion(TARGETS, Targets(monday.plusDays(3), nutrientsFor(1_250_000, 100, 40), null, null)) }
        assertEquals("never below the least", listOf(2550L, 2550, 2550, 1200, 1200, 2000, 1250), calories())
        assertEquals(-50_000L, read { dayTargets(monday.plusDays(3)) }!!.shiftCal)
        edit { addVersion(TARGETS, Targets(monday.plusDays(3), nutrientsFor(1_000_000, 100, 40), null, null)) }
        assertEquals("a target that is lower still stays", 1000L, calories()[3])
        assertEquals(0L, read { dayTargets(monday.plusDays(3)) }!!.shiftCal)
    }

    @Test
    fun trainingAndRestDaysKeepTheirDifference() {
        edit {
            addVersion(TARGETS, Targets(monday, every, nutrientsFor(3_000_000, 175, 80), nutrientsFor(2_500_000, 175, 80)))
            val at = monday.atTime(18, 0).atOffset(AT.offset)
            val press = Exercise("Example press", Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
            val set = WorkoutSet("set-0001", SetType.WORKING, null, at, 80_000, 8, null, null, null)
            add(WORKOUT, Workout(monday, at, at.plusHours(1), "Example", null, null, null, null, listOf(WorkoutExercise("exercise-1", null, "example-press", press, null, null, null, listOf(set)))))
        }
        plan(monday, saturday, 500_000, workdays)
        assertEquals(DayTargets(nutrientsFor(2_900_000, 175, 80), DayType.TRAINING, -100_000), read { dayTargets(monday) })
        assertEquals(listOf(2900L, 2400, 2400, 2400, 2400, 3000, 2500), calories())
    }

    @Test
    fun aBigDayIsNoMissedTarget() {
        edit { saveHabit(Habit(monday, "habit-calories", "Calories", DayOfWeek.entries.toList(), null, AutoTick.CALORIES)) }
        plan(monday, saturday, 750_000, workdays)
        edit {
            for ((on, eaten) in listOf(monday to 2_550_000L, saturday to 3_450_000L)) {
                add(FOOD_ENTRY, FoodEntry(on, on.atTime(12, 0).atOffset(AT.offset), "Example", null, "quick_add", null, null, null, Nutrients.UNKNOWN.copy(energyCal = eaten)))
            }
        }
        val sunday = monday.plusDays(6)
        assertEquals(setOf(monday, saturday), read { habits(sunday) }.single().byItself)
        val food = read { weekReview(sunday, 0) }.food
        assertEquals("the average target of the days with food", 3_000_000L, food.targets!!.energyCal)
        assertTrue(food.targetsDiffer)
        assertFalse(food.targetsChanged)
    }

    @Test
    fun withoutTargetsThereIsNothingToShift() {
        val before = monday.minusDays(60)
        edit { set(TARGET_SHIFT, TargetShift(before, 100_000)) }
        assertNull(read { dayTargets(before) })
        assertNull(week(before).days.first().energyCal)
    }
}
