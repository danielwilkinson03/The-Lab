package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class LowDaysTest {
    private val store = LabStore(app)

    /** A Monday. The week before it is the one that is asked about. */
    private val today = day("2031-03-31")
    private val from = today.minusDays(7)

    private fun edit(block: Editor.() -> Unit) = runBlocking { store.edit(block) }
    private fun Editor.ate(day: LocalDate, kcal: Long) = add(FOOD_ENTRY, oats("$day").copy(energyCal = kcal * 1000))
    private fun low(from: LocalDate = this.from, to: LocalDate = today.minusDays(1)) = runBlocking { store.read { lowDays(from, to, today) } }

    /** Two weeks of 2,400 kcal a day, and then last week with [kcal] on its days. `null` logs nothing. */
    private fun weeks(vararg kcal: Long?) = edit {
        for (n in 8L..21L) ate(today.minusDays(n), 2_400)
        kcal.forEachIndexed { n, eaten -> eaten?.let { ate(from.plusDays(n.toLong()), it) } }
    }

    @Test
    fun findsDaysFarBelowTheUsualOnes() {
        weeks(2_400, 1_440, 1_439, null, 2_600, 500, 2_400)
        assertEquals(listOf(LowDay(from.plusDays(2), 1_439_000, 2_400_000, null), LowDay(from.plusDays(5), 500_000, 2_400_000, null)), low())
    }

    @Test
    fun neverAsksTwiceNorAboutDaysThatSayEnough() {
        weeks(500, 500, 500, 500, 500, 2_400, 2_400)
        edit {
            set(NUTRITION_DAY, NutritionDay(from, NutritionDay.Status.PARTIAL))
            set(NUTRITION_DAY, NutritionDay(from.plusDays(1), NutritionDay.Status.COMPLETE))
            add(FOOD_ENTRY, oats("${from.plusDays(2)}").copy(energyCal = null))
            add(LIFE_PAUSE, LifePause(from.plusDays(3), from.plusDays(3), LifePause.Reason.SICK, null))
            ate(today, 200)
        }
        assertEquals("not today, which isn't over", listOf(from.plusDays(4)), low(to = today).map { it.day })
        edit { setMode(LOW_DAYS, AutoMode.OFF) }
        assertEquals(emptyList<LowDay>(), low())
    }

    @Test
    fun lessThanUsualIsFineWhenItWasThePlan() {
        weeks(1_300, 1_300, 1_300, 1_300, 1_300, 1_300, 700)
        assertEquals(7, low().size)
        edit { addVersion(TARGETS, Targets(from, nutrientsFor(1_400_000, 120, 40), null, null)) }
        assertEquals(listOf(LowDay(from.plusDays(6), 700_000, 2_400_000, 1_400_000)), low())
    }

    @Test
    fun aNewOwnerIsComparedWithTheTarget() {
        edit {
            ate(from, 2_400)
            ate(from.plusDays(1), 600)
        }
        assertEquals("nothing says what is usual", emptyList<LowDay>(), low())
        edit { addVersion(TARGETS, Targets(from, nutrientsFor(2_500_000, 160, 70), null, null)) }
        assertEquals(listOf(LowDay(from.plusDays(1), 600_000, null, 2_500_000)), low())
    }

    @Test
    fun daysTooOldToMatterAreLeftAlone() {
        edit { for (n in 1L..60L) ate(today.minusDays(n), if (n == 28L || n == 29L) 300 else 2_400) }
        assertEquals(listOf(today.minusDays(28)), low(from = today.minusDays(60)).map { it.day })
    }
}
