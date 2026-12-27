package com.thelab.app

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import com.thelab.core.FeatureVisibility
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeighIn
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.weekReview
import com.thelab.core.ui.ASK_CLAUDE_PART
import com.thelab.weight.WeightFeature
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

/** The news that a week is ready, with made-up weigh-ins at made-up times. The app itself is never open. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WeekReadyTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val monday = LocalDate.of(2031, 4, 7)

    private fun at(day: LocalDate, time: String): ZonedDateTime = day.atTime(LocalTime.parse(time)).atZone(ZoneId.systemDefault())
    private fun update(day: LocalDate, time: String) = runBlocking { WeekReady.update(app, at(day, time)) }
    private fun news(): Notification? = notifications.activeNotifications.singleOrNull { it.id == WEEK_READY_ID }?.notification
    private fun Notification.text(key: String) = extras.getCharSequence(key).toString()
    private fun hide(id: String, hidden: Boolean = true) = FeatureVisibility.load(app).setShown(id, !hidden)
    private fun nextAlarm() = alarms.scheduledAlarms.single().triggerAtMs

    private fun weekStartsOn(start: WeekStart) = runBlocking { store.edit { set(PREFERENCES, Preferences(WeightUnit.LB, start)) } }

    @Before
    fun aMonthOfWeighIns() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        weekStartsOn(WeekStart.MONDAY)
        runBlocking {
            store.edit {
                for (n in 1L..35L) add(WEIGH_IN, WeighIn(monday.minusDays(n), at(monday.minusDays(n), "07:00").toOffsetDateTime(), 82_000 - 30 * n))
            }
        }
        update(monday.minusDays(2), "12:00")
    }

    @Test
    fun comesOnceOnTheFirstMorningOfTheWeek() {
        assertNull("not halfway through the week the app was installed in", news())
        assertEquals(at(monday, "09:00").toInstant().toEpochMilli(), nextAlarm())
        update(monday, "08:59")
        assertNull(news())
        update(monday, "09:04")
        val news = news()!!
        assertEquals("Your week is ready", news.text(Notification.EXTRA_TITLE))
        assertEquals("7 weigh-ins", news.text(Notification.EXTRA_TEXT))
        assertEquals("7 weigh-ins\nWeight trend: +0.4 lb over 7 days", news.text(Notification.EXTRA_BIG_TEXT))
        assertEquals(WEEK_READY_CHANNEL, news.channelId)
        assertEquals(REVIEW_LINK, shadowOf(news.contentIntent).savedIntent.dataString)
        assertEquals("Review with Claude", news.actions.single().title)
        assertEquals(COACHING_LINK, shadowOf(news.actions.single().actionIntent).savedIntent.dataString)
        assertNull("a locked screen shows no numbers", news.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertNull(news.publicVersion.actions)
        assertEquals(at(monday.plusWeeks(1), "09:00").toInstant().toEpochMilli(), nextAlarm())

        // Once swiped away it stays away, until the next week that has something in it.
        notifications.cancelAll()
        update(monday, "09:05")
        update(monday.plusDays(1), "10:00")
        assertNull(news())
        update(monday.plusWeeks(1), "09:00")
        assertNull("nothing was logged in that week", news())
        runBlocking { store.edit { add(WEIGH_IN, WeighIn(monday.plusWeeks(1), at(monday.plusWeeks(1), "07:00").toOffsetDateTime(), 82_000)) } }
        update(monday.plusWeeks(2), "09:00")
        assertEquals("1 weigh-in", news()!!.text(Notification.EXTRA_TEXT))
    }

    @Test
    fun saysWhenSomethingWaitsForAnAnswer() {
        runBlocking {
            store.edit {
                for (n in 1L..14L) add(FOOD_ENTRY, FoodEntry(monday.minusDays(n), at(monday.minusDays(n), "12:00").toOffsetDateTime(), "Made-up day", null, "made_up", null, null, null, Nutrients.UNKNOWN.copy(energyCal = if (n == 3L) 500_000 else 2_500_000)))
            }
        }
        update(monday, "09:00")
        assertEquals("1 day looks low", news()!!.text(Notification.EXTRA_TEXT))
        assertEquals("1 day looks low\nFood on 7 days · 7 weigh-ins\nWeight trend: +0.4 lb over 7 days", news()!!.text(Notification.EXTRA_BIG_TEXT))
        assertNull("a locked screen says nothing about it", news()!!.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
    }

    @Test
    fun aPhoneThatWasOffCatchesUpForThreeDays() {
        update(monday.plusDays(2), "20:00")
        assertNotNull(news())
        notifications.cancelAll()
        update(monday.plusWeeks(1).plusDays(3), "09:00")
        assertNull(news())
    }

    @Test
    fun aWeekThatWasLookedAtIsNoNews() = runBlocking {
        val lastWeek = store.read { weekReview(monday, 1) }
        update(monday, "09:00")
        WeekReady.seen(app, lastWeek)
        assertNull("it leaves", news())
        update(monday, "09:01")
        assertNull("and doesn't come back", news())
    }

    @Test
    fun lookingBeforeNineIsEnough() = runBlocking {
        WeekReady.seen(app, store.read { weekReview(monday, 1) })
        update(monday, "09:00")
        assertNull(news())
    }

    @Test
    fun followsWhatIsHidden() {
        hide(ASK_CLAUDE_PART.id)
        update(monday, "09:00")
        assertNull(news()!!.actions)

        for (part in listOf(WEEK_READY_PART, WEEKLY_REVIEW_PART)) {
            hide(part.id)
            update(monday, "09:10")
            assertNull(news())
            assertEquals(0, alarms.scheduledAlarms.size)
            hide(part.id, hidden = false)
            update(monday, "09:11")
            assertNull("not halfway through a week", news())
            assertEquals(1, alarms.scheduledAlarms.size)
        }

        runBlocking { store.edit { add(WEIGH_IN, WeighIn(monday, at(monday, "07:00").toOffsetDateTime(), 82_000)) } }
        hide(WeightFeature.id)
        update(monday.plusWeeks(1), "09:00")
        assertNull("all that was logged is hidden", news())
    }

    @Test
    fun anotherFirstDayOfTheWeekDoesNotRepeatIt() {
        update(monday, "09:00")
        notifications.cancelAll()
        for (start in listOf(WeekStart.SUNDAY, WeekStart.SATURDAY, WeekStart.MONDAY)) {
            weekStartsOn(start)
            update(monday, "12:00")
            assertNull("$start", news())
        }
        runBlocking { store.edit { add(WEIGH_IN, WeighIn(monday, at(monday, "07:00").toOffsetDateTime(), 82_000)) } }
        weekStartsOn(WeekStart.SUNDAY)
        update(monday.plusDays(6), "09:00")
        assertNotNull("the next week still comes", news())
    }

    @Test
    fun aClockThatWasWrongDoesNotSilenceIt() {
        update(monday.plusYears(3), "09:00")
        update(monday.minusDays(1), "12:00")
        update(monday, "09:00")
        assertNotNull(news())
    }

    @Test
    fun theAlarmAndARestartReachIt() {
        val alarm = shadowOf(alarms.scheduledAlarms.single().operation).savedIntent
        assertEquals(WeekReadyReceiver::class.java.name, alarm.component!!.className)
        val receivers = app.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(app.packageName), 0)
        assertEquals(1, receivers.count { it.activityInfo.name == WeekReadyReceiver::class.java.name })
    }
}
