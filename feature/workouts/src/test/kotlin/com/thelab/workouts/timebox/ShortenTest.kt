package com.thelab.workouts.timebox

import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Muscle
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.Workout
import com.thelab.workouts.session.AT
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.anExercise
import com.thelab.workouts.session.tick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortenTest {
    private val pace = Pace({ it.restS ?: 120 })
    private val row = Exercise("Cable row", Muscle.UPPER_BACK, listOf(Muscle.BICEPS), Equipment.CABLE, Tracking.WEIGHT_REPS)
    private val pullUp = Exercise("Pull-up", Muscle.LATS, listOf(Muscle.BICEPS), Equipment.BODYWEIGHT, Tracking.BODYWEIGHT_REPS)
    private val curl = Exercise("Curl", Muscle.BICEPS, listOf(Muscle.FOREARMS), Equipment.DUMBBELL, Tracking.WEIGHT_REPS)
    private val pushdown = Exercise("Pushdown", Muscle.TRICEPS, emptyList(), Equipment.CABLE, Tracking.WEIGHT_REPS)
    private val raise = Exercise("Lateral raise", Muscle.SIDE_DELTS, listOf(Muscle.TRAPS), Equipment.DUMBBELL, Tracking.WEIGHT_REPS)

    private fun sets(id: String, count: Int) = Array(count) { aSet("$id$it", 50_000, 10) }
    private val workout = aWorkout(
        anExercise("bench", BENCH, *sets("b", 3)),
        anExercise("row", row, *sets("r", 3)),
        anExercise("pull", pullUp, *sets("p", 3)),
        anExercise("curl", curl, *sets("c", 3)),
        anExercise("push", pushdown, *sets("t", 3)),
        anExercise("raise", raise, *sets("l", 3)),
    )

    private fun Workout.within(minutes: Int, vararg refused: String) = shortened(minutes * 60L, pace, refused.toSet())
    private fun Shortened.on() = shortcuts.filter { it.isOn }.map { it.text }
    private fun Workout.counts() = exercises.associate { it.id.removePrefix("exercise-") to it.sets.size }

    @Test
    fun theTimeIsSetsAndRests() {
        assertEquals("three sets of 55 s and two rests of 120 s", 3 * 55L + 2 * 120, pace.secondsLeft(aWorkout(workout.exercises[0])))
        assertEquals("the next exercise takes a rest and some setting up", 6 * 55L + 5 * 120 + 60, pace.secondsLeft(aWorkout(workout.exercises[0], workout.exercises[1])))
        assertEquals("only what is left counts", 2 * 55L + 120, pace.secondsLeft(aWorkout(workout.exercises[0]).tick("set-b0-00", AT)))
        assertEquals(2 * (3 * 55L + 2 * 120), Pace({ 120 }, factor = 2.0).secondsLeft(aWorkout(workout.exercises[0])))
        assertEquals(0, pace.minutesLeft(aWorkout()))
    }

    @Test
    fun theFirstLiftForEachLargeMuscleIsAMainLift() {
        assertEquals(listOf("Bench press", "Cable row", "Pull-up"), workout.mainLifts().map { it.exercise.name })
        assertEquals("without any, it is the first", listOf("Curl"), aWorkout(workout.exercises[3], workout.exercises[4]).mainLifts().map { it.exercise.name })
    }

    @Test
    fun nothingChangesWhenItFits() {
        val short = workout.within(90)
        assertEquals(workout, short.workout)
        assertFalse(short.isShorter)
    }

    /** The example the owner agreed to: the main lifts stay, and curls and pushdowns are paired up. */
    @Test
    fun smallExercisesArePairedFirst() {
        val short = workout.within(50)
        assertEquals(listOf("Take turns: Curl and Pushdown"), short.on())
        assertEquals(workout.counts(), short.workout.counts())
        assertTrue(short.workout.exercises[3].superset != null && short.workout.exercises[3].superset == short.workout.exercises[4].superset)
    }

    @Test
    fun aShorterTimeNeverTakesMoreThanItSaysAndKeepsTheMainLifts() {
        val full = pace.minutesLeft(workout)
        for (minutes in 1..full) {
            val short = workout.within(minutes)
            val left = pace.minutesLeft(short.workout)
            assertTrue("$left min for $minutes", left <= minutes || short.workout.counts() == mapOf("bench" to 1, "row" to 1, "pull" to 1))
            assertTrue(short.workout.counts().keys.containsAll(listOf("bench", "row", "pull")))
            val small = short.workout.counts().keys - setOf("bench", "row", "pull")
            if (small.isNotEmpty()) assertEquals("main sets go last, at $minutes min", listOf(3, 3, 3), listOf("bench", "row", "pull").map { short.workout.counts()[it] })
        }
    }

    @Test
    fun whatTheOwnerTurnsDownStays() {
        val short = workout.within(50, "pair exercise-curl exercise-push")
        assertTrue(pace.minutesLeft(short.workout) <= 50)
        assertTrue(short.shortcuts.any { it.text == "Take turns: Curl and Pushdown" && !it.isOn })
        val curls = workout.within(25, "sets exercise-curl")
        assertEquals(3, curls.workout.counts()["curl"])
    }

    @Test
    fun setsThatWereDoneStay() {
        val going = listOf("b0", "b1", "b2", "c0").fold(workout) { now, id -> now.tick("set-$id-00", AT) }
        val short = going.within(1)
        assertEquals(going.exercises[0], short.workout.exercises[0])
        assertEquals(listOf(going.exercises[3].sets[0]), short.workout.exercises.single { it.id == "exercise-curl" }.sets)
        assertTrue("Stop Curl after 1 set" in short.on())
    }

    @Test
    fun theHeaviestSetsStayWithTheirDropSets() {
        val fives = listOf(650L, 750L, 850L).mapIndexed { i, percent -> aSet("b$i", 50_000 + i * 10_000L, 5, plan = PlannedSet(repsMin = 5, percentTenths = percent)) }
        val drop = aSet("d1", 40_000, 8, type = SetType.DROP)
        val short = aWorkout(anExercise("bench", BENCH, *fives.toTypedArray(), drop)).within(1).workout
        assertEquals(listOf("set-b2-00", "set-d1-00"), short.exercises.single().sets.map { it.id })
        val equal = aWorkout(anExercise("bench", BENCH, *sets("b", 2), drop)).within(1).workout
        assertEquals("the last of equal sets goes, and its drop set too", listOf("set-b0-00"), equal.exercises.single().sets.map { it.id })
    }

    @Test
    fun twoExercisesWithPlatesOrTheSameMuscleAreNotPaired() {
        fun paired(one: Exercise, other: Exercise) = aWorkout(workout.exercises[0], anExercise("one", one, *sets("x", 3)), anExercise("two", other, *sets("y", 3)))
            .within(22).on().any { it.startsWith("Take turns") }
        assertTrue(paired(curl, pushdown))
        assertFalse(paired(curl.copy(equipment = Equipment.BARBELL), pushdown.copy(equipment = Equipment.SMITH_MACHINE)))
        assertFalse(paired(curl, curl.copy(name = "Hammer curl")))
    }
}
