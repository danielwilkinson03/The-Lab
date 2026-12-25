package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Better times for reminders, from made-up habits ticked at made-up times. */
@RunWith(RobolectricTestRunner::class)
class HabitTimesTest {
    private var clock = LocalDateTime.of(2031, 4, 5, 6, 0)
    private var zone = ZoneId.of("America/Chicago")
    private val store = LabStore(app, clock = { clock.atZone(zone).toInstant().toEpochMilli() })
    private val today = day("2031-04-05")
    private val id = "habit-0001"
    private val stretch = Habit(today.minusDays(100), id, "Stretch", DayOfWeek.entries.toList(), null)

    private fun edit(at: LocalDateTime, block: Editor.() -> Unit) {
        clock = at
        runBlocking { store.edit(block) }
    }

    private fun setUp(reminder: String, habit: Habit = stretch, daysAgo: Long = 40) = edit(today.minusDays(daysAgo).atTime(12, 0)) {
        saveHabit(habit)
        setHabitReminder(id, LocalTime.parse(reminder))
    }

    /** One time a day, the last of them yesterday. */
    private fun ticks(vararg times: String, until: LocalDate = today.minusDays(1)) = times.forEachIndexed { n, time ->
        val day = until.minusDays(times.size - 1L - n)
        edit(day.atTime(LocalTime.parse(time))) { setHabitDone(id, day, true) }
    }

    private fun moves(on: LocalDate = today, since: LocalDate? = null) = runBlocking { store.read { reminderMoves(on, zone, since) } }

    private fun assertMove(from: String, to: String, near: Int, of: Int) = moves().single().let {
        assertEquals(listOf(LocalTime.parse(from), LocalTime.parse(to), near, of), listOf(it.from, it.to, it.near, it.of))
    }

    @Test
    fun movesTowardTheUsualTime() {
        setUp("21:00")
        ticks("07:12", "07:05", "07:20", "11:30")
        assertTrue("four times could be chance", moves().isEmpty())
        ticks("07:12", "07:05", "07:20", "11:30", "07:08", until = today.minusDays(1))
        assertMove("21:00", "07:10", 4, 5)
    }

    @Test
    fun daysOnHoldSayNothingAboutTheUsualTime() {
        setUp("21:00")
        ticks("07:12", "07:05", "07:20", "07:10", "07:08")
        assertEquals(1, moves().size)
        edit(today.minusDays(1).atTime(12, 0)) { startLifePause(LifePause.Reason.TRAVELING, today.minusDays(1)) }
        assertTrue("nothing moves while on hold", moves().isEmpty())
        edit(today.atTime(5, 0)) { endLifePause(today) }
        assertTrue("and that day doesn't count, which leaves four", moves().isEmpty())
    }

    @Test
    fun onlyTheLastTenTimesCount() {
        setUp("21:00")
        ticks(*Array(12) { "20:55" }, *Array(10) { "07:00" })
        assertMove("21:00", "07:00", 10, 10)
    }

    @Test
    fun staysWithoutAClearPattern() {
        setUp("21:00")
        ticks("07:00", "12:00", "18:00", "07:10", "15:00", "22:00", "09:00")
        assertTrue(moves().isEmpty())
    }

    @Test
    fun aReminderThatIsCloseEnoughStays() {
        setUp("20:00")
        ticks("20:25", "20:30", "20:20", "20:28", "20:40")
        assertTrue("time to act on it", moves().isEmpty())
        ticks("19:50", "19:47", "19:50", "19:46", "19:50")
        assertTrue(moves().isEmpty())
    }

    @Test
    fun aLaterTimeMovesItLaterOnlyOnce() {
        setUp("18:00")
        ticks("19:00", "19:02", "19:00", "19:05", "19:00", until = today.minusDays(11))
        assertEquals(LocalTime.of(19, 0), moves(today.minusDays(10)).single().to)
        edit(today.minusDays(10).atTime(6, 0)) {
            doWhenAsked(REMINDER_TIMES, "Example", "Example.", AT.minusDays(10)) { setHabitReminder(id, LocalTime.of(19, 0)) }
        }
        assertTrue("only days since the change count", moves(today.minusDays(9)).isEmpty())
        ticks("20:00", "20:00", "20:00", "20:00", "20:00", "20:00")
        assertTrue("following the reminder must not push it on and on", moves().isEmpty())
        edit(today.minusDays(4).atTime(6, 0)) { setHabitReminder(id, LocalTime.of(18, 30)) }
        assertTrue(moves().isEmpty())
        ticks("20:00", "20:00", "20:00", "20:00", "20:00", until = today.plusDays(4))
        assertEquals("the owner chose the time since", LocalTime.of(20, 0), moves(today.plusDays(5)).single().to)
    }

    @Test
    fun whatWasUndoneIsNotOfferedAgain() {
        setUp("21:00")
        ticks(*Array(6) { "07:00" }, until = today.minusDays(11))
        edit(today.minusDays(10).atTime(6, 0)) {
            doWhenAsked(REMINDER_TIMES, "Example", "Example.", AT.minusDays(10)) { setHabitReminder(id, LocalTime.of(7, 0)) }
        }
        edit(today.minusDays(10).atTime(7, 0)) { assertTrue(undoAutomatic(automaticChanges(today, 1).single().id, AT.minusDays(10))) }
        ticks(*Array(6) { "07:20" })
        assertTrue(moves().isEmpty())
        ticks(*Array(10) { "13:00" }, until = today.plusDays(9))
        assertEquals("another time is news", LocalTime.of(13, 0), runBlocking { store.read { reminderMoves(today.plusDays(10), zone) } }.single().to)
    }

    @Test
    fun daysFilledInLaterAndDaysTakenBackDoNotCount() {
        setUp("21:00")
        edit(today.minusDays(1).atTime(7, 0)) { for (n in 1L..9L) setHabitDone(id, today.minusDays(n), true) }
        assertTrue(moves().isEmpty())
        ticks("07:00", "07:00", "07:00", "07:00", "07:00", until = today.minusDays(10))
        assertEquals(6, moves().single().of)
        edit(today.atTime(6, 0)) { for (n in 1L..11L) setHabitDone(id, today.minusDays(n), false) }
        assertTrue(moves().isEmpty())
    }

    @Test
    fun ticksFromAnotherTimeZoneDoNotCount() {
        setUp("07:00")
        ticks("07:00", "07:00", "07:00", "07:00", "07:00", "07:00")
        zone = ZoneId.of("America/New_York")
        assertEquals("read by the wrong clock", LocalTime.of(8, 0), moves().single().to)
        assertTrue(moves(since = today).isEmpty())
        assertTrue(moves(since = today.minusDays(3)).isEmpty())
    }

    @Test
    fun anAmountCountsOnceItIsReached() {
        setUp("21:00", stretch.copy(goal = HabitGoal(3, "sets")))
        for (n in 1L..6L) {
            val day = today.minusDays(n)
            for (hour in listOf(8, 12) + if (n < 6) listOf(16) else emptyList()) edit(day.atTime(hour, 0)) { addToHabit(id, day, 1) }
        }
        assertMove("21:00", "16:00", 5, 5)
    }

    @Test
    fun habitsThatTickThemselvesGoByWhatWasLogged() {
        setUp("21:00", stretch.copy(auto = AutoTick.WEIGH_IN))
        for (n in 1L..5L) {
            val day = today.minusDays(n)
            // The second one of a day is no news.
            for (hour in listOf(7, 19)) edit(day.atTime(hour, 0)) { add(WEIGH_IN, WeighIn(day, day.atTime(hour, 0).atZone(zone).toOffsetDateTime(), 80_000)) }
        }
        assertMove("21:00", "07:00", 5, 5)
    }

    @Test
    fun aWorkoutCountsFromItsStart() {
        workoutsAt(17, 30)
        assertMove("21:00", "17:30", 5, 5)
    }

    @Test
    fun aWorkoutAtExactlyNoonHasNoKnownTime() {
        workoutsAt(12, 0)
        assertTrue(moves().isEmpty())
    }

    private fun workoutsAt(hour: Int, minute: Int) {
        setUp("21:00", stretch.copy(auto = AutoTick.WORKOUT))
        val press = Exercise("Example press", Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
        for (n in 1L..5L) {
            val day = today.minusDays(n)
            val at = day.atTime(hour, minute).atOffset(AT.offset)
            val set = WorkoutSet("set-0001", SetType.WORKING, null, at, 80_000, 8, null, null, null)
            edit(day.atTime(20, 0)) {
                add(WORKOUT, Workout(day, at, at.plusHours(1), "Example", null, null, null, null, listOf(WorkoutExercise("exercise-1", null, "example-press", press, null, null, null, listOf(set)))))
            }
        }
    }

    @Test
    fun saysNothingWhenOffOrPaused() {
        setUp("21:00")
        ticks("07:00", "07:00", "07:00", "07:00", "07:00")
        assertEquals(1, moves().size)
        edit(today.atTime(6, 0)) { setMode(REMINDER_TIMES, AutoMode.OFF) }
        assertTrue(moves().isEmpty())
        edit(today.atTime(6, 0)) {
            setMode(REMINDER_TIMES, AutoMode.ASK)
            saveHabit(stretch.copy(effectiveFrom = today, paused = true))
        }
        assertTrue(moves().isEmpty())
    }

    @Test
    fun knowsWhenAMoveWouldTouchTodaysReminder() {
        setUp("21:00")
        ticks("07:00", "07:00", "07:00", "07:00", "07:00")
        assertTrue("both are still to come", moves().single().leavesTodayAlone(LocalTime.of(6, 0)))
        assertFalse("today's would never come", moves().single().leavesTodayAlone(LocalTime.of(12, 0)))
        assertTrue("today's has come", moves().single().leavesTodayAlone(LocalTime.of(21, 0)))
        edit(today.atTime(12, 0)) { setHabitDone(id, today, true) }
        assertTrue("today needs none", moves().single().leavesTodayAlone(LocalTime.of(12, 0)))
    }
}
