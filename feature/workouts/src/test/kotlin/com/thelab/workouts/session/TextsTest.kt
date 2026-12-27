package com.thelab.workouts.session

import org.junit.Assert.assertNull
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.Exercise
import com.thelab.core.data.Equipment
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
    fun lastTimeRepeatsAWeightOnlyWhenItChanges() {
        val sets = listOf(set.copy(weightG = 80_000, reps = 10), set.copy(weightG = 80_000, reps = 9), set.copy(weightG = 75_000, reps = 9))
        val today = AT.toLocalDate()
        assertEquals("Last time, Apr 2: 80 kg × 10, 9, 75 kg × 9", LastTime(today.minusDays(3), sets).text(Tracking.WEIGHT_REPS, WeightUnit.KG, today))
    }

    @Test
    fun cardioShowsItsSpeedAndWhatTheMachineWasSetTo() {
        val run = set.copy(seconds = 1_800, distanceCm = 482_803, inclineTenths = 25)
        assertEquals("3 mi in 30:00 · 2.5% incline", run.text(Tracking.DISTANCE_TIME, WeightUnit.LB))
        assertEquals("6 mph · 10:00 per mi", run.speedText(WeightUnit.LB))
        assertEquals("9.7 km/h · 6:13 per km", run.speedText(WeightUnit.KG))
        assertEquals("20:00 · level 8", set.copy(seconds = 1_200, levelTenths = 80).text(Tracking.TIME, WeightUnit.LB))
        assertEquals("a rower counts in meters everywhere", "2000 m in 8:00", set.copy(seconds = 480, distanceCm = 200_000).text(Tracking.DISTANCE_TIME, WeightUnit.LB))
        assertNull(set.copy(seconds = 1_800).speedText(WeightUnit.LB))
        assertNull(set.copy(distanceCm = 482_803).speedText(WeightUnit.LB))
        assertEquals("no pace for a break of hours", "0.1 mph", set.copy(seconds = 36_000, distanceCm = 160_934).speedText(WeightUnit.LB))
    }

    @Test
    fun anExerciseAsksOnlyForWhatItHas() {
        fun fields(id: String, exercise: Exercise) = WorkoutExercise("exercise-1", null, id, exercise, null, null, null, listOf(set)).fieldsOf(set)
        val time = listOf(SetField.MINUTES, SetField.SECONDS)
        assertEquals(time + SetField.DISTANCE + SetField.INCLINE, fields("std-treadmill-run", RUN))
        assertEquals(time + SetField.DISTANCE + SetField.LEVEL + SetField.INCLINE, fields("made-up-bike", RUN))
        assertEquals(time, fields("made-up-dance", RUN.copy(equipment = Equipment.BODYWEIGHT, tracking = Tracking.TIME)))
        assertEquals(listOf(SetField.WEIGHT, SetField.REPS), fields("made-up-bench", BENCH))
    }
}
