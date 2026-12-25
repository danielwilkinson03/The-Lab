package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
class UsualTimesTest {
    private val today = LocalDate.of(2031, 4, 5)

    private fun now(clock: String) = ZonedDateTime.of(today, LocalTime.parse(clock), ZoneOffset.UTC)

    private fun days(count: Long) = (1..count).map(today::minusDays)

    private fun daily(clock: String, count: Long = 30) = days(count).associateWith { LocalTime.parse(clock) }

    @Test
    fun itFitsAroundItsTimeAndNotLongBeforeOrAfter() {
        fun fit(clock: String, late: Double = 0.0) = usualTime(daily("07:00"), days(30), now(clock), late = late)!!.fit
        assertEquals(1.0, fit("06:40"), 0.001)
        assertEquals(1.0, fit("08:00"), 0.001)
        assertEquals(0.5, fit("05:45"), 0.001)
        assertEquals(0.0, fit("04:00"), 0.001)
        assertEquals(0.0, fit("12:00"), 0.001)
        assertEquals("a late habit can still be done", 0.25, fit("22:00", late = 0.25), 0.001)
    }

    @Test
    fun daysWithoutItMakeItLessLikely() {
        val everyOther = daily("07:00").filterKeys { it.toEpochDay() % 2 == 0L }
        assertEquals(0.5, usualTime(everyOther, days(30), now("07:00"))!!.fit, 0.05)
        assertTrue("stopped weeks ago", usualTime(mapOf(today.minusDays(40) to LocalTime.of(7, 0)), days(40), now("07:00"))!!.fit < 0.05)
    }

    @Test
    fun aNewRoutineTakesOverInAFewWeeks() {
        val moved = days(56).associateWith { if (it >= today.minusDays(15)) LocalTime.of(18, 0) else LocalTime.of(6, 0) }
        assertEquals(LocalTime.of(18, 0), usualTime(moved, moved.keys, now("18:00"))!!.at)
        val justMoved = days(56).associateWith { if (it >= today.minusDays(3)) LocalTime.of(18, 0) else LocalTime.of(6, 0) }
        assertEquals(LocalTime.of(6, 0), usualTime(justMoved, justMoved.keys, now("18:00"))!!.at)
    }

    @Test
    fun theFirstGuessCountsOnlyUntilThereIsAHistory() {
        val guess = LocalTime.of(17, 0)
        assertEquals(UsualTime(1.0, guess, learned = false), usualTime(emptyMap(), emptyList(), now("17:00"), guess))
        val learned = usualTime(daily("06:00"), days(30), now("06:00"), guess)!!
        assertEquals(LocalTime.of(6, 0), learned.at)
        assertTrue("was ${learned.fit}", learned.learned && learned.fit > 0.9)
        assertNull(usualTime(emptyMap(), days(30), now("17:00")))
        assertNull("what was done today says nothing about the usual time", usualTime(mapOf(today to guess), emptyList(), now("17:00")))
    }

    @Test
    fun habitTimesComeFromTheTickAndNotFromDaysFilledInLater() {
        var clock = now("21:10").minusDays(1)
        val store = LabStore(RuntimeEnvironment.getApplication()) { clock.toInstant().toEpochMilli() }
        val yesterday = today.minusDays(1)
        val times = runBlocking {
            store.edit {
                saveHabit(Habit(today.minusDays(9), "stretch-1", "Stretch", DayOfWeek.entries.toList(), null))
                saveHabit(Habit(today.minusDays(9), "water-001", "Water", DayOfWeek.entries.toList(), null, goal = HabitGoal(8, "glasses", 1)))
                setHabitDone("stretch-1", yesterday, true)
                setHabitDone("stretch-1", yesterday.minusDays(1), true)
                addToHabit("water-001", yesterday, 1)
            }
            clock = clock.plusHours(2)
            store.edit { addToHabit("water-001", yesterday, 1) }
            store.read { habitTimes(today.minusDays(9), today, ZoneOffset.UTC) }
        }
        assertEquals(mapOf("stretch-1" to mapOf(yesterday to LocalTime.of(21, 10)), "water-001" to mapOf(yesterday to LocalTime.of(23, 10))), times)
    }
}
