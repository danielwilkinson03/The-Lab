package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
class BackupTest {
    /** Moves on by a second at every save. */
    private var now = AT.toInstant().toEpochMilli() - 1_000_000
    private val clock = { now.also { now += 1000 } }
    private val store = LabStore(app, clock)
    private val file = ByteArrayOutputStream()

    private suspend fun LabStore.back(): ByteArray {
        file.reset()
        saveBackup(AT, { file }, { file.toByteArray().inputStream() })
        return file.toByteArray()
    }

    /** Like deleting the app and installing it again. */
    private fun reinstall(): LabStore {
        app.deleteDatabase("the-lab.db")
        return LabStore(app, clock)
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
        store.edit { change(FOOD_ENTRY, oats, oats(name = "Corrected")) }
        store.edit { delete(FOOD_ENTRY, gone) }
        store.edit { add(FOOD_ENTRY, oats(name = "New")) }
        val before = store.read { rev to everything() }
        assertEquals(1, store.planRestore(backup).deletedSince)
        store.restoreBackup(backup)
        assertEquals(before, store.read { rev to everything() })

        store.restoreBackup(backup, bringBackDeleted = true)
        assertEquals("Deleted later", store.read { get(FOOD_ENTRY, gone) }!!.data.name)
        assertEquals("Corrected", store.read { get(FOOD_ENTRY, oats) }!!.data.name)
        assertEquals(3, store.read { all(FOOD_ENTRY) }.size)
    }

    @Test
    fun aCorrectedClockDoesNotBringOldNumbersBack() = runBlocking {
        val id = store.edit { add(FOOD_ENTRY, oats()) }
        val gone = store.edit { add(FOOD_ENTRY, oats(name = "Deleted later")) }
        val saved = store.back()
        now -= 86_400_000
        store.edit { change(FOOD_ENTRY, id, oats(name = "Corrected")) }
        store.edit { delete(FOOD_ENTRY, gone) }
        store.restoreBackup(openBackup { saved.inputStream() })
        assertEquals(listOf("Corrected"), store.read { all(FOOD_ENTRY) }.map { it.data.name })
    }

    @Test
    fun bringingBackACancelledGoalDoesNotChangeTheCurrentOne() = runBlocking {
        val start = day("2031-05-01")
        val cut = store.edit { addVersion(GOAL, Goal(start, Goal.Phase.CUT, -350, null)) }
        store.edit { addVersion(GOAL, Goal(start, Goal.Phase.BULK, 225, null)) }
        val saved = store.back()
        store.edit { cancelPlanned(GOAL, cut, today = day("2031-04-05")) }
        val deletedRev = store.read { rev }
        store.restoreBackup(openBackup { saved.inputStream() }, bringBackDeleted = true)
        assertEquals(2, store.read { all(GOAL) }.size)
        assertEquals(Goal.Phase.BULK, store.read { inForce(GOAL, start) }!!.data.phase)
        assertTrue("a sync sends it", store.read { changes(deletedRev, rev) }.any { it.id == cut && it.json != null })
        val again = store.read { everything() }
        store.restoreBackup(openBackup { saved.inputStream() }, bringBackDeleted = true)
        assertEquals("restoring again changes nothing", again, store.read { everything() })
    }

    /** A reinstalled app counts its changes from 1 again, so only the time tells which version is newer. */
    @Test
    fun restoringAfterAReinstallKeepsNewerChoices() = runBlocking {
        fill()
        val day = day("2031-04-05")
        val goal = Goal(day, Goal.Phase.CUT, -350, null)
        store.edit { set(NUTRITION_DAY, NutritionDay(day, NutritionDay.Status.PARTIAL)) }
        store.edit { set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.SUNDAY)) }
        store.edit { addVersion(GOAL, goal) }
        val before = store.read { everything() }
        val saved = store.back()

        now = AT.toInstant().toEpochMilli() + 1000
        val fresh = reinstall()
        val metric = Preferences(WeightUnit.KG, WeekStart.MONDAY)
        val breakfast = fresh.edit { add(FOOD_ENTRY, oats(name = "Breakfast on the new phone")) }
        fresh.edit { set(NUTRITION_DAY, NutritionDay(day, NutritionDay.Status.FASTED)) }
        fresh.edit { set(PREFERENCES, metric) }
        fresh.edit { addVersion(GOAL, goal.copy(phase = Goal.Phase.BULK, weeklyChangeG = 225)) }
        fresh.back()
        val syncedRev = fresh.read { rev }
        fresh.restoreBackup(openBackup { saved.inputStream() })

        assertEquals("Breakfast on the new phone", fresh.read { get(FOOD_ENTRY, breakfast) }!!.data.name)
        assertEquals(NutritionDay.Status.FASTED, fresh.read { get(NUTRITION_DAY, day) }!!.data.status)
        assertEquals(metric, fresh.read { get(PREFERENCES) }!!.data)
        assertEquals("of two that start together, the newest", Goal.Phase.BULK, fresh.read { inForce(GOAL, day) }!!.data.phase)
        assertEquals(before.size + 2, fresh.read { everything() }.size)
        // A sync and the next backup both see everything that came back.
        val changed = fresh.read { changes(syncedRev, rev) }.map { it.kind to it.id }
        val keptFromPhone = setOf("nutrition_day" to "day-$day", "preferences" to "the-only-preferences")
        assertTrue(changed.containsAll(before.map { it.kind to it.id } - keptFromPhone))
        assertTrue(fresh.read { backupStatus() }.changedSince >= before.count { it.kind !in ESTIMATES } - keptFromPhone.size)
        assertTrue("the counter is past every record", fresh.read { rev >= everything().maxOf { it.rev } })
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
            "a long line" to zip("a".repeat(3_000_000)) to BadBackup.Reason.NOT_A_BACKUP,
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
