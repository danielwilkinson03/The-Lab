package com.thelab.food.usual

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import com.thelab.core.FeatureVisibility
import com.thelab.core.Voice
import com.thelab.core.data.AutoMode
import com.thelab.core.data.Editor
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.LabStore
import com.thelab.core.data.NUTRITION_DAY
import com.thelab.core.data.NutritionDay
import com.thelab.core.data.PLANNED_FOOD
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.setMode
import com.thelab.food.log.FoodLog
import com.thelab.food.log.TODAY
import com.thelab.food.log.chicken
import com.thelab.food.log.eggs
import com.thelab.food.log.milk
import com.thelab.food.log.oats
import com.thelab.food.log.rice
import com.thelab.food.log.time
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The notifications for made-up meals at a made-up time. No screen of the app is open in any of these. */
@RunWith(RobolectricTestRunner::class)
class UsualMealAsksTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))

    private val breakfasts = (1L..6L).flatMap { listOf(oats(it, "08:00"), milk(it, "08:01")) }

    private fun <T> edit(block: Editor.() -> T) = runBlocking { store.edit(block) }
    private fun eat(foods: List<FoodEntry>) = edit { foods.map { add(FOOD_ENTRY, it) } }
    private fun update(at: String, day: LocalDate = TODAY) = runBlocking { UsualMealAsks.update(app, time(at, day)) }
    private fun send(intent: Intent, at: String, day: LocalDate = TODAY) = runBlocking { UsualMealReceiver().handle(app, intent, time(at, day)) }
    private fun shown(): List<Notification> = notifications.activeNotifications.map { it.notification }
    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    private fun Notification.button() = shadowOf(actions.single().actionIntent).savedIntent
    private fun eaten(day: LocalDate = TODAY) = runBlocking { store.read { between(FOOD_ENTRY, day, day) } }.map { it.data }
    private fun nextTime() = alarms.scheduledAlarms.singleOrNull()?.triggerAtMs
    private fun millis(at: String, day: LocalDate = TODAY) = time(at, day).toInstant().toEpochMilli()

    @Before
    fun allow() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    @Test
    fun anotherVoiceChangesTheTitleOnly() {
        Voice.choose(app, Voice.SERGEANT)
        eat(breakfasts)
        update("08:00")
        assertEquals("Chow time. Your usual breakfast", shown().single().title())
        assertEquals("410 kcal  ·  Rolled oats, Milk, 2%", shown().single().text())
        assertEquals("Usual meal", shown().single().publicVersion.title())
    }

    @Test
    fun comesOnceAtItsTimeAndOneTapLogsItWithUndo() {
        eat(breakfasts)
        update("07:00")
        assertTrue(shown().isEmpty())
        assertEquals(millis("08:00"), nextTime())
        assertEquals(AlarmManager.RTC_WAKEUP, alarms.scheduledAlarms.single().type)

        send(shadowOf(alarms.scheduledAlarms.single().operation).savedIntent, "08:00")
        val ask = shown().single()
        assertEquals("Your usual breakfast", ask.title())
        assertEquals("410 kcal  ·  Rolled oats, Milk, 2%", ask.text())
        assertEquals("Log it", ask.actions.single().title)
        assertEquals("the lock screen doesn't say what", "Usual meal", ask.publicVersion.title())
        assertNull(ask.publicVersion.actions)
        assertTrue("nothing is logged without a tap", eaten().isEmpty())
        assertEquals("tomorrow's comes next", millis("08:00", TODAY.plusDays(1)), nextTime())

        repeat(2) { send(ask.button(), "08:12") }
        assertEquals(setOf(oats(0, "08:12"), milk(0, "08:12")), eaten().toSet())
        val logged = shown().single()
        assertEquals("Logged 2 foods" to "410 kcal", logged.title() to logged.text())
        assertTrue("without a second sound", logged.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        val change = runBlocking { store.read { automaticChanges(TODAY, 10) } }.single()
        assertEquals("Logged 2 foods", change.data.title)
        assertEquals("Usually around 8:00 AM. You tapped Log it in the notification.", change.data.why)
        assertTrue(change.canUndo && !change.data.byItself)

        repeat(2) { send(logged.button(), "08:13") }
        assertTrue(eaten().isEmpty())
        assertEquals("the days before stay", 2, eaten(TODAY.minusDays(1)).size)
        update("08:14")
        assertTrue("it doesn't ask again: ${shown().map { it.title() }}", shown().none { it.title().startsWith("Your usual") })
    }

    @Test
    fun undoInTheAppWorksToo() {
        eat(breakfasts)
        update("08:00")
        send(shown().single().button(), "08:01")
        val log = FoodLog.of(app)
        assertEquals("Logged 2 foods", log.lastChange!!.text)
        edit { log.lastChange!!.revert(this) }
        assertTrue(eaten().isEmpty())
    }

    @Test
    fun undoNeverTouchesFoodThatWasChangedSince() {
        eat(breakfasts)
        update("08:00")
        send(shown().single().button(), "08:01")
        edit { between(FOOD_ENTRY, TODAY, TODAY).first().let { change(FOOD_ENTRY, it.id, it.data.copy(energyCal = 300_000)) } }
        send(shown().single().button(), "08:02")
        assertEquals(2, eaten().size)
        assertEquals("Nothing to undo", shown().single().title())
    }

    @Test
    fun aLateTapCountsForItsUsualTime() {
        eat(breakfasts)
        update("08:00")
        send(shown().single().button(), "10:30")
        assertEquals(setOf(oats(0, "08:00"), milk(0, "08:00")), eaten().toSet())
    }

    @Test
    fun leavesOnceItIsLoggedAnywhere() {
        eat(breakfasts)
        update("08:00")
        val old = shown().single()
        eat(listOf(oats(0, "08:05")))
        update("08:05")
        assertTrue(shown().isEmpty())
        send(old.button(), "08:06")
        assertEquals("a tap on one that was still on screen adds nothing", 1, eaten().size)
    }

    @Test
    fun staysAwayWhenItWasSwipedAndGoesAfterAWhile() {
        eat(breakfasts)
        update("08:00")
        assertEquals(3 * 60 * 60_000L, shown().single().timeoutAfter)
        notifications.cancelAll()
        eat(listOf(chicken(0, "06:00")))
        update("08:20")
        assertTrue(shown().isEmpty())
    }

    @Test
    fun aPhoneThatWasOffCatchesUpWithinTheHour() {
        eat(breakfasts)
        send(Intent(Intent.ACTION_BOOT_COMPLETED), "09:10")
        assertTrue(shown().isEmpty())
        send(Intent(Intent.ACTION_BOOT_COMPLETED), "08:40", TODAY.plusDays(1))
        assertEquals("Your usual breakfast", shown().single().title())
    }

    @Test
    fun staysQuietWhenItMakesNoSense() {
        eat(breakfasts)
        edit { set(NUTRITION_DAY, NutritionDay(TODAY, NutritionDay.Status.FASTED)) }
        update("08:00")
        assertTrue("a fasted day", shown().isEmpty())
        edit { clear(NUTRITION_DAY, TODAY); add(PLANNED_FOOD, eggs(0, "08:00")) }
        update("08:01")
        assertTrue("something else is planned", shown().isEmpty())
        FeatureVisibility.load(app).setShown("food.plan", false)
        update("08:02")
        assertEquals("the plan is hidden", 1, shown().size)
        FeatureVisibility.load(app).setShown("food", false)
        update("08:03")
        assertTrue("the Food tab is hidden", shown().isEmpty())
        assertNull(nextTime())
    }

    @Test
    fun offTakesItAwayAndStopsTheAlarm() {
        eat(breakfasts)
        update("08:00")
        edit { setMode(USUAL_MEALS, AutoMode.OFF) }
        update("08:01")
        assertTrue(shown().isEmpty())
        assertNull(nextTime())
        assertTrue("it can never be set to log by itself", AutoMode.DO_IT !in USUAL_MEALS.modes)
    }

    @Test
    fun withoutPermissionItStillComesOnceAllowed() {
        eat(breakfasts)
        shadowOf(notifications).setNotificationsEnabled(false)
        update("08:00")
        assertTrue(shown().isEmpty())
        shadowOf(notifications).setNotificationsEnabled(true)
        update("08:10")
        assertEquals(1, shown().size)
    }

    @Test
    fun severalMealsEachHaveTheirOwn() {
        eat(breakfasts + (1L..6L).flatMap { listOf(chicken(it, "10:00"), rice(it, "10:00")) })
        update("08:00")
        update("10:00")
        assertEquals(listOf("Your usual 10 AM meal", "Your usual breakfast"), shown().map { it.title() }.sorted())
        val second = shown().single { it.title().contains("10 AM") }
        send(second.button(), "10:01")
        assertEquals(setOf(chicken(0, "10:01"), rice(0, "10:01")), eaten().toSet())
        assertEquals(1, shown().count { it.title().startsWith("Your usual") })
    }
}
