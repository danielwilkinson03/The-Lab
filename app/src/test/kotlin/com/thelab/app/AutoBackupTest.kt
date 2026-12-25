package com.thelab.app

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.app.job.JobScheduler
import com.thelab.core.data.LabStore
import com.thelab.core.data.PhoneCopies
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeighIn
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.OffsetDateTime

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AutoBackupTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val folder = File(app.filesDir, "backups")
    private val backup = AutoBackup(app, store, PhoneCopies(folder))
    private val now = OffsetDateTime.parse("2031-04-05T03:10:00+02:00")
    private val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Before
    fun allow() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private suspend fun weighIn() = store.edit { add(WEIGH_IN, WeighIn(LocalDate.parse("2031-04-05"), now, 80_150)) }

    /** A file where the folder should be makes every save fail. */
    private fun block() = folder.run { deleteRecursively(); writeText("in the way") }

    @Test
    fun savesOnlyWhenSomethingChanged() = runBlocking {
        assertTrue(backup.run(now))
        assertEquals("nothing is logged yet", 0, backup.copies.all().size)
        weighIn()
        assertTrue(backup.run(now))
        assertTrue(backup.run(now.plusDays(1)))
        assertEquals(listOf(now.toInstant()), backup.copies.all().map { it.at })
        weighIn()
        backup.run(now.plusDays(2))
        assertEquals(2, backup.copies.all().size)
        folder.deleteRecursively()
        backup.run(now.plusDays(3))
        assertEquals("a copy that went missing is made again", 1, backup.copies.all().size)
    }

    @Test
    fun warnsOnceADayFromTheSecondFailureUntilItWorks() = runBlocking {
        weighIn()
        block()
        assertFalse(backup.run(now))
        assertEquals(AutoBackup.Problem.OTHER, backup.problem.value)
        assertEquals("the first retry often works", 0, notifications.size())
        assertFalse(backup.run(now.plusMinutes(10)))
        val warning = notifications.getNotification(BACKUP_WARNING_ID)
        assertEquals("Backup failed", shadowOf(warning).contentTitle)
        assertEquals(BACKUP_LINK, shadowOf(warning.contentIntent).savedIntent.dataString)

        app.getSystemService(NotificationManager::class.java).cancelAll()
        backup.run(now.plusHours(6))
        assertEquals("not again on the same day", 0, notifications.size())
        // The app was closed meanwhile.
        val reopened = AutoBackup(app, store, PhoneCopies(folder))
        assertEquals(AutoBackup.Problem.OTHER, reopened.problem.value)
        reopened.run(now.plusDays(1))
        assertEquals(1, notifications.size())

        folder.delete()
        assertTrue(reopened.run(now.plusDays(1).plusHours(6)))
        assertNull(reopened.problem.value)
        assertEquals("the warning goes away", 0, notifications.size())
        assertNull(AutoBackup(app, store, PhoneCopies(folder)).problem.value)
    }

    @Test
    fun androidRunsItEvenWhenTheAppIsClosed() {
        BackupJob.schedule(app)
        val job = app.getSystemService(JobScheduler::class.java).getPendingJob(BackupJob.ID)!!
        assertTrue(job.isPeriodic && job.isPersisted)
        assertEquals(BackupJob::class.java.name, job.service.className)
    }
}
