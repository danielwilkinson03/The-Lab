package com.thelab.core.ui

import java.time.LocalDate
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
