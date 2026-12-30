package com.thelab.app

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import com.thelab.core.FeatureVisibility
import com.thelab.core.Voice
import com.thelab.core.data.LabStore
import com.thelab.core.data.LifePause
import com.thelab.core.data.endLifePause
import com.thelab.core.data.startExperiment
import com.thelab.core.data.startLifePause
import com.thelab.core.data.stopExperiment
import com.thelab.workouts.WorkoutsFeature
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The morning message of a made-up experiment. The app itself is never open. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ExperimentMorningsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val monday = LocalDate.of(2031, 4, 7)

    private fun at(day: LocalDate, time: String): ZonedDateTime = day.atTime(LocalTime.parse(time)).atZone(ZoneId.systemDefault())
    private fun update(day: LocalDate, time: String) = runBlocking { ExperimentMornings.update(app, at(day, time)) }
    private fun news(): Notification? = notifications.activeNotifications.singleOrNull { it.id == EXPERIMENT_ID }?.notification
    private fun title() = news()?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    private fun nextAlarm() = alarms.scheduledAlarms.singleOrNull()?.triggerAtMs
    private fun morning(day: LocalDate) = at(day, "08:00").toInstant().toEpochMilli()

    private lateinit var id: String

    @Before
    fun startedOnMondayAtNoon() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        update(monday, "11:00")
        assertNull("nothing to wait for", nextAlarm())
        id = runBlocking { store.edit { startExperiment(caffeine(monday), monday)!! } }
        update(monday, "12:00")
    }

    @Test
    fun comesOnceEachMorning() {
        assertNull("the page just said it", news())
        assertEquals(morning(monday.plusDays(1)), nextAlarm())
        update(monday.plusDays(1), "07:59")
        assertNull(news())
        update(monday.plusDays(1), "08:03")
        val news = news()!!
        assertEquals("Have caffeine before lifting", title())
        assertEquals("Week 1 of 8, day 2. On days you lift.", news.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(EXPERIMENT_LINK, shadowOf(news.contentIntent).savedIntent.dataString)
        assertNull("a locked screen says nothing about it", news.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(morning(monday.plusDays(2)), nextAlarm())
        notifications.cancelAll()
        update(monday.plusDays(1), "12:00")
        assertNull("once is enough", news())
        update(monday.plusDays(7), "08:00")
        assertEquals("No caffeine before lifting", title())
    }

    @Test
    fun sleepsWhileOnHold() {
        update(monday.plusDays(1), "08:00")
        runBlocking { store.edit { startLifePause(LifePause.Reason.TRAVELING, monday.plusDays(1)) } }
        update(monday.plusDays(1), "09:00")
        assertNull("it leaves", news())
        assertNull(nextAlarm())
        runBlocking { store.edit { endLifePause(monday.plusDays(5)) } }
        update(monday.plusDays(5), "10:00")
        assertEquals("Have caffeine before lifting", title())
        assertEquals(morning(monday.plusDays(6)), nextAlarm())
    }

    @Test
    fun saysOnceThatThereIsAnAnswer() {
        runBlocking { store.edit { addWorkouts(caffeine(monday), monday.plusDays(56), 0.05) } }
        update(monday.plusDays(55), "08:00")
        assertEquals("No caffeine before lifting", title())
        update(monday.plusDays(56), "07:00")
        assertEquals(morning(monday.plusDays(56)), nextAlarm())
        update(monday.plusDays(56), "08:00")
        assertEquals("Your experiment is done", title())
        assertNull(nextAlarm())
        notifications.cancelAll()
        update(monday.plusDays(57), "08:00")
        assertNull(news())
    }

    @Test
    fun everyVoiceSaysTheSameOnBothKindsOfDays() {
        fun text() = news()!!.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        for ((turn, voice) in Voice.entries.withIndex()) {
            Voice.choose(app, voice)
            val day = monday.plusDays(1L + turn)
            update(day, "08:00")
            assertEquals("Have caffeine before lifting", title())
            val with = text().removePrefix("Week 1 of 8, day ${turn + 2}. On days you lift.")
            update(day.plusDays(7), "08:00")
            assertEquals("No caffeine before lifting", title())
            assertEquals("Week 2 of 8, day ${turn + 2}. On days you lift.$with", text())
            assertEquals(voice == Voice.PLAIN, with.isEmpty())
        }
    }

    @Test
    fun stopsWithTheExperimentAndWhatIsHidden() {
        for (part in listOf(EXPERIMENTS_PART.id, EXPERIMENT_MORNING_PART.id, WorkoutsFeature.id)) {
            update(monday.plusDays(1), "07:00")
            assertNotNull(nextAlarm())
            FeatureVisibility.load(app).setShown(part, false)
            update(monday.plusDays(1), "08:00")
            assertNull(part, news())
            assertNull(part, nextAlarm())
            FeatureVisibility.load(app).setShown(part, true)
        }
        update(monday.plusDays(2), "08:00")
        assertNotNull(news())
        runBlocking { store.edit { stopExperiment(id, monday.plusDays(2)) } }
        update(monday.plusDays(2), "08:30")
        assertNull(news())
        assertNull(nextAlarm())
    }

    @Test
    fun theAlarmAndARestartReachIt() {
        val alarm = shadowOf(alarms.scheduledAlarms.single().operation).savedIntent
        assertEquals(ExperimentReceiver::class.java.name, alarm.component!!.className)
        val receivers = app.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(app.packageName), 0)
        assertEquals(1, receivers.count { it.activityInfo.name == ExperimentReceiver::class.java.name })
    }
}
