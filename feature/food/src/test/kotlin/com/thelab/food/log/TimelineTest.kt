package com.thelab.food.log

import com.thelab.food.plan.PlannedMeal
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class TimelineTest {
    private fun hours(vararg at: String, now: String = "16:05", planned: List<PlannedMeal> = emptyList(), emptyHours: Boolean = true) =
        timeline(TODAY, at.map { oats(0, it) }.records(), planned, time(now).toLocalDateTime(), emptyHours)

    @Test
    fun everyHourOfAnOrdinaryDayIsThere() {
        assertEquals((6..22).toList(), hours().map { it.start.hour })
        val day = hours("12:31", "12:05", "07:50")
        assertEquals((6..22).toList(), day.map { it.start.hour })
        assertEquals(listOf(7, 12), day.filter { !it.isEmpty }.map { it.start.hour })
        assertEquals(listOf("12:05", "12:31"), day.single { it.start.hour == 12 }.eaten.map { it.data.at.toLocalTime().toString() })
    }

    @Test
    fun foodAndTheTimeNowStretchTheDay() {
        assertEquals((4..22).toList(), hours("04:30").map { it.start.hour })
        assertEquals((6..23).toList(), hours(now = "23:10").map { it.start.hour })
        assertEquals((6..22).toList(), timeline(TODAY.minusDays(1), emptyList(), emptyList(), time("03:00").toLocalDateTime(), true).map { it.start.hour })
    }

    @Test
    fun foodAfterMidnightComesLast() {
        val late = oats(0, "07:00").copy(at = time("00:30", TODAY.plusDays(1)).toOffsetDateTime())
        val hours = timeline(TODAY, listOf(late, oats(0, "07:50")).records(), emptyList(), time("16:05").toLocalDateTime(), true)
        assertEquals((6..22).toList() + 0, hours.map { it.start.hour })
        assertEquals(LocalDateTime.parse("2031-04-06T00:00"), hours.last().start)
    }

    @Test
    fun withoutEmptyHoursOnlyFoodIsLeft() {
        val plan = PlannedMeal(TODAY, 19, listOf(rice(0, "19:15")).records())
        val hours = hours("19:40", "07:50", planned = listOf(plan), emptyHours = false)
        assertEquals(listOf(7, 19), hours.map { it.start.hour })
        assertEquals(1 to listOf(plan), hours.last().let { it.eaten.size to it.planned })
        assertEquals(emptyList<TimelineHour>(), hours(emptyHours = false))
    }
}
