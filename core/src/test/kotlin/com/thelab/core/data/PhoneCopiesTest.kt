package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.OffsetDateTime

@RunWith(RobolectricTestRunner::class)
class PhoneCopiesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val store = LabStore(app)
    private val folder by lazy { File(temporary.root, "backups") }
    private val copies by lazy { PhoneCopies(folder) }
    private val database = app.getDatabasePath("the-lab.db")

    private suspend fun save(at: OffsetDateTime) = store.saveCopy(copies, at)

    private suspend fun log(name: String) = store.edit { add(FOOD_ENTRY, oats(name = name)) }

    private suspend fun names(copy: PhoneCopy) = openBackup(copy::open).records.map { FOOD_ENTRY.fromJson(it.json!!).name }

    private fun damage() {
        app.openOrCreateDatabase("the-lab.db", 0, null).close()
        database.writeBytes(ByteArray(8192) { 7 })
    }

    @Test
    fun keepsTheLastCopyOfEachOfTheLastDays() = runBlocking {
        for (day in 0L until 20L) {
            log("Morning $day")
            save(AT.withHour(8).plusDays(day))
            log("Evening $day")
            save(AT.withHour(20).plusDays(day))
        }
        val all = copies.all()
        assertEquals((19L downTo 6L).map { AT.withHour(20).plusDays(it).toInstant() }, all.map { it.at })
        assertEquals("the oldest still has what there was that day", "Evening 6", names(all.last()).last())
        assertEquals("nothing else is left in the folder", COPIES_KEPT, folder.list()!!.size)
    }

    /** A clock that was a year ahead for a day must not make every later copy the oldest one. */
    @Test
    fun aWrongClockDoesNotHideNewCopies() = runBlocking {
        log("Oats")
        for (day in 0L until 14L) save(AT.plusYears(1).plusDays(day))
        log("After the clock was right again")
        save(AT)
        assertEquals(AT.toInstant(), copies.all().first().at)
        assertEquals(2, names(copies.all().first()).size)
    }

    @Test
    fun anOlderCopyWithMoreInItIsNeverRemoved() = runBlocking {
        log("Only in the old copy")
        log("Also there")
        save(AT)
        app.openOrCreateDatabase("the-lab.db", 0, null).use { it.execSQL("DELETE FROM records") }
        log("New")
        for (day in 1L..20L) save(AT.plusDays(day))
        assertEquals(listOf("Only in the old copy", "Also there"), names(copies.all().last()))
        assertEquals(COPIES_KEPT + 1, copies.all().size)
    }

    @Test
    fun aCopyThatFailsLeavesTheOthersAlone() = runBlocking {
        log("Oats")
        save(AT)
        log("More")
        // A folder in the way makes the file impossible to write.
        File(folder, "unfinished").mkdir()
        File(folder, "unfinished/full").createNewFile()
        assertTrue(runCatching { save(AT.plusDays(1)) }.isFailure)
        assertEquals(1, copies.all().size)
        assertEquals("it still counts as not backed up", 1, store.read { backupStatus(automatic = true) }.changedSince)
        assertEquals("a file elsewhere is counted apart", BackupStatus(null, 2), store.read { backupStatus() })
    }

    @Test
    fun damagedDataIsReplacedFromACopyAndKept() = runBlocking {
        store.restoreBackup(madeUpData(withHabits = true, withWorkouts = true))
        val before = store.read { rev to everything() }
        save(AT)
        damage()
        val fresh = LabStore(app)
        assertFalse(fresh.isReadable())
        assertTrue(runCatching { fresh.saveCopy(copies, AT.plusDays(1)) }.isFailure)
        assertEquals("a failed save removes nothing", 1, copies.all().size)

        fresh.replaceUnreadable(openBackup(copies.all().single()::open))
        assertEquals(before, fresh.read { rev to everything() })
        val aside = database.parentFile!!.listFiles()!!.single { it.name.startsWith("the-lab-damaged-") && it.name.endsWith(".db") }
        assertTrue("the damaged file is kept as it was", aside.readBytes().contentEquals(ByteArray(8192) { 7 }))
        assertTrue("the new data has no backup yet", fresh.read { backupStatus(automatic = true) }.changedSince > 0)
    }

    @Test
    fun readableDataIsNeverReplaced() = runBlocking {
        log("Oats")
        save(AT)
        log("Later")
        val before = store.read { everything() }
        assertTrue(runCatching { store.replaceUnreadable(openBackup(copies.all().single()::open)) }.isFailure)
        assertEquals(before, store.read { everything() })
    }

    @Test
    fun aReplacementThatFailsPutsTheDamagedFileBack() = runBlocking {
        damage()
        val broken = Backup(AT, 1, listOf(RawRecord("food_entry", "made-up-0001", 1, 1, "not json")))
        val fresh = LabStore(app)
        assertTrue(runCatching { fresh.replaceUnreadable(broken) }.isFailure)
        assertTrue(database.readBytes().contentEquals(ByteArray(8192) { 7 }))
        assertEquals(emptyList<String>(), database.parentFile!!.list()!!.filter { it.startsWith("the-lab-damaged-") })
    }
}
