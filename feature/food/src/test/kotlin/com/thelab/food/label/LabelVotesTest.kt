package com.thelab.food.label

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class LabelVotesTest {
    private val whole = LabelNumbers(ServingSize("1 bar", BigDecimal(60), false), BigDecimal(250), BigDecimal(9), BigDecimal(23), BigDecimal(3), BigDecimal(20))

    @Test
    fun oneReadingIsNotEnough() {
        val votes = LabelVotes()
        votes.add(whole)
        assertEquals(LabelNumbers(), votes.agreed)
        votes.add(whole)
        assertEquals(whole, votes.agreed)
        assertTrue(votes.isDone)
    }

    @Test
    fun picturesCanEachGiveAPart() {
        val votes = LabelVotes()
        repeat(2) { votes.add(LabelNumbers(calories = BigDecimal(250), fat = BigDecimal(9))) }
        repeat(2) { votes.add(whole.copy(calories = null, fat = null)) }
        assertEquals(whole, votes.agreed)
    }

    @Test
    fun numbersThatKeepChangingStayOpen() {
        val votes = LabelVotes()
        repeat(2) { votes.add(whole.copy(protein = BigDecimal(2))) }
        repeat(3) { votes.add(whole) }
        assertNull(votes.agreed.protein)
        assertFalse(votes.isDone)
        votes.add(whole)
        assertEquals(BigDecimal(20), votes.agreed.protein)
        assertTrue(votes.isDone)
    }

    @Test
    fun aLabelWithoutFiberStillFinishes() {
        val votes = LabelVotes()
        repeat(3) { votes.add(whole.copy(fiber = null)) }
        assertFalse(votes.isDone)
        repeat(3) { votes.add(whole.copy(fiber = null)) }
        assertTrue(votes.isDone)
    }
}
