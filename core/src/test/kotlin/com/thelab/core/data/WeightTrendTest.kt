package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class WeightTrendTest {
    private val store = LabStore(app)
    private val start = day("2031-03-01")

    private fun weighIn(day: LocalDate, grams: Long, hour: Int = 7) = WeighIn(day, AT.with(day).withHour(hour), grams)

    /** The trend for these weigh-ins, given as days after [start]. */
    private fun trend(vararg weighIns: Pair<Int, Long>) =
        weightTrend(weighIns.map { (day, grams) -> weighIn(start.plusDays(day.toLong()), grams) })
            .associate { (it.day.toEpochDay() - start.toEpochDay()).toInt() to it.weightG }

    @Test
    fun olderWeighInsCountLess() {
        // By hand: (80,000 x 0.9 + 81,900) / 1.9 = 81,000.
        assertEquals(mapOf(0 to 80_000L, 1 to 81_000L), trend(0 to 80_000, 1 to 81_900))
        assertEquals(emptyMap<Int, Long>(), trend())
    }

    @Test
    fun oneOddDayBarelyMovesIt() {
        val steady = (0..40).map { it to 80_000L }
        assertEquals(80_000L, trend(*steady.toTypedArray()).getValue(40))
        assertTrue(trend(*steady.toTypedArray(), 41 to 82_000).getValue(41) in 80_180..80_220)
    }

    @Test
    fun aSteadyGainShowsItsRealPace() {
        val trend = trend(*(0..90).map { it to 80_000L + 50 * it }.toTypedArray())
        assertTrue(trend.getValue(90) - trend.getValue(83) in 348..352)
        assertTrue("about 9 days behind", 80_000 + 50 * 90 - trend.getValue(90) in 440..460)
    }

    @Test
    fun skippedDaysAreFilledInButLongGapsAreNot() {
        val trend = trend(0 to 80_000, 3 to 80_600)
        assertEquals(setOf(0, 1, 2, 3), trend.keys)
        val step = (trend.getValue(3) - 80_000) / 3.0
        assertEquals(80_000 + step, trend.getValue(1).toDouble(), 1.0)
        assertEquals(80_000 + 2 * step, trend.getValue(2).toDouble(), 1.0)
        assertEquals((0..14).toSet(), trend(0 to 80_000, 14 to 80_600).keys)
        assertEquals(setOf(0, 15), trend(0 to 80_000, 15 to 80_600).keys)
        // After months away, the old weight hardly counts.
        assertTrue(trend(0 to 80_000, 120 to 90_000).getValue(120) > 89_990)
    }

    @Test
    fun aNewWeighInNeverChangesEarlierDays() {
        val before = trend(0 to 80_000, 1 to 80_700, 4 to 79_900)
        val after = trend(0 to 80_000, 1 to 80_700, 4 to 79_900, 9 to 95_000)
        assertEquals(before, after.filterKeys { it <= 4 })
    }

    @Test
    fun theFirstWeighInOfTheDayCounts() {
        assertEquals(80_000L, weightTrend(listOf(weighIn(start, 81_500, hour = 21), weighIn(start, 80_000))).single().weightG)
    }

    private fun savedTrend() = runBlocking { store.read { all(WEIGHT_TREND_DAY) } }.map { it.data }

    private fun assertTrendFits() = runBlocking {
        assertEquals(weightTrend(store.read { all(WEIGH_IN) }.map { it.data }), savedTrend())
    }

    @Test
    fun everyChangeToAWeighInKeepsTheTrendRight() = runBlocking {
        val ids = store.edit { listOf(0L, 1, 4, 6).map { add(WEIGH_IN, weighIn(start.plusDays(it), 80_000 + 100 * it)) } }
        assertEquals(7, savedTrend().size)
        assertTrendFits()
        store.edit { change(WEIGH_IN, ids[1], weighIn(start.plusDays(1), 83_000)) }
        assertTrendFits()
        store.edit { add(WEIGH_IN, weighIn(start.minusDays(3), 79_000)) }
        assertTrendFits()
        val last = store.read { get(WEIGH_IN, ids[3]) }!!
        store.edit { delete(WEIGH_IN, last.id) }
        assertEquals(start.plusDays(4), savedTrend().last().day)
        assertTrendFits()
        store.edit { undoDelete(WEIGH_IN, last) }
        assertTrendFits()
        store.edit { addOnce(WEIGH_IN, "made-up-import", weighIn(start.plusDays(8), 80_500)) }
        assertTrendFits()
    }

    @Test
    fun loggingTodaySavesOnlyTodaysTrend() = runBlocking {
        store.edit { for (n in 0L..30) add(WEIGH_IN, weighIn(start.plusDays(n), 80_000 + 37 * n)) }
        val rev = store.read { rev }
        store.edit { add(WEIGH_IN, weighIn(start.plusDays(31), 81_000)) }
        assertEquals(listOf("weigh_in", "weight_trend_day"), store.read { changes(rev, Long.MAX_VALUE) }.map { it.kind })
    }

    @Test
    fun restoringABackupWorksOutTheTrendFromBothSides() = runBlocking {
        store.edit { for (n in listOf(0L, 2, 4)) add(WEIGH_IN, weighIn(start.plusDays(n), 80_000 + 100 * n)) }
        val backup = store.read { Backup(AT, rev, everything()) }
        app.deleteDatabase("the-lab.db")
        val fresh = LabStore(app)
        fresh.edit { for (n in listOf(3L, 5)) add(WEIGH_IN, weighIn(start.plusDays(n), 82_000)) }
        assertEquals("the owner logged 3 things, not 8", 3, fresh.planRestore(backup).added)
        fresh.restoreBackup(backup)
        val weighIns = fresh.read { all(WEIGH_IN) }.map { it.data }
        assertEquals(5, weighIns.size)
        assertEquals(weightTrend(weighIns), fresh.read { all(WEIGHT_TREND_DAY) }.map { it.data })
    }

    @Test
    fun trendNowSaysWhenThereIsNothingToCompareWith() = runBlocking {
        assertEquals(null, store.read { trendNow(start) })
        store.edit { for (n in 0L..10) add(WEIGH_IN, weighIn(start.plusDays(n), 80_000)) }
        assertEquals(TrendNow(start.plusDays(10), 80_000, 0, null), store.read { trendNow(start.plusDays(12)) })
    }

    @Test
    fun aTypedWeightShowsTheSameAgain() {
        for (unit in WeightUnit.entries) for (tenths in 1L..9999L) {
            val typed = BigDecimal.valueOf(tenths, 1)
            assertEquals(typed, unit.shown(unit.toGrams(typed)))
        }
    }

    @Test
    fun unitsStartFromThePhonesRegion() = runBlocking {
        val america = store.read { preferences(Locale.US) }
        assertEquals(Preferences(WeightUnit.LB, WeekStart.SUNDAY), america)
        assertEquals(Preferences(WeightUnit.KG, WeekStart.MONDAY), store.read { preferences(Locale.GERMANY) })
        store.edit { set(PREFERENCES, america) }
        assertEquals(america, store.read { preferences(Locale.GERMANY) })
    }
}
