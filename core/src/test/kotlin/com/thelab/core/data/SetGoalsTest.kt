package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SetGoalsTest {
    private val store = LabStore(app)
    private val today = day("2031-04-05")
    private val back = listOf(Muscle.LATS, Muscle.UPPER_BACK, Muscle.TRAPS, Muscle.LOWER_BACK)

    private fun save(vararg goals: SetGoal, workoutsAWeek: Int? = null, on: String = "2031-04-05") =
        runBlocking { store.edit { saveSetGoals(goals.toList(), workoutsAWeek, day(on)) } }

    @Test
    fun pastWeeksKeepTheGoalsTheyHad() = runBlocking {
        assertNull(store.read { setGoals(today) })
        save(SetGoal(listOf(Muscle.CHEST), 10), on = "2031-03-20")
        save(SetGoal(listOf(Muscle.CHEST), 14), workoutsAWeek = 4)
        assertNull("nothing was wanted before the first goals", store.read { setGoals(day("2031-03-19")) })
        assertEquals(10, store.read { setGoals(day("2031-04-04")) }!!.goals.single().sets)
        assertEquals(14, store.read { setGoals(today) }!!.goals.single().sets)
        assertEquals(4, store.read { setGoals(today) }!!.workoutsAWeek)
    }

    @Test
    fun theLastChangeOfADayCountsAndTheSameAgainSavesNothing() = runBlocking {
        save()
        assertEquals("no goals yet, and none asked for", 0, store.read { all(SET_GOALS) }.size)
        for (sets in listOf(10, 12, 12)) save(SetGoal(back, sets))
        assertEquals(2, store.read { all(SET_GOALS) }.size)
        save(SetGoal(back, 16), on = "2031-04-04") // After flying to an earlier time zone.
        assertEquals(16, store.read { setGoals(today) }!!.goals.single().sets)
        save()
        assertEquals("goals can be taken away again", emptyList<SetGoal>(), store.read { setGoals(today) }!!.goals)
    }

    @Test
    fun goalsThatMakeNoSenseAreRefused() {
        for (wrong in listOf(
            listOf(SetGoal(emptyList(), 5)), listOf(SetGoal(back, 0)), listOf(SetGoal(back, 101)),
            listOf(SetGoal(listOf(Muscle.ABS, Muscle.ABS), 5)), listOf(SetGoal(back, 5), SetGoal(back.reversed(), 6)),
        )) {
            assertThrows(IllegalArgumentException::class.java) { save(*wrong.toTypedArray()) }
        }
        assertThrows(IllegalArgumentException::class.java) { save(workoutsAWeek = 0) }
    }

    @Test
    fun aLargerAreaAddsUpItsMuscles() {
        val sets = mapOf(Muscle.LATS to MuscleSets(8, 3), Muscle.UPPER_BACK to MuscleSets(6, 8), Muscle.CHEST to MuscleSets(18, 0))
        val progress = listOf(SetGoal(back, 16), SetGoal(listOf(Muscle.CHEST), 15), SetGoal(listOf(Muscle.ABS), 4)).progress(sets)
        assertEquals("helping doesn't count", listOf(14, 18, 0), progress.map { it.sets })
        assertEquals(listOf(2, 0, 4), progress.map { it.short })
        assertEquals(listOf(0, 3, 0), progress.map { it.over })
    }
}
