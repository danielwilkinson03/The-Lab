package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RecoveryTest {
    private val store = LabStore(app)
    private val press = Exercise("Example press", Muscle.CHEST, listOf(Muscle.TRICEPS), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    private val run = Exercise("Example run", Muscle.QUADS, listOf(Muscle.CALVES), Equipment.BODYWEIGHT, Tracking.DISTANCE_TIME)
    private var ids = 0

    /** When the last workout ended. */
    private val end = AT

    private fun workout(sets: Int, hoursEarlier: Long = 0, exercise: Exercise = press, ended: Boolean = true) = end.minusHours(hoursEarlier).let { at ->
        val done = List(sets) { WorkoutSet("made-up-set-${ids++}", SetType.WORKING, null, at, 80_000, 8, null, null, null) }
        Workout(
            at.toLocalDate(), at.minusHours(1), at.takeIf { ended }, "Example", null, null, null, null,
            listOf(WorkoutExercise("made-up-exercise-${ids++}", null, "made-up-example", exercise, null, null, null, done)),
        )
    }

    private fun save(vararg workouts: Workout) = runBlocking { store.edit { workouts.map { add(WORKOUT, it) } } }

    private fun after(hours: Long) = runBlocking { store.read { recovery(end.plusHours(hours)) } }

    @Test
    fun aMuscleRecoversOverDays() {
        save(workout(sets = 4))
        val shares = listOf(0L, 12, 24, 36).map { after(it).getValue(Muscle.CHEST).share }
        assertEquals("4 sets are half of what empties it", 0.5, shares.first(), 0.001)
        assertEquals(shares.sorted(), shares)
        assertTrue("$shares", shares.last() > 0.8)
        assertFalse(after(24).getValue(Muscle.CHEST).fresh)
        assertTrue("two days later", after(48).getValue(Muscle.CHEST).fresh)
        assertEquals("no trace of it a week later", emptyMap<Muscle, Recovery>(), after(24 * 7))
    }

    @Test
    fun itSaysWhenAMuscleIsReady() {
        save(workout(sets = 6))
        val now = after(5).getValue(Muscle.CHEST)
        val hours = java.time.Duration.between(end, now.readyAt).toHours()
        assertFalse(after(hours - 1).getValue(Muscle.CHEST).fresh)
        assertTrue(after(hours).getValue(Muscle.CHEST).fresh)
        assertEquals(end.toLocalDate() to MuscleSets(6, 0), now.lastDay to now.sets)
    }

    @Test
    fun moreSetsTakeLongerAndHelpersLess() {
        save(workout(sets = 10))
        val muscles = after(30)
        assertTrue(muscles.getValue(Muscle.CHEST).share < muscles.getValue(Muscle.TRICEPS).share)
        assertTrue(muscles.getValue(Muscle.TRICEPS).readyAt!! < muscles.getValue(Muscle.CHEST).readyAt)
        assertTrue("still not fresh on the third day", !after(60).getValue(Muscle.CHEST).fresh)
    }

    @Test
    fun workoutsAddUpButNeverGoBelowNothing() {
        save(workout(sets = 4, hoursEarlier = 24), workout(sets = 4))
        assertTrue(after(0).getValue(Muscle.CHEST).share < 0.5)
        save(workout(sets = 60))
        assertEquals(0.0, after(0).getValue(Muscle.CHEST).share, 0.0)
        assertTrue("it always ends", after(0).getValue(Muscle.CHEST).readyAt!! <= end.plusHours(84))
    }

    /** The phone's clock was set back after a workout. */
    @Test
    fun aWorkoutFromTheFutureIsNoProblem() {
        save(workout(sets = 5))
        assertFalse(after(-10).getValue(Muscle.CHEST).fresh)
    }

    @Test
    fun onlyFinishedLiftingCounts() {
        save(workout(sets = 5, ended = false), workout(sets = 1, exercise = run))
        assertEquals(emptyMap<Muscle, Recovery>(), after(1))
    }
}
