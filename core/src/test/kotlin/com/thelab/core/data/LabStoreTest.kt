package com.thelab.core.data

import android.content.ContextWrapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.Channel.Factory.UNLIMITED
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.OffsetDateTime
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class LabStoreTest {
    private val store = LabStore(app, clock = { 1000 })

    @Test
    fun savedDataIsThereAfterTheAppRestarts() = runBlocking {
        val id = store.edit { add(FOOD_ENTRY, oats()) }
        assertEquals(Record(id, 1, oats()), LabStore(app).read { get(FOOD_ENTRY, id) })
    }

    @Test
    fun aFailedSaveChangesNothing() = runBlocking {
        store.edit { add(FOOD_ENTRY, oats()) }
        val before = store.read { rev to everything() }
        val failure = runCatching {
            store.edit {
                add(FOOD_ENTRY, oats(name = "Lost"))
                error("the app stopped here")
            }
        }
        assertTrue(failure.isFailure)
        assertEquals(before, store.read { rev to everything() })
    }

    @Test
    fun aSaveFinishesEvenIfTheScreenCloses() = runBlocking {
        val screen = launch(Job()) {
            coroutineContext.cancel(CancellationException("closed"))
            store.edit { add(FOOD_ENTRY, oats()) }
        }
        screen.join()
        assertEquals(1, store.watch { all(FOOD_ENTRY).size }.first())
    }

    @Test
    fun anAppKeepsItsStoreWhenAnotherAppAsksForOne() {
        val other = object : ContextWrapper(app) {
            override fun getApplicationContext() = this
        }
        val first = LabStore.of(app)
        LabStore.of(other)
        assertSame(first, LabStore.of(app))
    }

    @Test
    fun manySavesAtOnceAllArrive() = runBlocking {
        List(50) { async { store.edit { add(FOOD_ENTRY, oats(name = "Food $it")) } } }.awaitAll()
        assertEquals((1L..50).toList(), store.read { everything() }.map { it.rev })
    }

    @Test
    fun screensHearAboutEverySave() = runBlocking {
        val seen = Channel<Int>(UNLIMITED)
        val screen = launch { store.watch { all(WEIGH_IN).size }.collect(seen::send) }
        assertEquals(0, seen.receive())
        store.edit { add(WEIGH_IN, WeighIn(day("2031-04-05"), AT, 80_150)) }
        assertEquals(1, seen.receive())
        screen.cancel()
    }

    @Test
    fun eachSaveRaisesTheChangeNumberOnceAndDeletingLeavesAMarker() = runBlocking {
        val (first, second) = store.edit { add(FOOD_ENTRY, oats()) to add(FOOD_ENTRY, oats(name = "Rice")) }
        store.edit { delete(FOOD_ENTRY, first) }
        assertEquals(RawRecord("food_entry", first, 2, 1001, null), store.read { changes(1, 2) }.single())
        assertEquals(listOf(second), store.read { all(FOOD_ENTRY) }.map { it.id })

        store.edit { delete(FOOD_ENTRY, first) }
        assertEquals("deleting twice is one change", 2, store.read { rev })
    }

    @Test
    fun aDeletedEntryCanBePutBack() = runBlocking {
        val id = store.edit { add(FOOD_ENTRY, oats()) }
        val before = store.read { get(FOOD_ENTRY, id) }!!
        store.edit { delete(FOOD_ENTRY, id) }
        store.edit { undoDelete(FOOD_ENTRY, before) }
        assertEquals(before.copy(rev = 3), store.read { get(FOOD_ENTRY, id) })
    }

    @Test
    fun savingTheSameThingAgainIsNotAChange() = runBlocking {
        val trend = WeightTrendDay(day("2031-04-05"), 80_000)
        store.edit { set(WEIGHT_TREND_DAY, trend) }
        store.edit { set(WEIGHT_TREND_DAY, trend) }
        assertEquals(1, store.read { rev })
        store.edit { set(WEIGHT_TREND_DAY, trend.copy(weightG = 80_010)) }
        assertEquals(80_010, store.read { all(WEIGHT_TREND_DAY) }.single().data.weightG)
    }

    @Test
    fun importingTwiceAddsNoDuplicatesAndDoesNotBringBackDeletedEntries() = runBlocking {
        val import: Editor.() -> Int = {
            (1..3).count { addOnce(FOOD_ENTRY, "import-food-$it", oats(day = "2030-01-0$it", name = "Food $it")) }
        }
        store.edit { add(FOOD_ENTRY, oats()) }
        assertEquals(3, store.edit(import))
        store.edit { delete(FOOD_ENTRY, "import-food-2") }
        assertEquals(0, store.edit(import))
        val days = store.read { all(FOOD_ENTRY) }.map { it.data.day.toString() }
        assertEquals("in order by date beside newer entries", listOf("2030-01-01", "2030-01-03", "2031-04-05"), days)
    }

    @Test
    fun switchingPhaseKeepsWhatAppliedBefore() = runBlocking {
        val cut = Goal(day("2031-01-01"), Goal.Phase.CUT, -350, 78_000)
        val bulk = Goal(day("2031-03-01"), Goal.Phase.BULK, 225, null)
        store.edit { addVersion(GOAL, cut) }
        store.edit { addVersion(GOAL, bulk) }
        val fasterBulk = bulk.copy(weeklyChangeG = 300)
        store.edit { addVersion(GOAL, fasterBulk) }
        val on = { date: String -> runBlocking { store.read { inForce(GOAL, day(date))?.data } } }
        assertNull(on("2030-12-31"))
        assertEquals(cut, on("2031-02-28"))
        assertEquals("the newest of two that start together", fasterBulk, on("2031-03-01"))
    }

    @Test
    fun onlyAPhaseThatHasNotStartedCanBeCancelled() = runBlocking {
        val id = store.edit { addVersion(GOAL, Goal(day("2031-03-01"), Goal.Phase.CUT, -350, null)) }
        assertTrue(runCatching { store.edit { cancelPlanned(GOAL, id, today = day("2031-03-01")) } }.isFailure)
        assertNotNull(store.read { get(GOAL, id) })
        store.edit { cancelPlanned(GOAL, id, today = day("2031-02-28")) }
        assertNull(store.read { get(GOAL, id) })
    }

    @Test
    fun approvingAProposalAndItsChangeAreSavedTogether() = runBlocking {
        val waiting = Proposal("food_entry", buildJsonObject { }, "Made-up reason", null, Proposal.Status.WAITING, AT, null)
        val id = store.edit { add(PROPOSAL, waiting) }
        store.edit {
            add(FOOD_ENTRY, oats())
            change(PROPOSAL, id, waiting.copy(status = Proposal.Status.APPROVED, decidedAt = AT))
        }
        assertEquals(setOf("food_entry", "proposal"), store.read { changes(1, 2) }.map { it.kind }.toSet())
    }

    @Test
    fun valuesTheRelayWouldRefuseAreNeverSaved() = runBlocking {
        val refused: List<Editor.() -> Unit> = listOf(
            { add(FOOD_ENTRY, oats().copy(source = "USDA")) },
            { add(FOOD_ENTRY, oats().copy(amount = Double.NaN)) },
            { add(FOOD_ENTRY, oats().copy(energyCal = -1)) },
            { add(FOOD_ENTRY, oats().copy(proteinMg = 100_000_001)) },
            { add(FOOD_ENTRY, oats(day = "1999-12-31")) },
            { add(WEIGH_IN, WeighIn(day("2031-04-05"), AT, 0)) },
            { add(WEIGH_IN, WeighIn(day("2031-04-05"), AT.withOffsetSameLocal(ZoneOffset.ofHours(15)), 80_000)) },
            { addVersion(GOAL, Goal(day("2031-04-05"), Goal.Phase.BULK, 10_001, null)) },
            { addOnce(WEIGH_IN, "short", WeighIn(day("2031-04-05"), AT, 80_000)) },
        )
        refused.forEachIndexed { i, save -> assertTrue("number $i", runCatching { store.edit(save) }.isFailure) }
        assertEquals(emptyList<RawRecord>(), store.read { everything() })
    }

    @Test
    fun timesKeepTheirOffsetAndNeverUseZ() = runBlocking {
        val greenwich = OffsetDateTime.parse("2031-01-05T07:00:00.123456Z")
        store.edit { add(WEIGH_IN, WeighIn(day("2031-01-05"), greenwich, 80_000)) }
        val json = store.read { everything() }.single { it.kind == "weigh_in" }.json!!
        assertTrue(json, "\"at\":\"2031-01-05T07:00:00+00:00\"" in json)
    }

    /** Android's own handling deletes a damaged file, and with it everything ever logged. */
    @Test
    fun aDamagedFileIsNeverDeleted() {
        runBlocking { store.edit { add(FOOD_ENTRY, oats()) } }
        val file = app.getDatabasePath("the-lab.db")
        val damaged = ByteArray(8192) { 7 }
        file.writeBytes(damaged)
        assertThrows(Exception::class.java) { runBlocking { LabStore(app).read { all(FOOD_ENTRY) } } }
        assertTrue(file.readBytes().contentEquals(damaged))
    }
}
