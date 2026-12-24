package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
class BackupTest {
    private val store = LabStore(app)
    private val file = ByteArrayOutputStream()

    private suspend fun LabStore.back(): ByteArray {
        file.reset()
        saveBackup(AT, { file }, { file.toByteArray().inputStream() })
        return file.toByteArray()
    }

    /** Like deleting the app and installing it again. */
    private fun reinstall(): LabStore {
        app.deleteDatabase("the-lab.db")
        return LabStore(app)
    }

    private suspend fun fill() {
        store.restoreBackup(madeUpData())
        store.edit { add(FOOD_ENTRY, oats(name = "Crème 🍮 \"quoted\"\nsecond line \u2028 日本")) }
        store.edit { delete(FOOD_ENTRY, firstFood()) }
        store.edit { add(FOOD_ENTRY, oats(name = "Half an emoji \uD83C")) }
    }

    private fun Editor.firstFood() = all(FOOD_ENTRY).first().id

    @Test
    fun aBackupRestoredToAnEmptyAppMatchesExactly() = runBlocking {
        fill()
        val before = store.read { everything() }
        val days = store.read { foodDays(day("2031-02-01"), day("2031-04-30")) }
        val backup = store.back()

        val fresh = reinstall()
        assertEquals(0, fresh.read { everything() }.size)
        fresh.restoreBackup(openBackup { backup.inputStream() })
        assertEquals(before, fresh.read { everything() })
        assertEquals(days, fresh.read { foodDays(day("2031-02-01"), day("2031-04-30")) })
    }

    @Test
    fun restoringKeepsWhatWasLoggedSince() = runBlocking {
        val oats = store.edit { add(FOOD_ENTRY, oats()) }
        val gone = store.edit { add(FOOD_ENTRY, oats(name = "Deleted later")) }
        val saved = store.back()
        val backup = openBackup { saved.inputStream() }
        val edited = oats(name = "Corrected")
        store.edit { change(FOOD_ENTRY, oats, edited) }
        store.edit { delete(FOOD_ENTRY, gone) }
        store.edit { add(FOOD_ENTRY, oats(name = "New")) }
        val before = store.read { rev to everything() }
        assertEquals(RestoreResult(0, 0), store.restoreBackup(backup))
        assertEquals(before, store.read { rev to everything() })
    }

    @Test
    fun restoringOnANewPhoneKeepsWhatIsAlreadyThere() = runBlocking {
        fill()
        val old = store.read { rev to everything() }
        val backup = store.back()
        val fresh = reinstall()
        val history = fresh.read { historyId }
        val id = fresh.edit { add(FOOD_ENTRY, oats(name = "Breakfast on the new phone")) }
        fresh.restoreBackup(openBackup { backup.inputStream() })
        assertEquals("Breakfast on the new phone", fresh.read { get(FOOD_ENTRY, id) }!!.data.name)
        assertEquals(old.second.size + 1, fresh.read { everything() }.size)
        assertTrue("change numbers never repeat", fresh.read { rev } > old.first)
        assertNotEquals("the copy for Claude can tell it needs a full sync", history, fresh.read { historyId })
    }

    @Test
    fun anUnusableFileChangesNothing() = runBlocking {
        fill()
        val backup = store.back()
        val before = store.read { rev to everything() }
        val text = GZIPInputStream(backup.inputStream()).readBytes().decodeToString()
        fun zip(text: String) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()

        val files = listOf(
            "empty" to ByteArray(0) to BadBackup.Reason.NOT_A_BACKUP,
            "a photo" to ByteArray(5000) { it.toByte() } to BadBackup.Reason.NOT_A_BACKUP,
            "another zip" to zip("hello\nthere") to BadBackup.Reason.NOT_A_BACKUP,
            "cut short" to backup.copyOf(backup.size / 2) to BadBackup.Reason.DAMAGED,
            "missing a line" to zip(text.lines().filterIndexed { i, _ -> i != 5 }.joinToString("\n")) to BadBackup.Reason.DAMAGED,
            "missing its end" to zip(text.lines().dropLast(2).joinToString("\n")) to BadBackup.Reason.DAMAGED,
            "one changed digit" to zip(text.replaceFirst("\"weight_g\":7", "\"weight_g\":8")) to BadBackup.Reason.DAMAGED,
            "from a newer app" to zip("{\"format\":\"the-lab-backup\",\"data_version\":999}\n") to BadBackup.Reason.NEWER_APP,
        )
        for ((file, reason) in files) {
            val failure = runCatching { openBackup { file.second.inputStream() } }.exceptionOrNull()
            assertEquals(file.first, reason, (failure as? BadBackup)?.reason)
        }
        assertEquals(before, store.read { rev to everything() })
    }

    @Test
    fun aBackupThatDidNotReachTheFileDoesNotCount() = runBlocking {
        store.edit { add(FOOD_ENTRY, oats()) }
        val half = { file.toByteArray().let { it.copyOf(it.size / 2) }.inputStream() }
        assertTrue(runCatching { store.saveBackup(AT, { file }, half) }.isFailure)
        assertEquals(BackupStatus(null, 1), store.read { backupStatus() })

        store.back()
        assertEquals(BackupStatus(AT, 0), store.read { backupStatus() })
        store.edit { add(FOOD_ENTRY, oats()) }
        assertEquals(BackupStatus(AT, 1), store.read { backupStatus() })
    }
}
