package com.thelab.weight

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
