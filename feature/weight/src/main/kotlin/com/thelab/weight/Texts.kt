package com.thelab.weight

import com.thelab.core.data.WeightUnit
import com.thelab.core.data.shown
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Such as "174.2 lb". */
internal fun WeightUnit.text(grams: Long) = "${shown(grams).toPlainString()} ${name.lowercase()}"

/** Such as "+0.4 lb". */
internal fun WeightUnit.changeText(grams: Long): String {
    val change = shown(grams)
    val sign = if (change.signum() > 0) "+" else if (change.signum() < 0) "−" else ""
    return "$sign${change.abs().toPlainString()} ${name.lowercase()}"
}

/** Like [text], for the middle of a sentence. */
internal fun LocalDate.textWithin(today: LocalDate): String = text(today).let { if (this >= today.minusDays(1)) it.lowercase() else it }

/** Such as "Today", "Fri, Apr 4", or "Apr 4, 2030" in another year. */
internal fun LocalDate.text(today: LocalDate): String = when {
    this == today -> "Today"
    this == today.minusDays(1) -> "Yesterday"
    year == today.year -> format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US))
    else -> format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US))
}
