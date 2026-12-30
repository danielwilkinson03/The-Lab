package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class LiftRecordsTest {
    private val store = LabStore(app)
    private val today = day("2031-04-05")
    private val press = Exercise("Example press", Muscle.CHEST, listOf(Muscle.TRICEPS, Muscle.FRONT_DELTS), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    private val pushdown = Exercise("Example pushdown", Muscle.TRICEPS, emptyList(), Equipment.CABLE, Tracking.WEIGHT_REPS)
    private val pullUp = Exercise("Example pull-up", Muscle.LATS, listOf(Muscle.BICEPS), Equipment.BODYWEIGHT, Tracking.BODYWEIGHT_REPS)
    private val plank = Exercise("Example plank", Muscle.ABS, emptyList(), Equipment.BODYWEIGHT, Tracking.TIME)
    private val run = Exercise("Example run", Muscle.QUADS, listOf(Muscle.CALVES), Equipment.BODYWEIGHT, Tracking.DISTANCE_TIME)
    private var ids = 0

    private fun id() = "made-up-${ids++}"

    private fun set(kg: Double? = null, reps: Long? = null, type: SetType = SetType.WORKING, rir: Long? = null, seconds: Long? = null, cm: Long? = null, done: Boolean = true) =
        WorkoutSet(id(), type, null, AT.takeIf { done }, kg?.let { (it * 1000).toLong() }, reps, rir, seconds, cm)

    private fun workout(on: LocalDate, vararg exercises: Pair<Exercise, List<WorkoutSet>>, ended: Boolean = true, hour: Int = 18) = Workout(
        on, on.atTime(hour, 0).atOffset(AT.offset), on.atTime(hour + 1, 0).atOffset(AT.offset).takeIf { ended }, "Example", null, null, null, null,
        exercises.map { (exercise, sets) -> WorkoutExercise(id(), null, idOf(exercise), exercise, null, null, null, sets) },
    )

    private fun idOf(exercise: Exercise) = exercise.name.lowercase().replace(' ', '-')

    private fun save(vararg workouts: Workout) = runBlocking { store.edit { workouts.map { add(WORKOUT, it) } } }

    private fun records(exercise: Exercise) =
        runBlocking { store.read { liftSessions(idOf(exercise)).records() } }.associate { it.best to (it.value to it.day) }

    @Test
    fun theEstimatedMaxIsHonest() {
        assertEquals("one rep is the max itself", 100_000L, estimatedMaxG(100_000, 1))
        assertEquals(112_500L, estimatedMaxG(100_000, 5))
        assertEquals(133_333L, estimatedMaxG(100_000, 10))
        assertEquals("two in reserve are two more reps", estimatedMaxG(100_000, 7), estimatedMaxG(100_000, 5, 20))
        assertEquals(144_000L, estimatedMaxG(100_000, 12))
        assertNull(estimatedMaxG(100_000, 13))
        assertNull(estimatedMaxG(100_000, 11, 15))
        assertNull(estimatedMaxG(100_000, 0))
        assertNull(estimatedMaxG(0, 5))
        assertEquals(112_500L, set(100.0, 5).estimatedMaxG(Tracking.WEIGHT_REPS))
        assertNull("the body is part of the weight", set(100.0, 5).estimatedMaxG(Tracking.BODYWEIGHT_REPS))
        for (type in SetType.entries - SetType.WORKING) assertNull(set(100.0, 5, type).estimatedMaxG(Tracking.WEIGHT_REPS))
        assertNull(set(100.0, 5, done = false).estimatedMaxG(Tracking.WEIGHT_REPS))
        assertNull(set(null, 5).estimatedMaxG(Tracking.WEIGHT_REPS))
    }

    @Test
    fun recordsCountOnlyWorkingSetsThatWereDone() {
        save(
            workout(today.minusDays(20), press to listOf(set(200.0, 1, SetType.WARM_UP), set(80.0, 8), set(300.0, 3, done = false))),
            workout(today.minusDays(10), press to listOf(set(90.0, 3), set(80.0, 8), set(250.0, 0), set(95.0, 9, SetType.DROP), set(95.0, 9, SetType.REST_PAUSE))),
            workout(today, press to listOf(set(150.0, 1)), ended = false),
        )
        assertEquals(
            mapOf(Best.ESTIMATED_MAX to (99_310L to today.minusDays(20)), Best.WEIGHT to (90_000L to today.minusDays(10))),
            records(press),
        )
    }

    @Test
    fun eachWayOfTrackingHasItsOwnRecords() {
        save(
            workout(today.minusDays(3), pullUp to listOf(set(-20.0, 12), set(null, 6)), plank to listOf(set(seconds = 60)), run to listOf(set(seconds = 1_500, cm = 500_000))),
            workout(today.minusDays(2), pullUp to listOf(set(null, 7), set(-10.0, 15)), plank to listOf(set(seconds = 95)), run to listOf(set(seconds = 3_000))),
        )
        val day = today.minusDays(2)
        assertEquals("nothing was ever added, and help doesn't count for reps", mapOf(Best.REPS to (7L to day)), records(pullUp))
        assertEquals(mapOf(Best.TIME to (95L to day)), records(plank))
        assertEquals(mapOf(Best.TIME to (3_000L to day), Best.DISTANCE to (500_000L to today.minusDays(3))), records(run))
        save(workout(today, pullUp to listOf(set(10.0, 3))))
        assertEquals(mapOf(Best.WEIGHT to (10_000L to today), Best.REPS to (7L to day)), records(pullUp))
    }

    @Test
    fun theMostRepsAtEachWeightLeavesOutWhatWasBeaten() {
        save(
            workout(today.minusDays(9), press to listOf(set(100.0, 2), set(80.0, 8), set(70.0, 8), set(60.0, 15, SetType.WARM_UP))),
            workout(today.minusDays(1), press to listOf(set(90.0, 5), set(80.0, 8), set(80.0, 6), set(60.0, 12))),
        )
        val best = runBlocking { store.read { liftSessions(idOf(press)).bestAtEachWeight() } }
        assertEquals(listOf(100_000L to 2L, 90_000L to 5L, 80_000L to 8L, 60_000L to 12L), best.map { it.value to it.set.reps })
        assertEquals("the first time counts", today.minusDays(9), best[2].day)
    }

    @Test
    fun aNewRecordBeatsEverythingBeforeIt() = runBlocking {
        val first = workout(today.minusDays(9), press to listOf(set(80.0, 8)))
        val second = workout(today.minusDays(5), press to listOf(set(82.5, 8), set(82.5, 8), set(85.0, 3)), pushdown to listOf(set(30.0, 10)))
        val later = workout(today, press to listOf(set(120.0, 5)))
        val (firstId, secondId) = save(first, second, later)
        suspend fun found(id: String, workout: Workout) = store.read { newRecords(id, workout) }
        assertEquals("nothing to beat yet", emptyMap<String, List<Best>>(), found(firstId, first))
        val sets = second.exercises[0].sets
        assertEquals(
            "a later workout changes nothing, and equal sets give one record",
            mapOf(sets[0].id to listOf(Best.ESTIMATED_MAX), sets[2].id to listOf(Best.WEIGHT)), found(secondId, second),
        )
        val same = workout(today.minusDays(9), press to listOf(set(80.0, 8)), hour = 20)
        assertEquals("doing it again is no record", emptyMap<String, List<Best>>(), found("not-saved-yet", same))
        val going = workout(today.minusDays(9), press to listOf(set(81.0, 8)), hour = 20, ended = false)
        assertEquals(listOf(Best.ESTIMATED_MAX, Best.WEIGHT), found("not-saved-yet", going).values.single())
    }

    @Test
    fun theLiftThatWentUpMostInAWeek() = runBlocking {
        val from = today.minusDays(6)
        save(
            workout(today.minusDays(9), press to listOf(set(80.0, 8)), pushdown to listOf(set(30.0, 10)), pullUp to listOf(set(5.0, 5))),
            workout(today.minusDays(3), press to listOf(set(82.5, 5), set(100.0, 1, SetType.WARM_UP), set(100.0, 0)), pushdown to listOf(set(32.5, 8)), pullUp to listOf(set(20.0, 5))),
            workout(today, press to listOf(set(120.0, 1)), ended = false),
        )
        assertEquals("for its weight, and without what hangs from a belt", LiftUp(pushdown.name, 32_500, 30_000), store.read { topLiftUp(from, today) })
        assertNull("the first time beats nothing", store.read { topLiftUp(today.minusDays(9), today.minusDays(7)) })
        assertNull(store.read { topLiftUp(today, today) })
    }

    @Test
    fun weeklySetsAddUpToTheSetsThatWereLogged() = runBlocking {
        save(
            workout(today.minusDays(6), press to listOf(set(40.0, 5, SetType.WARM_UP), set(80.0, 8), set(80.0, 8), set(60.0, 8, SetType.DROP)), run to listOf(set(cm = 100_000))),
            workout(today, press to listOf(set(80.0, 8), set(80.0, 8, done = false)), pushdown to listOf(set(30.0, 10), set(30.0, 0))),
            workout(today.minusDays(7), press to listOf(set(80.0, 8))),
            workout(today, press to listOf(set(80.0, 8)), ended = false),
        )
        val sets = store.read { muscleSets(today.minusDays(6), today) }
        assertEquals(mapOf(Muscle.CHEST to MuscleSets(3, 0), Muscle.TRICEPS to MuscleSets(2, 3), Muscle.FRONT_DELTS to MuscleSets(0, 3)), sets)
        assertEquals(5, sets.values.sumOf { it.main })
    }

    @Test
    fun finishedWorkoutsAreNewestFirst() = runBlocking {
        val (old, new) = save(workout(today.minusDays(3)), workout(today, hour = 20), workout(today, hour = 21, ended = false))
        assertEquals(listOf(new, old), store.read { finishedWorkouts(10) }.map { it.id })
        assertEquals(listOf(new), store.read { finishedWorkouts(1) }.map { it.id })
    }

    @Test
    fun cardioIsNoSetForAMuscle() {
        val before = Exercise("Example climb", Muscle.GLUTES, listOf(Muscle.QUADS), Equipment.MACHINE, Tracking.TIME)
        val saved = workout(today, press to listOf(set(80.0, 8)), before.copy(name = "Example dance", cardio = true) to listOf(set(seconds = 1_800)), before to listOf(set(seconds = 1_200)))
        // The last one is an exercise of the app, from before it was saved with it that it is cardio.
        save(saved.copy(exercises = saved.exercises.dropLast(1) + saved.exercises.last().copy(exerciseId = "std-stair-climber")))
        val sets = runBlocking { store.read { muscleSets(today, today) } }
        assertEquals(mapOf(Muscle.CHEST to MuscleSets(1, 0), Muscle.TRICEPS to MuscleSets(0, 1), Muscle.FRONT_DELTS to MuscleSets(0, 1)), sets)
    }
}
