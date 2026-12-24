package com.thelab.food.log

import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.staticCompositionLocalOf
import com.thelab.core.data.Day
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime

/** Where new food goes in the log. A `null` [day] is today and a `null` [hour] is the time of saving. */
@Serializable
data class Slot(val day: Day? = null, val hour: Int? = null) {
    companion object {
        val Saver = listSaver<Slot, Any?>(
            save = { listOf(it.day?.toString(), it.hour) },
            restore = { Slot((it[0] as String?)?.let(LocalDate::parse), it[1] as Int?) },
        )
    }
}

/** Whether "now" makes sense for this day: today, or yesterday while it is still late at night. */
fun Slot.canBeNow(now: ZonedDateTime): Boolean {
    val today = now.toLocalDate()
    return day == null || day == today || (day == today.minusDays(1) && now.hour < LATE_NIGHT_ENDS)
}

/** The day and the moment that a [Slot] means right now. */
data class LogTime(val day: LocalDate, val at: OffsetDateTime)

fun Slot.at(now: ZonedDateTime): LogTime {
    val day = day ?: now.toLocalDate()
    // Eaten after midnight but counted toward yesterday: keep the real time, so that it comes last in that day.
    if (hour == null && canBeNow(now)) return LogTime(day, now.toOffsetDateTime())
    val time = hour?.let { LocalTime.of(it, 0) } ?: now.toLocalTime()
    return LogTime(day, day.atTime(time).atZone(now.zone).toOffsetDateTime())
}

/** The same time of day on another day. A snack after midnight stays after midnight. */
fun OffsetDateTime.moved(from: LocalDate, to: LocalDate, now: ZonedDateTime): OffsetDateTime =
    if (from == to) this else toLocalDateTime().plusDays(to.toEpochDay() - from.toEpochDay()).atZone(now.zone).toOffsetDateTime()

private const val LATE_NIGHT_ENDS = 4

/** The phone's clock. Tests replace it to choose the time. */
val LocalNow = staticCompositionLocalOf<() -> ZonedDateTime> { ZonedDateTime::now }
