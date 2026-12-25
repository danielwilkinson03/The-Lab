package com.thelab.workouts.advice

import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.GYM
import com.thelab.core.data.Gym
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Preferences
import com.thelab.core.data.Program
import com.thelab.core.data.Progression
import com.thelab.core.data.Progression.Method.WEIGHT
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.toGrams
import com.thelab.workouts.loadText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class AdviceTest {
    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.parse("2031-04-05")
    private val press = Exercise("Example press", Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    private var lift = press
    private val range = PlannedSet(repsMin = 8, repsMax = 12)
    private val fives = PlannedSet(repsMin = 5, repsMax = 5)

    @Before
    fun kilograms() = unit(WeightUnit.KG)

    private fun unit(unit: WeightUnit) = runBlocking { store.edit { set(PREFERENCES, Preferences(unit, WeekStart.MONDAY)) } }

    private fun rule(rule: Progression) = settings(ExerciseSettings(progression = rule))

    private fun settings(settings: ExerciseSettings) = runBlocking { store.edit { set(EXERCISE_SETTINGS, "example-press", settings) } }

    private fun set(n: Int, plan: PlannedSet?, kg: String?, reps: Long?, rir: Long? = null, type: SetType = plan?.type ?: SetType.WORKING, done: Boolean = reps != null) =
        WorkoutSet("set-0000$n", type, plan, today.atStartOfDay().atOffset(ZoneOffset.UTC).takeIf { done }, kg?.let { WeightUnit.KG.toGrams(BigDecimal(it)) }, reps, rir, null, null)

    private fun workout(day: LocalDate, sets: List<WorkoutSet>, gym: String? = null, planId: String? = null, ended: Boolean = true): Workout {
        val at = day.atTime(18, 0).atOffset(ZoneOffset.UTC)
        return Workout(day, at, at.plusHours(1).takeIf { ended }, "Example", null, null, gym, null, listOf(WorkoutExercise("exercise-1", planId, "example-press", lift, null, null, null, sets)))
    }

    /** Logs one workout [daysAgo], with every set at [kg] unless a set says otherwise. `null` reps is a set that was skipped. */
    private fun did(daysAgo: Long, plan: PlannedSet?, kg: String?, vararg reps: Long?, rir: Long? = null, planId: String? = null) = runBlocking {
        store.edit { add(WORKOUT, workout(today.minusDays(daysAgo), reps.mapIndexed { i, it -> set(i, plan, kg, it, rir) }, planId = planId)) }
        Unit
    }

    private fun next(vararg plans: PlannedSet?, gym: String? = null, planId: String? = null): List<Suggestion?> = runBlocking {
        val now = workout(today, plans.mapIndexed { i, plan -> set(i, plan, null, null) }, gym, planId, ended = false)
        store.read { suggestions(now.exercises.single(), now) }
    }

    private fun assertNext(kg: String?, reps: Long?, suggestion: Suggestion?, why: String) {
        assertNotNull(suggestion)
        assertEquals("$suggestion", kg?.let { WeightUnit.KG.toGrams(BigDecimal(it)) } to reps, suggestion!!.weightG to suggestion.reps)
        assertTrue(suggestion.reason, why in suggestion.reason)
    }

    @Test
    fun repsGoUpFirstAndEachSetOnItsOwn() {
        did(3, range, "80", 11, 9, 8)
        val sets = next(range, range, range, range)
        assertEquals(listOf(12L, 10L, 9L, 9L), sets.map { it!!.reps })
        for (set in sets) assertNext("80", set!!.reps, set, "Stay at this weight until every set has 12 reps.")
    }

    @Test
    fun weightGoesUpOnceEverySetIsAtTheTop() {
        did(3, range, "80", 12, 12, 13)
        assertNext("82.5", 11, next(range, range, range)[0], "You did 12 reps on every set, so this is 2.5 kg heavier.")
    }

    @Test
    fun aSkippedSetIsNotAGoodWorkout() {
        did(3, range, "80", 12, 12, null)
        assertNext("80", 12, next(range, range, range)[0], "You did 2 of 3 sets last time.")
    }

    @Test
    fun repsInReserveCount() {
        val plan = range.copy(rirTenths = 20)
        did(3, plan, "80", 10, 10, rir = 50)
        assertNext("82.5", 12, next(plan, plan)[0], "You had 12 reps in you on every set")
    }

    @Test
    fun theTopWithTooLittleInReserveIsDoneOnceMore() {
        val plan = range.copy(rirTenths = 20)
        did(3, plan, "80", 12, 12, rir = 0)
        assertNext("80", 11, next(plan, plan)[0], "less in reserve than planned")
    }

    @Test
    fun anEasierWeekAsksForFewerReps() {
        did(3, range.copy(rirTenths = 10), "80", 12, 12)
        assertNext("80", 10, next(range.copy(rirTenths = 40), range.copy(rirTenths = 40))[0], "")
    }

    @Test
    fun weightEachTimeNeedsOnlyTheLeastReps() {
        rule(Progression(WEIGHT, stepG = 5_000))
        did(3, fives, "100", 5, 5, 5)
        assertNext("105", 5, next(fives, fives, fives)[0], "5 kg heavier")
        did(1, fives, "105", 5, 5, 4)
        assertNext("105", 5, next(fives, fives, fives)[2], "Stay at this weight")
    }

    @Test
    fun severalGoodWorkoutsCanBeAskedFor() {
        rule(Progression(goodWorkouts = 2))
        did(6, range, "77.5", 12, 12)
        did(3, range, "80", 12, 12)
        assertNext("80", 12, next(range, range)[0], "Do that once more before adding weight.")
        did(1, range, "80", 12, 12)
        assertNext("82.5", 11, next(range, range)[0], "heavier")
    }

    @Test
    fun badWorkoutsInARowGoDown() {
        did(9, fives, "100", 5, 4)
        did(6, fives, "100", 4, 4)
        assertNext("100", 5, next(fives, fives)[0], "Stay at this weight")
        did(3, fives, "100", 5, 3)
        assertNext("90", 5, next(fives, fives)[0], "You got fewer than 5 reps 3 workouts in a row, so this is 10 kg lighter.")
        rule(Progression(badWorkouts = null))
        assertNext("100", 5, next(fives, fives)[0], "Stay at this weight")
    }

    @Test
    fun aLightWorkoutIsLookedPastOnce() {
        did(9, range, "80", 10, 10)
        did(3, range, "50", 12, 12)
        assertNext("80", 11, next(range, range)[0], "Last time was lighter than usual")
        did(1, range, "50", 12, 12)
        assertNext("52.5", 10, next(range, range)[0], "heavier")
    }

    @Test
    fun goingDownIsNotTakenForALightWorkout() {
        for (days in listOf(12L, 9L, 6L)) did(days, fives, "100", 4, 4)
        did(3, fives, "90", 5, 5)
        assertNext("92.5", 5, next(fives, fives)[0], "2.5 kg heavier")
    }

    @Test
    fun aLongBreakStartsWhereItStopped() {
        did(40, range, "80", 12, 12)
        assertNext("80", 12, next(range, range)[0], "more than 4 weeks")
        did(2, fives, "95", 5)
        assertNext("82.5", 11, next(range, range)[0], "heavier")
    }

    @Test
    fun eachGoalHasItsOwnHistory() {
        did(6, range, "80", 10, 10)
        runBlocking { store.edit { add(WORKOUT, workout(today.minusDays(3), listOf(set(0, fives, "100", 5), set(1, range, "70", 12), set(2, range, "70", 12)))) } }
        val sets = next(fives, range, range)
        assertNext("102.5", 5, sets[0], "heavier")
        assertNext("80", 11, sets[1], "lighter than usual")
    }

    @Test
    fun aHeavyAndALightDayStayApartButOtherwiseGoUpTogether() {
        did(6, range, "80", 10, planId = "planned-heavy")
        did(3, range, "60", 11, planId = "planned-light")
        assertNext("80", 11, next(range, planId = "planned-heavy")[0], "Stay")
        assertNext("60", 12, next(range, planId = "planned-light")[0], "Stay")
        did(5, fives, "100", 5, planId = "planned-a")
        did(2, fives, "102.5", 5, planId = "planned-b")
        assertNext("105", 5, next(fives, planId = "planned-a")[0], "heavier")
    }

    @Test
    fun aNewNumberOfRepsStartsFromAnEstimate() {
        did(3, range, "80", 9, 8)
        // 80 × 36 / 28 is a max of 102.9 kg, and 5 reps with 2 in reserve are 30 / 36 of that: 85.7 kg.
        assertNext("85", 5, next(fives)[0], "an estimate from 80 kg for 9 last time")
        did(1, PlannedSet(repsMin = 20, repsMax = 20), "50", 20)
        assertNext("50", 5, next(fives)[0], "starts from the weight you used last")
    }

    @Test
    fun setsWithoutAPlanCountWhenTheRepsAreAboutTheSame() {
        did(3, null, "80", 12, 12)
        assertNext("82.5", 11, next(range, range)[0], "heavier")
        assertNext("95", 5, next(fives)[0], "an estimate")
    }

    @Test
    fun theFirstTimeOnlyTheRepsAreKnown() = assertNext(null, 8, next(range)[0], "Pick a weight you can do for 8 to 12 reps.")

    @Test
    fun theProgramsOwnWeightWins() {
        settings(ExerciseSettings(maxG = 142_500, progression = Progression(WEIGHT)))
        did(3, fives, "100", 5)
        val sets = next(PlannedSet(repsMin = 5, percentTenths = 850), PlannedSet(repsMin = 3, repsMax = 3, weightG = 101_000))
        assertNext("120", 5, sets[0], "85% of your max of 142.5 kg")
        assertNext("101", 3, sets[1], "Your program says 101 kg.")
        settings(ExerciseSettings())
        assertNext(null, null, next(PlannedSet(repsMin = 5, percentTenths = 850))[0], "Add your max")
    }

    @Test
    fun nothingIsSuggestedWhereItWouldNotHelp() {
        did(3, range, "80", 12, 12)
        val sets = next(PlannedSet(SetType.WARM_UP, repsMin = 8, repsMax = 12), range, PlannedSet(SetType.DROP), null, PlannedSet())
        assertEquals(listOf(false, true, false, false, false), sets.map { it != null })
        settings(ExerciseSettings(suggest = false))
        assertNull(next(range)[0])
        settings(ExerciseSettings())
        lift = press.copy(tracking = Tracking.TIME)
        assertNull(next(range)[0])
    }

    @Test
    fun theProgramsRuleGoesBeforeTheExercises() {
        rule(Progression(WEIGHT, stepG = 10_000))
        did(3, range, "80", 8, 8)
        assertNext("90", 8, next(range)[0], "heavier")
        val planned = PlannedExercise("planned-1", "example-press", press, listOf(range), progression = Progression())
        val program = Program(today.minusDays(9), "program-1", "Example", Program.Order.NEXT_IN_LINE, listOf(Routine("routine-1", "Example", listOf(planned))))
        val before = runBlocking { store.edit { addVersion(PROGRAM, program) }; store.read { all(PROGRAM) } }
        assertNext("80", 9, next(range, planId = "planned-1")[0], "Stay at this weight")
        assertEquals("a suggestion never changes the program", before, runBlocking { store.read { all(PROGRAM) } })
    }

    @Test
    fun bodyweightAddsWeightOnlyWhenAsked() {
        lift = press.copy(equipment = Equipment.BODYWEIGHT, tracking = Tracking.BODYWEIGHT_REPS)
        did(3, range, null, 12, 14)
        assertNext(null, 13, next(range, range)[0], "Add weight if you can")
        rule(Progression(stepG = 5_000))
        assertNext("5", 8, next(range, range)[0], "5 kg heavier")
        did(1, range, "-20", 12, 12)
        assertNext("-15", 8, next(range, range)[0], "5 kg less help")
    }

    @Test
    fun comingBackLighterAfterALongBreakIsTheNewNormal() {
        did(180, range, "100", 12, 12)
        did(2, range, "60", 12, 12)
        assertNext("62.5", 10, next(range, range)[0], "heavier")
    }

    @Test
    fun aLightExerciseNeverReachesZero() {
        for (days in listOf(9L, 6L, 3L)) did(days, range, "2.5", 6)
        assertNext("2.5", 8, next(range)[0], "Try something a little easier.")
        did(1, fives, "4", 5)
        assertNext("2.5", 20, next(PlannedSet(repsMin = 20, repsMax = 20))[0], "an estimate")
    }

    @Test
    fun anExerciseTwiceInOneWorkoutIsStillOneWorkout() {
        for (days in listOf(6L, 3L)) runBlocking {
            val once = workout(today.minusDays(days), listOf(set(0, fives, "100", 4)))
            val again = once.exercises.single().copy(id = "exercise-2", sets = listOf(set(1, fives, "100", 4)))
            store.edit { add(WORKOUT, once.copy(exercises = once.exercises + again)) }
        }
        assertNext("100", 5, next(fives)[0], "Stay at this weight")
    }

    @Test
    fun upToSoManyRepsCannotBeMissed() {
        val upTo = PlannedSet(repsMax = 12)
        for (days in listOf(9L, 6L, 3L)) did(days, upTo, "80", 10)
        assertNext("80", 11, next(upTo)[0], "Stay at this weight until every set has 12 reps.")
    }

    @Test
    fun repsNeverGoBelowThePlan() {
        did(3, fives, "100", 5, 5, 3)
        assertEquals(listOf(5L, 5L, 5L), next(fives, fives, fives).map { it!!.reps })
    }

    @Test
    fun anExerciseSwappedInForTodayKeepsItsOwnRule() {
        rule(Progression(stepG = 1_000))
        val planned = PlannedExercise("planned-1", "example-other", press, listOf(range), progression = Progression(stepG = 10_000))
        val program = Program(today.minusDays(9), "program-1", "Example", Program.Order.NEXT_IN_LINE, listOf(Routine("routine-1", "Example", listOf(planned))))
        runBlocking { store.edit { addVersion(PROGRAM, program) } }
        did(3, range, "14", 12)
        assertNext("15", 10, next(range, planId = "planned-1")[0], "1 kg heavier")
    }

    @Test
    fun onlyWeightsTheGymHasAreSuggested() {
        val gym = Gym(
            "Example", WeightUnit.KG, listOf(Gym.Bar("Bar", Equipment.BARBELL, 20_000)), listOf(20, 10, 5).map { Gym.Plate(it * 1000L, null) },
            listOf(10_000, 14_000, 20_000), emptyList(),
        )
        val id = runBlocking { store.edit { add(GYM, gym) } }
        did(3, range, "80", 12, 12)
        assertNext("90", 8, next(range, range, gym = id)[0], "10 kg heavier")
        assertNext("100", 5, next(PlannedSet(repsMin = 5, weightG = 101_000), gym = id)[0], "This gym can't load 101 kg")
        did(1, range, "82.5", 9, 9)
        assertNext("80", 10, next(range, range, gym = id)[0], "This gym can't load 82.5 kg")
        lift = press.copy(equipment = Equipment.DUMBBELL)
        did(0, range, "20", 12, 12)
        runBlocking { store.edit { all(WORKOUT).forEach { delete(WORKOUT, it.id) } } }
        did(2, range, "20", 12, 12)
        assertNext("20", 13, next(range, range, gym = id)[0], "heaviest weight here")
    }

    @Test
    fun poundsStayWholePounds() {
        unit(WeightUnit.LB)
        fun lb(n: Int) = WeightUnit.LB.toGrams(BigDecimal(n))
        runBlocking { store.edit { add(WORKOUT, workout(today.minusDays(2), listOf(set(0, fives, null, 5).copy(weightG = lb(135))))) } }
        val set = next(fives)[0]!!
        assertEquals("${set.reason} ${WeightUnit.LB.loadText(set.weightG!!)}", "You did 5 reps on every set, so this is 5 lb heavier. 140 lb")
    }

    @Test
    fun smallStepsInPoundsDontDrift() {
        unit(WeightUnit.LB)
        fun lb(n: Int) = WeightUnit.LB.toGrams(BigDecimal(n))
        rule(Progression(stepG = lb(1)))
        var weight = lb(100)
        for (days in 9L downTo 3L) {
            runBlocking { store.edit { add(WORKOUT, workout(today.minusDays(days), listOf(set(0, fives, null, 5).copy(weightG = weight)))) } }
            weight = next(fives)[0]!!.weightG!!
        }
        assertEquals(lb(107), weight)
    }

    @Test
    fun aLaterWorkoutNeverCounts() {
        did(-2, range, "100", 12, 12)
        did(3, range, "80", 9, 9)
        assertNext("80", 10, next(range, range)[0], "Stay")
    }
}
