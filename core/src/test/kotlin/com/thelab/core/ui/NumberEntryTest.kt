package com.thelab.core.ui

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NumberEntryTest {
    private fun entry(start: String? = null, maxDecimals: Int = 2) = NumberEntry(start?.let(::BigDecimal), maxDecimals)

    /** Digits and "." as typed, "<" for delete. */
    private fun NumberEntry.type(keys: String) = apply {
        keys.forEach {
            when (it) {
                '.' -> point()
                '<' -> backspace()
                else -> digit(it.digitToInt())
            }
        }
    }

    @Test
    fun typesWholeAndDecimalNumbers() {
        assertEquals("62.5", entry().type("62.5").text)
        assertEquals("0.5", entry().type(".5").text)
        assertEquals("5", entry().type("005").text)
        assertEquals("0", entry().type("00").text)
        assertEquals(BigDecimal("62"), entry().type("62.").value)
    }

    @Test
    fun nothingTypedIsNotZero() {
        assertNull(entry().value)
        assertNull(entry("80").type("<").value)
    }

    @Test
    fun firstKeyReplacesTheSuggestion() {
        assertEquals("80", entry("80.00").text)
        assertEquals("100", entry("1E+2").text)
        assertEquals("75", entry("80").type("75").text)
        assertEquals("0.", entry("80").type(".").text)
        val typed = entry("80").type("75")
        typed.select()
        assertEquals("6", typed.type("6").text)
    }

    @Test
    fun ignoresDigitsThatDoNotFit() {
        assertEquals("1.25", entry().type("1.259").text)
        assertEquals("12345", entry().type("123456").text)
        assertEquals("12345.67", entry().type("123456.678").text)
        assertEquals("12", entry(maxDecimals = 0).type("1.2").text)
    }

    @Test
    fun deletesOneDigitAtATime() {
        assertEquals("62", entry().type("62.5<<").text)
        assertEquals("", entry().type("<<").text)
    }

    @Test
    fun stepsStayExactAndStopAtZero() {
        val weight = entry("60")
        repeat(3) { weight.step(BigDecimal("2.5")) }
        assertEquals("67.5", weight.text)
        weight.step(BigDecimal("-100"))
        assertEquals("0", weight.text)
        val tenth = entry("0")
        repeat(3) { tenth.step(BigDecimal("0.1")) }
        assertEquals("0.3", tenth.text)
        assertEquals("99999", entry("99999").apply { step(BigDecimal.ONE) }.text)
        assertEquals("2.5", entry().apply { step(BigDecimal("2.5")) }.text)
    }

    @Test
    fun typingAfterAStepStartsOver() {
        assertEquals("7", entry("60").apply { step(BigDecimal("2.5")) }.type("7").text)
    }
}
