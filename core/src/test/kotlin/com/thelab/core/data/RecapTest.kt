package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class RecapTest {
    private val store = LabStore(app)
    private val newYear = day("2032-01-01")

    init {
        edit { set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY)) }
    }

    private fun <T> edit(block: Editor.() -> T) = runBlocking { store.edit(block) }

    private fun <T> read(block: Reader.() -> T) = runBlocking { store.read(block) }

    private fun year(today: LocalDate = newYear) = read { yearRecap(2031, today) }

    private val press = Exercise("Example press", Muscle.CHEST, listOf(Muscle.TRICEPS), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    private val run = Exercise("Example run", Muscle.QUADS, emptyList(), Equipment.OTHER, Tracking.DISTANCE_TIME, cardio = true)

    private fun set(id: Int, grams: Long? = null, reps: Long? = null, type: SetType = SetType.WORKING, done: Boolean = true, seconds: Long? = null, cm: Long? = null) =
        WorkoutSet("made-up-set-$id", type, null, AT.takeIf { done }, grams, reps, null, seconds, cm)

    private fun Editor.train(
        day: LocalDate, vararg sets: WorkoutSet, exercise: Exercise = press, id: String = "example-press", hour: Int = 18, ended: Boolean = true, easier: Boolean = false,
    ) = LocalTime.of(hour, 0).let { time ->
        val at = day.atTime(time).atOffset(AT.offset)
        add(WORKOUT, Workout(day, at, at.plusHours(1).takeIf { ended }, "Example", null, null, null, null, listOf(WorkoutExercise("exercise-1", null, id, exercise, null, null, null, sets.toList())), easier))
    }

    private fun Editor.lift(day: String, kg: Long, reps: Long = 5, easier: Boolean = false) = train(day(day), set(1, kg * 1000, reps), easier = easier)

    @Test
    fun nothingLoggedIsAnEmptyYear() {
        val recap = year()
        assertNull(recap.firstDay)
        assertNull(recap.weight)
        assertEquals(0, recap.lifting.workouts + recap.lifting.weeks.of + recap.food.days + recap.habits.size + recap.lifting.styles.size)
        assertTrue(recap.isYear && recap.isOver)
        assertEquals(emptyList<YearMonth>(), read { recapMonths(newYear) })
    }

    @Test
    fun onlyTheDaysOfTheYearCount() {
        edit {
            for (day in listOf("2030-12-31", "2031-01-01", "2031-12-31", "2032-01-01")) {
                add(FOOD_ENTRY, oats(day))
                lift(day, 80)
            }
        }
        val recap = read { yearRecap(2031, day("2032-02-01")) }
        assertEquals(2, recap.lifting.workouts)
        assertEquals(listOf(FavoriteFood("Rolled oats", 2)), recap.food.favorites)
        assertEquals(day("2031-01-01"), recap.firstDay)
        assertEquals(listOf("2032-01", "2031-12", "2031-01", "2030-12").map(YearMonth::parse), read { recapMonths(day("2032-02-01")) })
        val december = read { monthRecap(YearMonth.of(2031, 12), newYear) }
        assertEquals(1, december.lifting.workouts)
        assertEquals(false, december.isYear)
    }

    @Test
    fun aYearThatGoesOnEndsToday() {
        edit { lift("2031-04-05", 80) }
        val recap = year(day("2031-04-05"))
        assertEquals(day("2031-04-05"), recap.through)
        assertEquals(false, recap.isOver)
        assertEquals(4, recap.lifting.perMonth.size)
    }

    @Test
    fun movedWeightLeavesOutWarmUpsHelpAndSetsThatWereNotDone() {
        edit {
            train(
                day("2031-03-03"), set(1, 40_000, 10, SetType.WARM_UP), set(2, 100_000, 5), set(3, 80_000, 8, SetType.DROP),
                set(4, 100_000, 5, done = false), set(5, -20_000, 8), set(6, null, 12),
            )
            train(day("2031-03-04"), set(1, 100_000, 5), ended = false)
        }
        val lifting = year().lifting
        assertEquals(100_000L * 5 + 80_000L * 8, lifting.movedG)
        assertEquals(1, lifting.workouts)
    }

    @Test
    fun cardioIsCountedApart() {
        edit {
            train(day("2031-03-03"), set(1, seconds = 1_800, cm = 500_000), exercise = run, id = "example-run")
            train(day("2031-03-05"), set(1, seconds = 600), exercise = run, id = "example-run")
        }
        val lifting = year().lifting
        assertEquals(RecapCardio(2, 2_400, 500_000), lifting.cardio)
        assertEquals(0, lifting.movedG + lifting.sets)
    }

    @Test
    fun weeksStartWithTheFirstWorkoutAndSkipThoseOnHold() {
        edit {
            // Monday May 5 is the first. Week 3 is missed, week 5 is on hold, and the week of the last day isn't over.
            for (day in listOf("2031-05-07", "2031-05-13", "2031-05-27")) lift(day, 80)
            add(LIFE_PAUSE, LifePause(day("2031-06-03"), day("2031-06-06"), LifePause.Reason.SICK, null))
            for (day in listOf("2031-06-10", "2031-06-17")) lift(day, 80)
        }
        assertEquals(RecapWeeks(trained = 5, of = 6, longestRun = 3), year(day("2031-06-24")).lifting.weeks)
        // In a later year with workouts before it, its own weeks count from the first day on.
        edit { lift("2032-02-02", 80) }
        assertEquals(RecapWeeks(1, 5, 1), read { yearRecap(2032, day("2032-02-05")) }.lifting.weeks)
    }

    @Test
    fun recordsAreTheSameAsOnTheWorkoutsThemselves() {
        val random = Random(7)
        val exercises = listOf("example-press" to press, "example-row" to press.copy(name = "Example row"), "example-pull" to press.copy(name = "Example pull", tracking = Tracking.BODYWEIGHT_REPS), "example-run" to run)
        edit {
            repeat(150) { n ->
                val (id, exercise) = exercises.random(random)
                val day = day("2030-08-01").plusDays(n * 3L - random.nextLong(2))
                // Some share a moment, as after an import.
                repeat(1 + n % 2) {
                    train(
                        day, *Array(3) { set(it, if (exercise == run) null else random.nextLong(0, 40) * 2_500, if (exercise == run) null else random.nextLong(0, 15), seconds = if (exercise == run) random.nextLong(60, 3_000) else null, cm = if (exercise == run && n % 3 == 0) random.nextLong(1, 900_000) else null) },
                        exercise = exercise, id = id, hour = 12,
                    )
                }
            }
        }
        val expected = read { between(WORKOUT, day("2031-01-01"), day("2031-12-31")).flatMap { newRecords(it.id, it.data).values.flatten() }.groupingBy { it }.eachCount() }
        val counted = year().lifting.records.flatMap { it.counts.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
        assertTrue("$expected", expected.size >= 4)
        assertEquals(expected, counted)
    }

    @Test
    fun aJumpGoesFromTheFirstWorkoutsToTheBest() {
        edit {
            lift("2030-11-01", 150) // Last year's best doesn't matter.
            lift("2031-01-06", 60, easier = true)
            for ((day, kg) in listOf("2031-01-08" to 100L, "2031-01-15" to 95L, "2031-02-15" to 105L, "2031-03-10" to 110L, "2031-03-20" to 130L, "2031-06-10" to 120L)) lift(day, kg)
        }
        val jump = year().lifting.jumps.single()
        assertEquals(estimatedMaxG(100_000, 5), jump.fromG)
        assertEquals(estimatedMaxG(130_000, 5), jump.toG)
        assertEquals(setOf(YearMonth.of(2031, 2), YearMonth.of(2031, 3)), jump.steps.keys)
        assertEquals(jump.gainG, jump.steps.values.sum())
    }

    @Test
    fun aFewWorkoutsMakeNoJumpAndNoStyle() {
        edit { for ((day, kg) in listOf("2031-01-08" to 100L, "2031-01-15" to 105L, "2031-02-15" to 110L)) lift(day, kg) }
        val lifting = year().lifting
        assertEquals(emptyList<LiftJump>(), lifting.jumps)
        assertEquals(emptyList<LifterStyle>(), lifting.styles)
    }

    @Test
    fun theStyleFollowsFromTheWorkouts() {
        // Every Saturday morning, except for the last of a dozen weeks.
        edit { for (n in 0L..11L) if (n != 5L) train(day("2031-03-01").plusWeeks(n), set(1, 80_000, 8), hour = 7) }
        assertEquals(
            listOf(LifterStyle(LifterType.METRONOME, 11, 12), LifterStyle(LifterType.EARLY_BIRD, 11, 11), LifterStyle(LifterType.WEEKENDER, 11, 11)),
            year(day("2031-05-18")).lifting.styles,
        )
    }

    @Test
    fun workoutsBroughtOverWithoutATimeSayNothingAboutTheTime() {
        edit { for (n in 0L..11L) train(day("2031-03-04").plusWeeks(n * 2), set(1, 80_000, 8), hour = if (n < 2) 7 else 12) }
        assertEquals(listOf(LifterType.ALL_ROUNDER), year().lifting.styles.map { it.type })
    }

    @Test
    fun aFoodIsTheSameHoweverItIsWritten() {
        edit {
            for ((day, name) in listOf("2031-03-01" to "Greek yogurt", "2031-03-02" to "greek yogurt ", "2031-03-03" to "Greek Yogurt", "2031-03-03" to "Eggs", "2031-03-03" to "eggs", "2031-03-04" to "Eggs", "2031-03-04" to "Eggs")) add(FOOD_ENTRY, oats(day, name = name))
            for (n in 1L..9L) add(FOOD_ENTRY, QUICK_ADD.copy(day = day("2031-03-05").plusDays(n)))
            set(NUTRITION_DAY, NutritionDay(day("2031-03-06"), NutritionDay.Status.PARTIAL))
        }
        val food = year().food
        assertEquals(listOf(FavoriteFood("Greek Yogurt", 3), FavoriteFood("Eggs", 2)), food.favorites)
        assertEquals(4 + 8, food.days)
    }

    @Test
    fun weightNeedsTwoWeeks() {
        edit { for (n in 0L..13L) add(WEIGH_IN, WeighIn(day("2031-03-01").plusDays(n), AT, 80_000 + n * 100)) }
        assertNull(year().weight)
        edit { add(WEIGH_IN, WeighIn(day("2031-03-15"), AT, 81_400)) }
        val weight = year().weight!!
        assertEquals(15, weight.weighInDays)
        assertEquals(day("2031-03-01") to 80_000L, weight.first.day to weight.first.weightG)
        assertEquals(day("2031-03-15"), weight.last.day)
    }

    @Test
    fun habitsCountTheirDaysAlsoLongAgo() {
        val everyDay = DayOfWeek.entries.toList()
        edit {
            saveHabit(Habit(day("2031-01-01"), "habit-0001", "Stretch", everyDay, null))
            saveHabit(Habit(day("2031-01-01"), "habit-0002", "Read", everyDay, null))
            saveHabit(Habit(day("2031-01-01"), "habit-0003", "Never done", everyDay, null))
            for (n in 0L..9L) setHabitDone("habit-0001", day("2031-01-05").plusDays(n), true)
            for (n in 0L..19L) setHabitDone("habit-0002", day("2031-01-05").plusDays(n), true)
            setHabitDone("habit-0001", day("2032-03-01"), true)
        }
        // Three years later, the usual reach of the habits is long over.
        assertEquals(listOf(RecapHabit("Read", 20), RecapHabit("Stretch", 10)), read { yearRecap(2031, day("2034-06-01")) }.habits)
    }
}
