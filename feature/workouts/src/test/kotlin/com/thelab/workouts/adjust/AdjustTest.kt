package com.thelab.workouts.adjust

import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.GYM
import com.thelab.core.data.Gym
import com.thelab.core.data.LIGHTER_WEEK
import com.thelab.core.data.LabStore
import com.thelab.core.data.LighterWeek
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Preferences
import com.thelab.core.data.SetType
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.workouts.advice.suggestions
import com.thelab.workouts.gym.usualEquipment
import com.thelab.workouts.session.AT
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.PLANK
import com.thelab.workouts.session.PULL_UP
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.anExercise
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AdjustTest {
    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val plan = EIGHT_TO_TWELVE
    private val fives = PlannedSet(repsMin = 5, repsMax = 5)

    @Before
    fun kilograms() = runBlocking { store.edit { set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY)) } }

    private fun done(weightG: Long?, reps: Long, plan: PlannedSet? = this.plan, rir: Long? = null) = aSet("done", weightG, reps, AT, plan = plan).copy(rirTenths = rir)
    private fun open(n: Int, weightG: Long?, reps: Long = 10, plan: PlannedSet? = this.plan, type: SetType = SetType.WORKING) = aSet("open-$n", weightG, reps, plan = plan, type = type)
    private fun bench(vararg sets: WorkoutSet) = anExercise("bench", BENCH, *sets)

    private fun adjustment(exercise: WorkoutExercise, gym: String? = null) = runBlocking { store.read { adjustment(aWorkout(exercise).copy(gymId = gym), exercise.id) } }

    /** Weight and reps of every set after the change, or `null` when nothing changes. */
    private fun after(exercise: WorkoutExercise, gym: String? = null) =
        adjustment(exercise, gym)?.applyTo(aWorkout(exercise))?.exercises?.single()?.sets?.map { it.weightG to it.reps }

    @Test
    fun aSetWellUnderThePlanMakesTheRestLighter() {
        val exercise = bench(done(80_000, 6), open(1, 80_000), open(2, 80_000))
        // 6 reps with 2 left at 80 kg is about 71.7 kg for 9 reps with 2 left.
        assertEquals(listOf(80_000L to 6L, 72_500L to 8L, 72_500L to 8L), after(exercise))
        val change = adjustment(exercise)!!
        assertEquals("Bench press: 72.5 kg instead of 80 kg for the sets left", change.title)
        assertEquals("You did 6 reps, and your plan is 8 to 12.", change.why)
        assertEquals("the way back", exercise, change.takenBackFrom(change.applyTo(aWorkout(exercise))).exercises.single())
    }

    @Test
    fun aSetWellOverThePlanMakesTheRestHeavier() {
        assertEquals("no more than 10% at once", listOf(80_000L to 14L, 87_500L to 12L), after(bench(done(80_000, 14), open(1, 80_000, 12))))
        assertEquals(listOf(100_000L to 7L, 105_000L to 5L), after(bench(done(100_000, 7, fives), open(1, 100_000, 5, fives))))
    }

    @Test
    fun aboutAsPlannedChangesNothing() {
        for (reps in 7L..13L) assertNull("$reps", after(bench(done(80_000, reps), open(1, 80_000))))
        val many = PlannedSet(repsMin = 20, repsMax = 30)
        assertNull("three fewer say little at 20 reps", after(bench(done(40_000, 17, many), open(1, 40_000, 20, many))))
        assertEquals("no more than 20% at once", 32_500L, after(bench(done(40_000, 16, many), open(1, 40_000, 20, many)))!![1].first)
    }

    @Test
    fun repsInReserveCount() {
        assertEquals("8 with none left is like 6 with 2 left", 72_500L, after(bench(done(80_000, 8, rir = 0), open(1, 80_000)))!![1].first)
        assertEquals("You did 8 reps with 0 in reserve, and your plan is 8 to 12 with 2.", adjustment(bench(done(80_000, 8, rir = 0), open(1, 80_000)))!!.why)
        assertNull("6 with 4 left is like 8 with 2 left", after(bench(done(80_000, 6, rir = 40), open(1, 80_000))))
        assertEquals(87_500L, after(bench(done(80_000, 12, rir = 40), open(1, 80_000)))!![1].first)
    }

    @Test
    fun onlySetsWithTheSamePlanChange() {
        val backOff = PlannedSet(repsMin = 10, repsMax = 12)
        val exercise = bench(done(100_000, 3, fives), open(1, 100_000, 5, fives), open(2, 60_000, 10, backOff), open(3, 85_000, 5, fives), open(4, 100_000, 5, plan = null))
        assertEquals(listOf(100_000L, 95_000L, 60_000L, 85_000L, 95_000L), after(exercise)!!.map { it.first })
        assertNull("nothing is left", after(bench(done(80_000, 5))))
        assertNull("without a plan there is no under or over", after(bench(done(80_000, 3, plan = null), open(1, 80_000, plan = null))))
    }

    @Test
    fun theProgramsOwnWeightOnlyGoesDown() {
        val named = fives.copy(percentTenths = 850)
        assertEquals(95_000L, after(bench(done(100_000, 3, named), open(1, 100_000, 5, named)))!![1].first)
        assertNull("it may be light on purpose", after(bench(done(100_000, 9, named), open(1, 100_000, 5, named))))
        val orMore = PlannedSet(repsMin = 5)
        assertNull("more is the idea", after(bench(done(100_000, 11, orMore), open(1, 100_000, 5, orMore))))
    }

    @Test
    fun setsThatGoOnFromAnotherFollowIt() {
        val exercise = bench(done(80_000, 6), open(1, 80_000), open(2, 80_000, 4, null, SetType.REST_PAUSE), open(3, 60_000, 8, null, SetType.DROP))
        assertEquals(listOf(80_000L, 72_500L, 72_500L, 55_000L), after(exercise)!!.map { it.first })
    }

    @Test
    fun onlyWeightsThatTheGymHas() {
        val gym = runBlocking { store.edit { add(GYM, usualEquipment("Example", WeightUnit.KG).copy(plates = listOf(20_000L, 10_000L).map { Gym.Plate(it, null) })) } }
        assertEquals(80_000L, after(bench(done(100_000, 6), open(1, 100_000)), gym)!![1].first)
        val racked = runBlocking { store.edit { add(GYM, usualEquipment("Example", WeightUnit.KG).copy(machines = listOf(Gym.Machine("made-up-bench-press", listOf(30_000, 35_000, 40_000), null)))) } }
        assertEquals("the next one on the stack", 35_000L to 10L, after(bench(done(30_000, 14), open(1, 30_000)), racked)!![1])
        assertNull("20 kg more would be too much", after(bench(done(100_000, 14), open(1, 100_000)), gym))
        assertNull("an empty bar can't get lighter", after(bench(done(20_000, 5), open(1, 20_000)), gym))
    }

    @Test
    fun addedWeightAndHelpChangeByOneStep() {
        fun pullUp(weightG: Long?, reps: Long) = after(anExercise("pull", PULL_UP, done(weightG, reps), open(1, weightG)))?.get(1)
        assertEquals(7_500L to 8L, pullUp(10_000, 6))
        assertEquals("more help", -22_500L to 8L, pullUp(-20_000, 6))
        assertEquals("less help", -17_500L to 12L, pullUp(-20_000, 14))
        assertNull(pullUp(null, 5))
        assertNull(pullUp(0, 5))
        assertNull("a plank has no reps", after(anExercise("plank", PLANK, aSet("p", done = AT).copy(seconds = 60), aSet("q").copy(seconds = 60))))
    }

    @Test
    fun oddNumbersNeverMakeAnOddWeight() {
        val plans = listOf(plan, fives, PlannedSet(repsMax = 12), PlannedSet(repsMin = 25, repsMax = 30, rirTenths = 30), PlannedSet(repsMin = 1, repsMax = 1), PlannedSet(repsMin = 0, repsMax = 0))
        for (plan in plans) for (reps in listOf(0L, 1, 4, 20, 36, 37, 38, 200)) for (weight in listOf(1L, 2_500, 80_000, 990_000)) {
            val new = after(bench(done(weight, reps, plan), open(1, weight, 5, plan)))?.get(1) ?: continue
            assertTrue("$plan $reps $weight: $new", new.first!! in weight * 75 / 100..maxOf(weight * 3 / 2, weight + 2_500) && new.first!! > 0 && new.second!! >= 0)
        }
    }

    @Test
    fun aLighterWeekOnlyGoesDown() {
        val day = aWorkout().day
        runBlocking { store.edit { add(LIGHTER_WEEK, LighterWeek(day, day.plusDays(6))) } }
        fun lighter(reps: Long) = adjustment(bench(done(80_000, reps), open(1, 80_000)))
        assertNull(lighter(15))
        assertNull("stopping 2 reps early was the plan", lighter(6))
        assertEquals("67.5 kg", lighter(4)!!.to)
    }

    @Test
    fun anEasierDayOnlyGoesDown() {
        fun easier(reps: Long) = aWorkout(bench(done(80_000, reps), open(1, 80_000))).copy(easier = true).let { runBlocking { store.read { adjustment(it, "exercise-bench") } } }
        assertNull(easier(15))
        assertNull("stopping 2 reps early was the plan", easier(6))
        assertEquals("67.5 kg", easier(4)!!.to)
    }

    @Test
    fun nothingWhereTheOwnerWantsNoSuggestions() {
        runBlocking { store.edit { set(EXERCISE_SETTINGS, "made-up-bench-press", ExerciseSettings(suggest = false)) } }
        assertNull(after(bench(done(80_000, 6), open(1, 80_000))))
    }

    /** What is suggested the next time, after the sets of [last] were all done. */
    private fun nextTime(vararg last: Pair<Long, Long>) = runBlocking {
        val sets = last.mapIndexed { i, (weight, reps) -> aSet("last-$i", weight, reps, AT, plan = plan) }
        store.edit { add(WORKOUT, aWorkout(bench(*sets.toTypedArray()), endedAt = AT.plusHours(1))) }
        val now = bench(*last.indices.map { aSet("now-$it", plan = plan) }.toTypedArray())
        store.read { suggestions(now, aWorkout(now, at = AT.plusDays(3))) }.map { it!!.weightG to it.reps }
    }

    @Test
    fun oneBadDayDoesNotLowerTheNextTime() =
        assertEquals(List(3) { 80_000L to 8L }, nextTime(80_000L to 6L, 72_500L to 9L, 72_500L to 8L))

    @Test
    fun aGoodDayCarriesOver() =
        assertEquals(List(3) { 87_500L to 12L }, nextTime(80_000L to 14L, 87_500L to 11L, 87_500L to 10L))
}
