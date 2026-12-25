package com.thelab.weight

import com.thelab.core.data.TrendNow
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.shown

/** Such as "174.2 lb". */
internal fun WeightUnit.text(grams: Long) = "${shown(grams).toPlainString()} ${name.lowercase()}"

/** Such as "+0.4 lb". */
internal fun WeightUnit.changeText(grams: Long): String {
    val change = shown(grams)
    val sign = if (change.signum() > 0) "+" else if (change.signum() < 0) "−" else ""
    return "$sign${change.abs().toPlainString()} ${name.lowercase()}"
}

/** How the trend moved, each with its label. `null` when there is too little to say. */
internal val TrendNow.changes get() = listOf("Over 7 days" to change7DaysG, "Over 28 days" to change28DaysG)

internal fun WeightUnit.changeOrWhyNot(grams: Long?) = grams?.let(::changeText) ?: "Not enough data yet"

internal const val NO_WEIGH_IN = "No weigh-in"

/** How many days the page lists at first, and Claude gets. */
internal const val DAYS_LISTED = 14
