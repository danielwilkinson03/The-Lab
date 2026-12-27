package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.DayOfWeek
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class CalendarsTest {
    private val store = LabStore(app)
    private val today = day("2031-04-05") // A Saturday.
    private val id = "habit-0001"

    init {
        edit { set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY)) }
    }

    private fun <T> edit(block: Editor.() -> T) = runBlocking { store.edit(block) }

    private fun <T> read(block: Reader.() -> T) = runBlocking { store.read(block) }

    private fun ago(days: Long) = today.minusDays(days)

    private fun eat(vararg daysAgo: Long) = edit { daysAgo.forEach { add(FOOD_ENTRY, oats("${ago(it)}")) } }

    private fun mark(daysAgo: Long, status: NutritionDay.Status) = edit { set(NUTRITION_DAY, NutritionDay(ago(daysAgo), status)) }

    private fun weigh(vararg daysAgo: Long) = edit { daysAgo.forEach { add(WEIGH_IN, WeighIn(ago(it), ago(it).atTime(7, 0).atOffset(AT.offset), 80_000)) } }

    private fun workout(on: LocalDate, ended: Boolean = true, done: Boolean = true) = edit {
        val at = on.atTime(18, 0).atOffset(AT.offset)
        val press = Exercise("Example press", Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
        val set = WorkoutSet("set-0001", SetType.WORKING, null, at.takeIf { done }, 80_000, 8, null, null, null)
        // The note tries to look like a set that was done.
        add(WORKOUT, Workout(on, at, at.plusHours(1).takeIf { ended }, "Example", null, null, null, "\"done_at\":\"now\"", listOf(WorkoutExercise("exercise-1", null, "example-press", press, null, null, null, listOf(set)))))
    }

    private fun habit(from: LocalDate, weekdays: List<DayOfWeek>? = DayOfWeek.entries.toList(), times: Int? = null) = Habit(from, id, "Example", weekdays, times, null, false)

    private fun habitCalendar(vararg daysAgo: Long): DayCalendar {
        edit { daysAgo.forEach { setHabitDone(id, ago(it), true) } }
        return read { habit(id, today)!!.calendar(WeekStart.MONDAY) }
    }

    @Test
    fun nothingLoggedIsAnEmptyCalendar() {
        for (calendar in read { listOf(foodCalendar(today), weighInCalendar(today), workoutCalendar(today)) }) {
            assertEquals(emptyMap<LocalDate, DayMark>(), calendar.marks)
            assertEquals(0, calendar.streak.current + calendar.streak.longest + calendar.total + calendar.possible(ago(30), today))
            assertNull(calendar.since)
        }
    }

    @Test
    fun foodDaysAreMarkedLikeEverywhereElse() {
        eat(9, 8, 8, 6, 5, 3, 2, 1)
        mark(9, NutritionDay.Status.PARTIAL)
        mark(5, NutritionDay.Status.PARTIAL)
        mark(4, NutritionDay.Status.FASTED)
        mark(7, NutritionDay.Status.COMPLETE) // Without food, still nothing logged.
        val (calendar, days) = read { foodCalendar(today) to foodDays(ago(12), today) }
        for (day in days) {
            val expected = when (day.status) {
                DayStatus.LOGGED, DayStatus.FASTED -> DayMark.DONE
                DayStatus.PARTIAL -> DayMark.PART
                DayStatus.MISSING -> null
            }
            assertEquals("${day.day}", expected, calendar.marks[day.day])
        }
        assertEquals("the partial day neither adds nor ends, and today isn't over", Streak(5, 5, false), calendar.streak)
        assertEquals(6, calendar.total)
        assertEquals("counts from the first day ever", 10, calendar.possible(ago(30), today.plusDays(20)))
    }

    @Test
    fun aMissedDayEndsAStreakButADayOnHoldDoesNot() {
        weigh(9, 8, 7, 6, 4, 3, 0)
        assertEquals(Streak(1, 4, false), read { weighInCalendar(today) }.streak)
        edit { add(LIFE_PAUSE, LifePause(ago(2), ago(1), LifePause.Reason.TRAVELING, null)) }
        assertEquals(Streak(3, 4, false), read { weighInCalendar(today) }.streak)
    }

    @Test
    fun workoutsCountInWeeks() {
        // Weeks start on Monday, so this one began 5 days ago.
        for (n in listOf(33L, 19L, 17L, 10L)) workout(ago(n))
        workout(ago(3), ended = false)
        workout(ago(2), done = false)
        val calendar = read { workoutCalendar(today) }
        assertEquals("only finished ones with a set", setOf(ago(33), ago(19), ago(17), ago(10)), calendar.marks.keys)
        assertEquals("a week without one ended the first, and this week isn't over", Streak(2, 2, true), calendar.streak)
        workout(today)
        assertEquals(3, read { workoutCalendar(today) }.streak.current)
        assertEquals("opens the one from that day", ago(10), read { get(WORKOUT, workoutCalendar(today).ids.getValue(ago(10)))!!.data.day })
    }

    @Test
    fun aHabitOnlyBreaksOnPlannedDays() {
        // Wednesdays and Saturdays: 0, 3, 7, 10, 14 and 17 days ago.
        edit { saveHabit(habit(ago(17), listOf(DayOfWeek.WEDNESDAY, DayOfWeek.SATURDAY))) }
        val calendar = habitCalendar(17, 14, 7, 5, 3)
        assertEquals(DayMark.MISSED, calendar.marks[ago(10)])
        assertEquals("the extra day counts", Streak(3, 3, false), calendar.streak)
        assertEquals("a missed day isn't a start", ago(17), calendar.since)
        assertEquals(5, calendar.total)
    }

    @Test
    fun aHabitForTimesAWeekCountsWeeks() {
        edit { saveHabit(habit(ago(30), null, 2)) }
        // The weeks began 26, 19, 12 and 5 days ago.
        assertEquals("one time was short", Streak(1, 1, true), habitCalendar(25, 24, 18, 11, 10, 9, 4).streak)
        assertEquals("this week is short too, but not over", Streak(3, 3, true), habitCalendar(17).streak)
        assertEquals(Streak(4, 4, true), habitCalendar(3).streak)
    }

    @Test
    fun aPartOfAnAmountIsFadedAndMissed() {
        edit {
            saveHabit(habit(ago(5)).copy(goal = HabitGoal(8, "glasses")))
            setHabitAmount(id, ago(2), 8)
            setHabitAmount(id, ago(1), 3)
        }
        val calendar = habitCalendar()
        assertEquals(listOf(DayMark.MISSED, DayMark.DONE, DayMark.PART, null), listOf(3L, 2, 1, 0).map { calendar.marks[ago(it)] })
        assertEquals("a part doesn't reach the goal, so it ends the streak", Streak(0, 1, false), calendar.streak)
    }
}
