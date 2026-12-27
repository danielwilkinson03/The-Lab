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

@RunWith(RobolectricTestRunner::class)
class DayTargetsTest {
    private val store = LabStore(app)
    private val today = day("2031-04-05") // A Saturday.
    private val every = nutrientsFor(2_800_000, 175, 80)
    private val training = nutrientsFor(3_000_000, 180, 80)
    private val rest = nutrientsFor(2_500_000, 170, 80)
    private val press = Exercise("Example press", Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)

    init {
        edit { set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY)) }
    }

    private fun <T> edit(block: Editor.() -> T) = runBlocking { store.edit(block) }

    private fun <T> read(block: Reader.() -> T) = runBlocking { store.read(block) }

    private fun on(day: LocalDate) = read { dayTargets(day) }

    private fun setTargets(from: LocalDate = today.minusDays(30), trainingDay: Nutrients? = training, restDay: Nutrients? = rest) =
        edit { addVersion(TARGETS, Targets(from, every, trainingDay, restDay)) }

    private fun workout(on: LocalDate, ended: Boolean = true, done: Boolean = true) = edit {
        val at = on.atTime(18, 0).atOffset(AT.offset)
        val set = WorkoutSet("set-0001", SetType.WORKING, null, at.takeIf { done }, 80_000, 8, null, null, null)
        add(WORKOUT, Workout(on, at, at.plusHours(1).takeIf { ended }, "Example", null, null, null, null, listOf(WorkoutExercise("exercise-1", null, "example-press", press, null, null, null, listOf(set)))))
    }

    private fun program(order: Program.Order, vararg weekdays: DayOfWeek) = edit {
        val set = PlannedSet(repsMin = 8, repsMax = 12)
        val planned = PlannedExercise("planned-0001", "example-press", press, listOf(set))
        saveProgram(Program(today.minusDays(30), "program-0001", "Example", order, listOf(Routine("routine-0001", "Example day", listOf(planned), weekdays.toList()))), today.minusDays(30))
        follow("program-0001", today.minusDays(30))
    }

    private fun eat(on: LocalDate, energyCal: Long, proteinMg: Long) = edit {
        add(FOOD_ENTRY, FoodEntry(on, on.atTime(12, 0).atOffset(AT.offset), "Example", null, "quick_add", null, null, null, Nutrients.UNKNOWN.copy(energyCal = energyCal, proteinMg = proteinMg)))
    }

    @Test
    fun aDayWithASetDoneIsATrainingDay() {
        assertNull("no targets yet", on(today))
        setTargets()
        workout(today.minusDays(2))
        workout(today.minusDays(1), done = false)
        assertEquals(DayTargets(training, DayType.TRAINING), on(today.minusDays(2)))
        assertEquals("nothing was lifted", DayTargets(rest, DayType.REST), on(today.minusDays(1)))
        assertEquals(DayTargets(rest, DayType.REST), on(today))
        workout(today, ended = false)
        assertEquals("the first set is enough", DayTargets(training, DayType.TRAINING), on(today))
    }

    @Test
    fun onlyOneKindOfDayCanDiffer() {
        setTargets(restDay = null)
        assertEquals(DayTargets(every, DayType.REST), on(today))
        setTargets(trainingDay = null, restDay = null)
        workout(today)
        assertEquals(DayTargets(every, null), on(today))
    }

    @Test
    fun aProgramWithFixedDaysSaysSoInAdvance() {
        setTargets()
        program(Program.Order.WEEKDAYS, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)
        assertEquals("planned for today", DayType.TRAINING, on(today)!!.type)
        assertEquals("planned, skipped, and eaten for all the same", DayType.TRAINING, on(today.minusDays(1))!!.type)
        assertEquals(DayType.REST, on(today.plusDays(1))!!.type)
        assertEquals(DayType.TRAINING, on(today.plusDays(6))!!.type)
    }

    @Test
    fun aDayGoesByTheProgramOfThatDay() {
        setTargets()
        program(Program.Order.WEEKDAYS, DayOfWeek.FRIDAY)
        edit { follow(null, today) }
        assertEquals(DayType.TRAINING, on(today.minusDays(1))!!.type)
        assertEquals(DayType.REST, on(today.plusDays(6))!!.type)
    }

    @Test
    fun changingTheAverageDayByHandMovesBothKindsOfDay() {
        val targets = Targets(today.minusDays(9), every, training, rest)
        assertEquals(Targets(today, nutrientsFor(2_900_000, 185, 75), nutrientsFor(3_100_000, 190, 75), nutrientsFor(2_600_000, 180, 75)), targets.changedTo(nutrientsFor(2_900_000, 185, 75), today))
        assertEquals("only calories", targets.movedTo(2_900_000, today).trainingDay, targets.changedTo(nutrientsFor(2_900_000, 175, 80), today).trainingDay)
        assertNull(targets.copy(restDay = null).changedTo(nutrientsFor(2_900_000, 185, 75), today).restDay)
    }

    @Test
    fun theAverageDayFollowsFromBothKindsOfDay() {
        val old = Targets(today.minusDays(9), nutrientsFor(2_800_000, 175, 80, fiberMg = 30_000), null, null)
        val new = old.withDays(training, rest, 4, today)
        // 3,000 on four days and 2,500 on three.
        assertEquals(Targets(today, nutrientsFor(2_786_000, 176, 80, fiberMg = 30_000), training, rest), new)
        for (days in 1..7) assertEquals(days, old.withDays(training, rest, days, today).trainingDaysAWeek())
        assertEquals("training every day", training.energyCal, old.withDays(training, rest, 7, today).everyDay.energyCal)
        assertEquals("a weekly update keeps it", 4, new.movedTo(2_900_000, today).trainingDaysAWeek())
        assertEquals("nothing to keep apart", Targets(today, rest, null, null), old.withDays(rest, rest, 4, today))
        assertNull(old.trainingDaysAWeek())
        assertNull("the average is not between the two", Targets(today, nutrientsFor(4_000_000, 175, 80), training, rest).trainingDaysAWeek())
    }

    @Test
    fun trainingDaysAWeekComeFromTheProgramOrTheLastWeeks() {
        assertNull(read { plannedTrainingDaysAWeek(today) })
        assertNull(read { recentTrainingDaysAWeek(today) })
        for (n in 1L..5L) workout(today.minusDays(n * 2))
        assertNull("ten days are too few to go by", read { recentTrainingDaysAWeek(today) })
        for (n in 6L..14L) workout(today.minusDays(n * 2))
        workout(today.minusDays(1), done = false)
        assertEquals("every other day, rounded", 4, read { recentTrainingDaysAWeek(today) })
        program(Program.Order.NEXT_IN_LINE, DayOfWeek.FRIDAY)
        assertNull("no fixed days", read { plannedTrainingDaysAWeek(today) })
    }

    @Test
    fun aProgramWithFixedDaysHasItsOwnNumberOfTrainingDays() {
        program(Program.Order.WEEKDAYS, DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
        assertEquals(3, read { plannedTrainingDaysAWeek(today) })
    }

    @Test
    fun aProgramInAnyOrderWaitsForTheWorkout() {
        setTargets()
        program(Program.Order.NEXT_IN_LINE)
        assertEquals(DayType.REST, on(today)!!.type)
    }

    @Test
    fun habitsGoByTheTargetOfTheirDay() {
        setTargets()
        val from = today.minusDays(3)
        edit {
            saveHabit(Habit(from, "habit-protein", "Protein", DayOfWeek.entries.toList(), null, AutoTick.PROTEIN))
            saveHabit(Habit(from, "habit-calories", "Calories", DayOfWeek.entries.toList(), null, AutoTick.CALORIES))
        }
        // The same food on a training day and on a rest day: enough only for the rest day.
        workout(from)
        for (day in listOf(from, from.plusDays(1))) eat(day, energyCal = 2_500_000, proteinMg = 172_000)
        val habits = read { habits(today) }
        assertEquals(setOf(from.plusDays(1)), habits[0].byItself)
        assertTrue(from in habits[0].missed)
        assertEquals(setOf(from.plusDays(1)), habits[1].byItself)
        assertFalse(habits[0].needsTarget)
    }

    @Test
    fun theWeeklyReviewComparesWithTheSameDays() {
        setTargets()
        val monday = day("2031-03-24")
        workout(monday)
        workout(monday.plusDays(2))
        for (n in 0L..2L) eat(monday.plusDays(n), 2_800_000, 175_000)
        workout(monday.plusDays(4)) // Nothing was logged that day, so its target doesn't count either.
        val food = read { weekReview(today, 1) }.food
        assertEquals(3, food.average.daysCounted)
        assertEquals((3_000_000L + 3_000_000 + 2_500_000 + 1) / 3, food.targets!!.energyCal)
        assertTrue(food.targetsDiffer)
        assertFalse(food.targetsChanged)

        setTargets(from = monday.plusDays(1))
        assertFalse("the same again is no change", read { weekReview(today, 1) }.food.targetsChanged)
        setTargets(from = monday.plusDays(2), restDay = null)
        val changed = read { weekReview(today, 1) }.food
        assertTrue(changed.targetsChanged)
        assertNull(changed.targets)
    }

    @Test
    fun cardioAloneIsNoTrainingDay() {
        setTargets()
        val run = Exercise("Example run", Muscle.QUADS, emptyList(), Equipment.BODYWEIGHT, Tracking.TIME, cardio = true)
        val at = today.atTime(7, 0).atOffset(AT.offset)
        val done = WorkoutSet("set-0002", SetType.WORKING, null, at, null, null, null, 1_800, null)
        edit { add(WORKOUT, Workout(today, at, at.plusHours(1), "Example run", null, null, null, null, listOf(WorkoutExercise("exercise-2", null, "example-run", run, null, null, null, listOf(done))))) }
        assertEquals(DayType.REST, on(today)?.type)
        workout(today)
        assertEquals("with lifting on the same day it is one", DayType.TRAINING, on(today)?.type)
    }
}
