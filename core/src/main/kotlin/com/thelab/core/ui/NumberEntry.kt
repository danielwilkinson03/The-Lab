package com.thelab.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * A number being typed with [LabNumberPad]. It can start from a suggestion, such as last session's weight, and
 * the first key pressed then replaces the whole number instead of adding to it.
 */
@Stable
class NumberEntry internal constructor(text: String, replaceNext: Boolean, val maxDecimals: Int, private val maxDigits: Int) {
    /** [maxDigits] limits the digits before the decimal point. */
    constructor(start: BigDecimal? = null, maxDecimals: Int = 2, maxDigits: Int = 5) :
        this(start?.plain().orEmpty(), replaceNext = true, maxDecimals, maxDigits)

    /** Exactly what to show, including half-typed numbers such as "62.". */
    var text by mutableStateOf(text)
        private set

    private var replaceNext = replaceNext

    /** Null when nothing is typed. Never treat that as zero. */
    val value: BigDecimal? get() = text.toBigDecimalOrNull()

    /** Call when the owner taps this number to edit it, so that typing replaces it. */
    fun select() {
        replaceNext = true
    }

    fun digit(digit: Int) {
        val old = if (replaceNext) "" else text
        val whole = old.substringBefore('.')
        val full = if ('.' in old) old.length - whole.length - 1 >= maxDecimals else whole.length >= maxDigits
        replaceNext = false
        if (!full) text = if (old == "0") "$digit" else "$old$digit"
    }

    fun point() {
        val old = if (replaceNext) "" else text
        replaceNext = false
        if (maxDecimals > 0 && '.' !in old) text = old.ifEmpty { "0" } + "."
    }

    /** Deletes the last digit, or the whole number when it has only just been selected. */
    fun backspace() {
        text = if (replaceNext) "" else text.dropLast(1)
        replaceNext = false
    }

    /** Adds [amount], which can be negative. Stops at zero. */
    fun step(amount: BigDecimal) {
        val next = ((value ?: BigDecimal.ZERO) + amount).max(BigDecimal.ZERO).setScale(maxDecimals, RoundingMode.HALF_UP)
        if (next.toBigInteger().toString().length > maxDigits) return
        text = next.plain()
        replaceNext = true
    }

    internal companion object {
        val Saver = listSaver<NumberEntry, Any>(
            save = { listOf(it.text, it.replaceNext, it.maxDecimals, it.maxDigits) },
            restore = { NumberEntry(it[0] as String, it[1] as Boolean, it[2] as Int, it[3] as Int) },
        )
    }
}

internal fun BigDecimal.plain(): String = if (signum() == 0) "0" else stripTrailingZeros().toPlainString()

/** Keeps a half-typed number when the screen turns or Android closes the app. A new [key] starts over from [start]. */
@Composable
fun rememberNumberEntry(start: BigDecimal? = null, maxDecimals: Int = 2, maxDigits: Int = 5, key: Any? = null): NumberEntry =
    rememberSaveable(key, saver = NumberEntry.Saver) { NumberEntry(start, maxDecimals, maxDigits) }
