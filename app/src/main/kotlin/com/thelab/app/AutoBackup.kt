package com.thelab.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.thelab.core.data.LabStore
import com.thelab.core.data.PhoneCopies
import com.thelab.core.data.isReadable
import com.thelab.core.data.saveCopy
import com.thelab.core.openAppAt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.Duration
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit

/** Opens Settings, where the backups are. */
internal const val BACKUP_LINK = "the-lab:backup"

/** The owner can change how it sounds in Android's settings. Never rename it: that undoes their choice. */
internal const val BACKUP_CHANNEL = "backup_problems"

internal const val BACKUP_WARNING_ID = 20

/** Less room than this is taken as the reason that a save failed. */
private const val LITTLE_ROOM = 20_000_000L

/** Saves a backup on the phone by itself after anything changed, and warns the owner when that fails. */
class AutoBackup(private val app: Context, val store: LabStore, val copies: PhoneCopies) {
    enum class Problem(val text: String) {
        UNREADABLE("Your saved data can't be read, so it can't be backed up. Nothing was deleted, and your earlier backups are in Settings."),
        NO_ROOM("The last automatic backup failed because the phone is almost full. Free up some space, and the app will try again."),
        OTHER("The last automatic backup failed. The app keeps trying."),
    }

    private val saved = app.getSharedPreferences("auto_backup", Context.MODE_PRIVATE)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val oneAtATime = Mutex()
    private val current = MutableStateFlow(saved.getString("problem", null)?.let { name -> Problem.entries.find { it.name == name } })

    /** Why the last try failed, until one works. */
    val problem: StateFlow<Problem?> = current.asStateFlow()

    /** Saves a copy if anything changed since the last one. Returns false if it should be tried again soon. */
    suspend fun run(now: OffsetDateTime = OffsetDateTime.now()): Boolean = oneAtATime.withLock {
        attempt(now) { if (isBehind()) store.saveCopy(copies, now) }
    }

    /** For the owner's own button: saves a copy even if nothing changed. Returns whether it worked. */
    suspend fun saveNow(now: OffsetDateTime = OffsetDateTime.now()): Boolean = oneAtATime.withLock {
        attempt(now) { store.saveCopy(copies, now) }
    }

    private suspend fun isBehind() = store.read { backupStatus(automatic = true) }.run { changedSince > 0 || (at != null && copies.all().isEmpty()) }

    private suspend fun attempt(now: OffsetDateTime, save: suspend () -> Unit): Boolean = try {
        save()
        current.value = null
        saved.edit().clear().apply()
        notifications.cancel(BACKUP_WARNING_ID)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Only the type: a message could quote what was logged.
        Log.w("AutoBackup", "Backup failed: ${e.javaClass.simpleName}")
        failed(now)
        false
    }

    private suspend fun failed(now: OffsetDateTime) {
        val problem = when {
            !store.isReadable() -> Problem.UNREADABLE
            app.filesDir.usableSpace < LITTLE_ROOM -> Problem.NO_ROOM
            else -> Problem.OTHER
        }
        current.value = problem
        val failures = saved.getInt("failures", 0) + 1
        val today = now.toLocalDate().toString()
        // The second try comes within minutes, and often works. After that, once a day is enough.
        val warn = failures >= 2 && saved.getString("warned", null) != today
        saved.edit().putString("problem", problem.name).putInt("failures", failures).apply { if (warn) putString("warned", today) }.apply()
        if (warn) warn(problem)
    }

    // Does nothing until the owner allows notifications. The Today screen shows the problem either way.
    @SuppressLint("MissingPermission")
    private fun warn(problem: Problem) {
        notifications.createNotificationChannel(
            NotificationChannel(BACKUP_CHANNEL, "Backup problems", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "When the app can't save its automatic backup."
            },
        )
        notifications.notify(
            BACKUP_WARNING_ID,
            Notification.Builder(app, BACKUP_CHANNEL)
                .setSmallIcon(R.drawable.ic_settings)
                .setContentTitle("Backup failed")
                .setContentText(problem.text)
                .setStyle(Notification.BigTextStyle().bigText(problem.text))
                .setAutoCancel(true)
                .setContentIntent(openAppAt(app, BACKUP_LINK))
                .build(),
        )
    }

    /** Call once when the app starts. */
    fun keepUpToDate() {
        BackupJob.schedule(app)
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            // After the first screen is up. This catches up when Android didn't run the job, such as after "Force stop".
            delay(5_000)
            val newest = copies.all().firstOrNull()
            if (newest == null || Duration.between(newest.at, OffsetDateTime.now().toInstant()).abs() > Duration.ofDays(1)) run()
        }
    }

    companion object {
        @SuppressLint("StaticFieldLeak") // Only ever holds the app itself.
        private var current: Pair<Context, AutoBackup>? = null

        /** The app's one automatic backup. */
        @Synchronized
        fun of(context: Context): AutoBackup {
            val app = context.applicationContext
            current?.let { (owner, backup) -> if (owner === app) return backup }
            return AutoBackup(app, LabStore.of(app), PhoneCopies(File(app.filesDir, "backups"))).also { current = app to it }
        }
    }
}

/** Android starts this a few times a day, even if the app is closed. */
class BackupJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            var done = false
            try {
                done = AutoBackup.of(this@BackupJob).run()
            } finally {
                jobFinished(params, !done)
            }
        }
        return true
    }

    /** A save that has begun still finishes, or leaves no trace. */
    override fun onStopJob(params: JobParameters) = true

    override fun onDestroy() = scope.cancel()

    companion object {
        // Android remembers waiting jobs by this number, also across updates. Never reuse it for something else.
        // The sync to Claude has 4101 and 4102.
        internal const val ID = 4201

        fun schedule(app: Context) {
            val jobs = app.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(ID) != null) return // Starting over at every app start would keep pushing it back.
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(app, BackupJob::class.java))
                    .setPeriodic(TimeUnit.HOURS.toMillis(6))
                    .setBackoffCriteria(TimeUnit.MINUTES.toMillis(10), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .setPersisted(true)
                    .build(),
            )
        }
    }
}
