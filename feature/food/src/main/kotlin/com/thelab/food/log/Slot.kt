package com.thelab.food.log

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.thelab.core.data.Day
import com.thelab.core.isShown
import com.thelab.food.plan.PLAN_PART
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime

/**
 * Where new food goes in the log. A `null` [day] is today and a `null` [hour] is the time of saving.
 *
 * @property plan puts it in the plan instead, for later today. A day that hasn't come yet is always a plan: see [isPlan].
 */
@Serializable
data class Slot(val day: Day? = null, val hour: Int? = null, val plan: Boolean = false) {
    companion object {
        val Saver = listSaver<Slot, Any?>(
            save = { listOf(it.day?.toString(), it.hour, it.plan) },
            restore = { Slot((it[0] as String?)?.let(LocalDate::parse), it[1] as Int?, it.getOrNull(2) == true) },
        )
    }
}

/** Whether food added here is planned instead of eaten. Without the meal plan, food can only be logged. */
@Composable
fun Slot.isPlan(): Boolean {
    val today = rememberNow().toLocalDate()
    return isShown(PLAN_PART) && (plan || (day != null && day > today))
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

/** Until this hour, food can still count toward the day before. */
const val LATE_NIGHT_ENDS = 4

/** The time now, for showing. It moves on every minute and when the app comes back, so a page left open overnight is right. */
@Composable
fun rememberNow(): ZonedDateTime {
    val clock = LocalNow.current
    var now by remember(clock) { mutableStateOf(clock()) }
    LifecycleResumeEffect(clock) {
        now = clock()
        onPauseOrDispose {}
    }
    LaunchedEffect(clock) {
        while (true) {
            delay(60_000L - clock().second * 1000)
            now = clock()
        }
    }
    return now
}

/** The phone's clock, for saving. Tests replace it to choose the time. */
val LocalNow = staticCompositionLocalOf<() -> ZonedDateTime> { ZonedDateTime::now }
