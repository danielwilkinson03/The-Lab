package com.thelab.core.data

import com.thelab.core.data.Feeling.Question
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FeelingsTest {
    private val store = LabStore(app)
    private val today = day("2031-04-05")

    @Test
    fun theThreeAnswersDecideTogether() {
        fun of(sleep: Int, muscles: Int, energy: Int) = Feeling(today, sleep, muscles, energy).readiness
        assertEquals(Readiness.PUSH, of(4, 4, 4))
        assertEquals(Readiness.AS_PLANNED, of(3, 4, 4))
        assertEquals(Readiness.AS_PLANNED, of(3, 3, 2))
        assertEquals(Readiness.EASIER, of(3, 2, 2))
        assertEquals(Readiness.EASIER, of(1, 1, 5))
        assertNull("nothing is said before everything is answered", Feeling(today, 5, 5).readiness)
    }

    @Test
    fun everyAnswerIsSavedAndCanBeTakenBack() = runBlocking {
        store.edit { setFeeling(today, Question.SLEEP, 2) }
        assertEquals(Feeling(today, sleep = 2), store.read { feeling(today) })
        store.edit { setFeeling(today, Question.ENERGY, 5) }
        store.edit { setFeeling(today, Question.SLEEP, 4) }
        assertEquals(Feeling(today, sleep = 4, energy = 5), store.read { feeling(today) })
        assertNull("another day has its own", store.read { feeling(today.minusDays(1)) })
        store.edit { setFeeling(today, Question.SLEEP, null) }
        assertEquals(Feeling(today, energy = 5), store.read { feeling(today) })
        store.edit { setFeeling(today, Question.ENERGY, null) }
        assertNull(store.read { feeling(today) })
    }

    @Test
    fun answersOffTheScaleAreRefused() {
        for (answer in listOf(0, 6)) assertThrows(IllegalArgumentException::class.java) { runBlocking { store.edit { setFeeling(today, Question.SLEEP, answer) } } }
    }
}
