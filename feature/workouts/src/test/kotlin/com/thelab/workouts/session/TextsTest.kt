package com.thelab.workouts.session

import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Test

class TextsTest {
    private val set = aSet("1")

    @Test
    fun setsReadLikePeopleSayThem() {
        assertEquals("61.25 kg × 8", set.copy(weightG = 61_250, reps = 8).text(Tracking.WEIGHT_REPS, WeightUnit.KG))
        assertEquals("135 lb × 5", set.copy(weightG = 61_235, reps = 5).text(Tracking.WEIGHT_REPS, WeightUnit.LB))
        assertEquals("12 reps", set.copy(reps = 12).text(Tracking.BODYWEIGHT_REPS, WeightUnit.KG))
        assertEquals("−20 kg × 6", set.copy(weightG = -20_000, reps = 6).text(Tracking.BODYWEIGHT_REPS, WeightUnit.KG))
        assertEquals("+10 kg × 5", set.copy(weightG = 10_000, reps = 5).text(Tracking.BODYWEIGHT_REPS, WeightUnit.KG))
        assertEquals("1:30", set.copy(seconds = 90).text(Tracking.TIME, WeightUnit.KG))
        assertEquals("40 kg × 40 m", set.copy(weightG = 40_000, distanceCm = 4_000).text(Tracking.DISTANCE_TIME, WeightUnit.KG))
        assertEquals("3.1 mi in 25:00", set.copy(distanceCm = 498_897, seconds = 1_500).text(Tracking.DISTANCE_TIME, WeightUnit.LB))
    }

    @Test
    fun plansReadLikePeopleWriteThem() {
        assertEquals("8–12 reps, 2 in reserve", EIGHT_TO_TWELVE.aim(WeightUnit.KG))
        assertEquals("82.5%, 5 or more reps", PlannedSet(repsMin = 5, percentTenths = 825).aim(WeightUnit.KG))
        assertEquals("5 reps", PlannedSet(repsMin = 5, repsMax = 5).aim(WeightUnit.KG))
        assertEquals(null, PlannedSet().aim(WeightUnit.KG))
    }

    @Test
    fun lastTimeRepeatsAWeightOnlyWhenItChanges() {
        val sets = listOf(set.copy(weightG = 80_000, reps = 10), set.copy(weightG = 80_000, reps = 9), set.copy(weightG = 75_000, reps = 9))
        val today = AT.toLocalDate()
        assertEquals("Last time, Apr 2: 80 kg × 10, 9, 75 kg × 9", LastTime(today.minusDays(3), sets).text(Tracking.WEIGHT_REPS, WeightUnit.KG, today))
    }
}
