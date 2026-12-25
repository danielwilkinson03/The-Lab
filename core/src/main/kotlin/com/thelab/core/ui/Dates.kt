package com.thelab.core.ui

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A past day, such as "Today", "Fri, Apr 4", or "Apr 4, 2030" in another year. */
fun LocalDate.text(today: LocalDate): String = when {
    this == today -> "Today"
    this == today.minusDays(1) -> "Yesterday"
    year == today.year -> format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US))
    else -> format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US))
}

/** Like [text], for the middle of a sentence. */
fun LocalDate.textWithin(today: LocalDate): String = text(today).let { if (this == today || this == today.minusDays(1)) it.lowercase() else it }

/** Such as "Usually around 7:15 AM", to the nearest quarter of an hour: the times it comes from are never exactly the same. */
fun LocalTime.usuallyAround(): String {
    val quarters = (toSecondOfDay() + 450) / 900 % 96
    return "Usually around ${LocalTime.of(quarters / 4, quarters % 4 * 15).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))}"
}
