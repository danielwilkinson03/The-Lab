package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class WaterTest {
    private val today = day("2031-04-05")
    private val oz = VolumeUnit.FL_OZ
    private fun ounces(text: String) = oz.toMicroliters(BigDecimal(text))
    private fun drink(size: Long, day: String = "2031-04-05") = WaterEntry(day(day), AT, "Glass", size)

    @Test
    fun typedVolumesComeBackAsTyped() {
        for (typed in (1..3380).map { BigDecimal(it).movePointLeft(1) }) assertEquals(0, typed.compareTo(oz.shown(oz.toMicroliters(typed))))
        for (typed in listOf("1", "250", "1000", "10000")) assertEquals(typed, VolumeUnit.ML.shown(VolumeUnit.ML.toMicroliters(BigDecimal(typed))).toPlainString())
        assertEquals("16.9", oz.shown(500_000).toPlainString())
        assertEquals("100", oz.shown(ounces("100")).toPlainString())
    }

    /** Each glass is rounded a little when saved, which must not keep a goal just out of reach. */
    @Test
    fun eightGlassesReachTheGoalOfSixtyFourOunces() = runBlocking {
        val store = LabStore(app)
        store.edit {
            setWaterGoal(today, ounces("64"))
            repeat(7) { add(WATER_ENTRY, drink(ounces("8"))) }
        }
        assertEquals("8", store.read { waterDays(today, today) }.single().leftIn(oz)!!.toPlainString())
        store.edit { add(WATER_ENTRY, drink(ounces("8"))) }
        val full = store.read { waterDays(today, today) }.single()
        assertEquals(0, full.leftIn(oz)!!.signum())
        store.edit { add(WATER_ENTRY, drink(ounces("8"))) }
        assertEquals("past the goal nothing is left", 0, store.read { waterDays(today, today) }.single().leftIn(oz)!!.signum())
    }

    @Test
    fun aNewGoalLeavesPastDaysAsTheyWere() = runBlocking {
        val store = LabStore(app)
        store.edit { setWaterGoal(today.minusDays(3), 2_000_000) }
        store.edit { setWaterGoal(today, 2_500_000) }
        store.edit { setWaterGoal(today, 3_000_000) }
        store.edit { setWaterGoal(today, 3_000_000) }
        assertEquals(listOf(null, 2_000_000L, 2_000_000L, 2_000_000L, 3_000_000L), store.read { waterDays(today.minusDays(4), today) }.map { it.goalUl })
        assertEquals(3, store.read { all(WATER_GOAL) }.size)
        store.edit { setWaterGoal(today.plusDays(1), null) }
        assertEquals(listOf(3_000_000L, null), store.read { waterDays(today, today.plusDays(1)) }.map { it.goalUl })
    }

    @Test
    fun theFirstCupsFollowTheUnitUntilTheOwnerHasTheirOwn() = runBlocking {
        val store = LabStore(app)
        val (us, elsewhere) = store.read { listOf(Locale.US, Locale.GERMANY).map { waterSettings(it) } }
        assertEquals(listOf("8", "16.9", "32"), us.cupsToShow.map { us.unit.shown(it.volumeUl).toPlainString() })
        assertEquals(listOf("250", "500", "1000"), elsewhere.cupsToShow.map { elsewhere.unit.shown(it.volumeUl).toPlainString() })
        store.edit { set(WATER_SETTINGS, us.copy(cups = emptyList())) }
        assertEquals("removing every cup doesn't bring the first ones back", emptyList<WaterCup>(), store.read { waterSettings() }.cupsToShow)
    }

    @Test
    fun impossibleAmountsAreRefused() {
        val store = LabStore(app)
        for (size in listOf(0L, -1L, 10_000_001L)) assertThrows(IllegalArgumentException::class.java) { runBlocking { store.edit { add(WATER_ENTRY, drink(size)) } } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.edit { setWaterGoal(today, 0) } } }
    }

    @Test
    fun aBackupBringsWaterBack() = runBlocking {
        val store = LabStore(app)
        store.edit {
            add(WATER_ENTRY, drink(ounces("8")))
            setWaterGoal(today, ounces("64"))
            set(WATER_SETTINGS, WaterSettings(oz, listOf(WaterCup("made-up-cup-1", "Flask", ounces("24")))))
        }
        val before = store.read { everything() }
        val file = ByteArrayOutputStream()
        store.saveBackup(AT, { file }, { file.toByteArray().inputStream() })
        app.deleteDatabase("the-lab.db")
        val fresh = LabStore(app)
        assertEquals(emptyList<WaterDay>(), fresh.read { waterDays(today, today) }.filter { it.drinks > 0 })
        fresh.restoreBackup(openBackup { file.toByteArray().inputStream() })
        assertEquals(before, fresh.read { everything() })
        assertEquals(listOf("Flask"), fresh.read { waterSettings() }.cupsToShow.map { it.name })
    }
}
