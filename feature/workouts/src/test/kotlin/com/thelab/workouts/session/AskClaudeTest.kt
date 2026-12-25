package com.thelab.workouts.session

import com.thelab.core.data.SetType
import com.thelab.core.data.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AskClaudeTest {
    private val today = AT.toLocalDate()

    @Test
    fun whatIsSharedMatchesTheScreenAndLeavesNotesOut() {
        val bench = anExercise(
            "bench", BENCH,
            aSet("1", 40_000, 10, AT, SetType.WARM_UP), aSet("2", 80_000, 9, AT, plan = EIGHT_TO_TWELVE).copy(rirTenths = 15), aSet("3", 80_000, 9, plan = EIGHT_TO_TWELVE),
        ).copy(note = "A private note")
        val workout = aWorkout(bench, anExercise("pull", PULL_UP, aSet("4", null, 8))).copy(note = "Another private note")
        val lastTimes = mapOf("exercise-bench" to LastTime(today.minusDays(3), listOf(aSet("5", 80_000, 8, AT), aSet("6", 80_000, 7, AT))))
        assertEquals(
            """
            From The Lab, the app I track my food, weight, workouts and habits in. These are the numbers for my question.

            My workout Example on Sat, Apr 5, 2031, still going on: 2 of 4 sets done

            Bench press
            Plan: 8–12 reps · 2 in reserve
            Last time, Apr 2: 80 kg × 8, 7
            - warm-up 1: 40 kg × 10
            - 80 kg × 9, 1.5 in reserve

            Pull-up
            - No sets done
            """.trimIndent(),
            askAbout(workout, lastTimes, WeightUnit.KG, today),
        )
    }

    @Test
    fun anEmptyWorkoutHasNothingToShare() = assertNull(askAbout(aWorkout(), emptyMap(), WeightUnit.KG, today))
}
