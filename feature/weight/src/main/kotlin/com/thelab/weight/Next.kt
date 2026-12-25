package com.thelab.weight

import androidx.compose.runtime.Composable
import com.thelab.core.NextStep
import com.thelab.core.NextSteps
import com.thelab.core.Navigator
import com.thelab.core.data.USUAL_DAYS
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.daysThrough
import com.thelab.core.data.usualTime
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.usuallyAround
import java.time.LocalTime
import java.time.ZonedDateTime

/** Weighing in, around the time that is usually done. Later in the day a weigh-in would say little, so it goes away. */
@Composable
internal fun weightNextSteps(navigator: Navigator, now: ZonedDateTime): NextSteps {
    val today = now.toLocalDate()
    val saved = rememberSaved(today) { between(WEIGH_IN, today.minusDays(USUAL_DAYS), today).map { it.data } }
    val weighIns = saved.value ?: return NextSteps(if (saved.unreadable) emptyList() else null)
    if (weighIns.isEmpty() || weighIns.any { it.day == today }) return NextSteps.NONE
    // Exactly noon is what a day that was filled in later gets, so it says nothing about the time.
    val times = weighIns.map { it.day to it.at.toLocalTime() }.filter { it.second != LocalTime.NOON }.toMap()
    val days = weighIns.first().day.daysThrough(today.minusDays(1)) - (weighIns.map { it.day } - times.keys).toSet()
    val time = usualTime(times, days, now) ?: return NextSteps.NONE
    return NextSteps(listOf(NextStep("weigh-in", "Weigh in", listOf(time.at.usuallyAround()), "Log weight", time.fit, time.at) { navigator.open(LogWeight(today.toString())) }))
}
