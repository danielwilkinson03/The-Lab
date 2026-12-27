package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class EaseBackTest {
    private val store = LabStore(app)
    private val today = day("2031-06-02")

    private fun <T> read(block: Reader.() -> T): T = runBlocking { store.read(block) }
    private fun edit(block: Editor.() -> Unit) = runBlocking { store.edit(block) }
    private fun at(day: LocalDate) = day.atTime(18, 0).atOffset(AT.offset)

    private fun trained(on: LocalDate, done: Boolean = true) = edit {
        val set = WorkoutSet("set-$on", SetType.WORKING, null, at(on).takeIf { done }, 80_000, 8, null, null, null)
        val press = Exercise("Example press", Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
        add(WORKOUT, Workout(on, at(on), at(on).plusHours(1), "Example", null, null, null, null, listOf(WorkoutExercise("exercise-1", null, "example-press", press, null, null, null, listOf(set)))))
    }

    private fun start(on: LocalDate) = edit {
        val off = timeOff(on)!!
        doWhenAsked(EASE_BACK_IN, "Made-up title", "Made-up reason", at(on)) { startEasingBack(off, on) }
    }

    @Test
    fun twoWeeksOffAreABreakAndLongerOnesStartLighter() {
        assertNull("nothing to come back to", read { timeOff(today) })
        trained(today)
        for ((days, steps) in listOf(14L to 2, 27L to 2, 28L to 3, 56L to 4, 111L to 4, 112L to 6, 900L to 6)) {
            assertEquals(TimeOff(today, days, steps), read { timeOff(today.plusDays(days)) })
        }
        assertNull(read { timeOff(today.plusDays(13)) })
        assertNull("a clock that was wrong", read { timeOff(today.minusDays(30)) })
        trained(today.plusDays(10), done = false)
        assertEquals("a workout without a set is none", 20L, read { timeOff(today.plusDays(20)) }?.days)
    }

    @Test
    fun itIsAnsweredOnceForEachBreak() {
        trained(today.minusDays(30))
        edit { keepUsualWeights(timeOff(today)!!, today) }
        assertNull(read { timeOff(today.plusDays(40)) })
        assertNull(read { easeBack(today) })
        trained(today)
        assertEquals("the next one counts again", 14L, read { timeOff(today.plusDays(14)) }?.days)

        start(today.plusDays(14))
        assertNull(read { timeOff(today.plusDays(14)) })
        val back = read { easeBack(today.plusDays(27)) }!!.data
        assertEquals(EaseBack(today.plusDays(14), today.plusDays(27), today, 2), back)
        assertNull(read { easeBack(today.plusDays(28)) })
        assertEquals("never used, so it is asked again", 28L, read { timeOff(today.plusDays(28)) }?.days)
    }

    @Test
    fun aBreakOnTheWayBackCountsTogetherWithTheOneBefore() {
        trained(today.minusDays(30))
        start(today)
        trained(today)
        assertEquals(TimeOff(today.minusDays(30), 46, 3), read { timeOff(today.plusDays(16)) })
    }

    @Test
    fun stoppingKeepsTheDaysThatWereLighter() {
        trained(today.minusDays(30))
        start(today)
        edit { stopEasingBack(today) }
        assertEquals("never used", 0, read { easeBacks() }.single().steps)
        assertNull(read { timeOff(today) })

        trained(today)
        start(today.plusDays(14))
        trained(today.plusDays(15))
        edit { stopEasingBack(today.plusDays(17)) }
        assertEquals(today.plusDays(15), read { easeBacks() }.last().lastDay)
    }

    @Test
    fun undoWorksUntilItWasUsedAndIsNotAskedAgain() {
        trained(today.minusDays(30))
        start(today)
        val change = read { automaticChanges(today, 1, EASE_BACK_IN) }.single()
        assertTrue(change.canUndo)
        edit { undoAutomatic(change.id, at(today)) }
        assertEquals(emptyList<EaseBack>(), read { easeBacks() })
        assertNull(read { timeOff(today) })

        trained(today)
        start(today.plusDays(14))
        trained(today.plusDays(14))
        assertFalse(read { automaticChanges(today.plusDays(14), 1, EASE_BACK_IN) }.single().canUndo)
    }

    @Test
    fun itHappensByItselfOnlyWhenTheOwnerChoseThat() {
        trained(today.minusDays(30))
        val now = at(today)
        edit { easeBackByItself(now) { "Made-up title" to "Made-up reason" } }
        assertEquals("it asks first until then", 0, read { easeBacks() }.size)
        edit { setMode(EASE_BACK_IN, AutoMode.DO_IT) }
        repeat(2) { edit { easeBackByItself(now) { "Made-up title" to "Made-up reason" } } }
        assertEquals(3, read { easeBacks() }.single().steps)
        assertTrue(read { automaticChanges(today, 5) }.single().data.byItself)
    }

    @Test
    fun aRunDoesNotEndTimeOffFromLifting() {
        trained(today.minusDays(30))
        val run = Exercise("Example run", Muscle.QUADS, emptyList(), Equipment.BODYWEIGHT, Tracking.TIME, cardio = true)
        // More of them than are looked at first.
        for (i in 1L..12L) edit {
            val on = today.minusDays(i)
            val set = WorkoutSet("set-run-$i", SetType.WORKING, null, at(on), null, null, null, 1_800, null)
            add(WORKOUT, Workout(on, at(on), at(on).plusHours(1), "Example run", null, null, null, null, listOf(WorkoutExercise("exercise-run", null, "example-run", run, null, null, null, listOf(set)))))
        }
        assertEquals(30L, read { timeOff(today) }?.days)
    }
}
