package com.thelab.habits

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.thelab.core.FeatureVisibility
import com.thelab.core.data.AutoMode
import com.thelab.core.data.AutoTick
import com.thelab.core.data.Editor
import com.thelab.core.data.HABIT_CHECK
import com.thelab.core.data.HABIT_COUNT
import com.thelab.core.data.Habit
import com.thelab.core.data.HabitGoal
import com.thelab.core.data.LabStore
import com.thelab.core.data.REMINDER_TIMES
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeighIn
import com.thelab.core.data.automaticChanges
import com.thelab.core.Voice
import com.thelab.core.data.habitReminders
import com.thelab.core.data.saveHabit
import com.thelab.core.data.setHabitAmount
import com.thelab.core.data.setHabitDone
import com.thelab.core.data.setHabitReminder
import com.thelab.core.data.setMode
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Reminders and the widget on made-up habits at a made-up time. No screen of the app is open in any of these. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HabitsOutsideTest {
    @get:Rule
    val compose = createComposeRule()

    private val app: Application = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))

    // A Saturday, well before the real time, so that Android's own clock can't matter.
    private val today = LocalDate.of(2031, 4, 5)
    private val stretch = habit("Stretch")

    private fun habit(name: String, weekdays: List<DayOfWeek>? = DayOfWeek.entries.toList(), times: Int? = null, auto: AutoTick? = null) =
        Habit(today.minusDays(30), "habit-${name.lowercase()}", name, weekdays, times, auto)

    private fun at(time: String, day: LocalDate = today, zone: ZoneId = ZoneId.systemDefault()): ZonedDateTime = day.atTime(LocalTime.parse(time)).atZone(zone)

    private fun edit(block: Editor.() -> Unit) = runBlocking { store.edit(block) }

    private fun Editor.remind(habit: Habit, time: String) {
        saveHabit(habit)
        setHabitReminder(habit.habitId, LocalTime.parse(time))
    }

    private fun update(now: ZonedDateTime) = runBlocking { HabitsOutside.update(app, now) }

    private fun shown(): Map<String, Notification> = notifications.activeNotifications.associate { it.tag to it.notification }
    private fun titles() = shown().values.map { it.extras.getCharSequence(Notification.EXTRA_TITLE).toString() }.sorted()

    private fun nextReminder() = alarms.scheduledAlarms.singleOrNull { shadowOf(it.operation).savedIntent.dataString == "alarm:reminder" }
    private fun send(intent: Intent, now: ZonedDateTime) = runBlocking { HabitReceiver().handle(app, intent, now) }

    private fun checks() = runBlocking { store.read { all(HABIT_CHECK) } }.map { it.data.habitId to it.data.day }

    @Before
    fun allow() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    @Test
    fun remindsOnceAtItsTimeAndDoneTicksItWithoutOpeningTheApp() {
        edit { remind(stretch, "20:30") }
        update(at("12:00"))
        assertTrue(shown().isEmpty())
        assertEquals(at("20:30").toInstant().toEpochMilli(), nextReminder()!!.triggerAtMs)
        assertEquals(AlarmManager.RTC_WAKEUP, nextReminder()!!.type)
        assertTrue(nextReminder()!!.isAllowWhileIdle)

        send(shadowOf(nextReminder()!!.operation).savedIntent, at("20:30"))
        val reminder = shown().values.single()
        assertEquals(listOf("Stretch"), titles())
        assertEquals(REMINDERS_CHANNEL, reminder.channelId)
        assertEquals(at("20:30", today.plusDays(1)).toInstant().toEpochMilli(), nextReminder()!!.triggerAtMs)
        assertEquals("the lock screen doesn't say which", "Habit reminder", reminder.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertNull(reminder.publicVersion.actions)

        // Once swiped away it stays away.
        notifications.cancelAll()
        update(at("20:31"))
        assertTrue(shown().isEmpty())

        val done = reminder.actions.single()
        assertEquals("Done", done.title)
        repeat(2) { send(shadowOf(done.actionIntent).savedIntent, at("20:32")) }
        assertEquals(listOf(stretch.habitId to today), checks())
    }

    @Test
    fun aReminderLeavesOnceTheHabitIsDoneAnywhere() {
        val weighIn = habit("Weigh-in", auto = AutoTick.WEIGH_IN)
        edit {
            remind(stretch, "08:00")
            remind(weighIn, "08:00")
        }
        update(at("07:00"))
        update(at("08:00"))
        assertEquals(listOf("Stretch", "Weigh-in"), titles())
        assertNull("a habit that ticks itself has no button", shown().getValue(weighIn.habitId).actions)
        edit { setHabitDone(stretch.habitId, today, true) }
        update(at("08:05"))
        assertEquals(listOf("Weigh-in"), titles())
        edit { add(WEIGH_IN, WeighIn(today, at("08:06").toOffsetDateTime(), 80_000)) }
        update(at("08:06"))
        assertTrue(shown().isEmpty())
    }

    @Test
    fun staysQuietWhenThereIsNothingToDo() {
        val sunday = habit("Meal prep", listOf(DayOfWeek.SUNDAY)).copy(habitId = "habit-meal-prep")
        val twice = habit("Read", weekdays = null, times = 2)
        val protein = habit("Protein", auto = AutoTick.PROTEIN)
        val paused = habit("Cold shower").copy(habitId = "habit-shower", paused = true)
        edit {
            for (habit in listOf(stretch, sunday, twice, protein, paused)) remind(habit, "09:00")
            setHabitDone(stretch.habitId, today, true)
            for (day in 1L..2L) setHabitDone(twice.habitId, today.minusDays(day), true)
        }
        update(at("08:00"))
        update(at("09:00"))
        assertTrue("done, another day, enough this week, no target yet, paused: ${titles()}", shown().isEmpty())
        update(at("09:00", today.plusDays(1)))
        assertTrue("Meal prep" in titles() && "Stretch" in titles())
    }

    @Test
    fun aTimeThatHasPassedTodayWaitsForTomorrow() {
        edit { remind(habit("Read"), "20:00") }
        update(at("08:30"))
        edit { remind(stretch, "08:00") }
        update(at("09:00"))
        assertTrue(shown().isEmpty())
        update(at("20:00"))
        assertEquals(listOf("Read"), titles())
        update(at("08:00", today.plusDays(1)))
        assertTrue("Stretch" in titles())
    }

    @Test
    fun aPhoneThatWasOffCatchesUpForTodayOnly() {
        edit { remind(stretch, "08:00") }
        update(at("07:00", today.minusDays(3)))
        send(Intent(Intent.ACTION_BOOT_COMPLETED), at("10:00"))
        assertEquals(listOf("Stretch"), titles())
        send(shadowOf(shown().values.single().actions.single().actionIntent).savedIntent, at("10:01"))
        assertEquals(listOf(stretch.habitId to today), checks())
    }

    private val water = habit("Water").copy(goal = HabitGoal(8, "glasses"))
    private fun counts() = runBlocking { store.read { all(HABIT_COUNT) } }.map { it.data.day to it.data.amount }
    private fun Notification.says() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    @Test
    fun aReminderAddsAndFollowsTheAmountUntilItIsReached() {
        edit { remind(water, "20:00"); setHabitAmount(water.habitId, today, 6) }
        update(at("19:00"))
        update(at("20:00"))
        val first = shown().getValue(water.habitId)
        assertEquals("Not done yet · 6 of 8 glasses", first.says())
        val add = first.actions.single()
        assertEquals("Add 1", add.title)
        send(shadowOf(add.actionIntent).savedIntent, at("20:01"))
        val second = shown().getValue(water.habitId)
        assertEquals("Not done yet · 7 of 8 glasses", second.says())
        assertTrue("without a second sound", second.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals(0, first.flags and Notification.FLAG_ONLY_ALERT_ONCE)
        send(shadowOf(add.actionIntent).savedIntent, at("20:02"))
        assertTrue("it leaves once the amount is reached", shown().isEmpty())
        assertEquals(listOf(today to 8), counts())
    }

    @Test
    fun aReminderTalksInTheChosenVoiceAndKeepsItsNumbers() {
        edit { remind(water, "20:00"); setHabitAmount(water.habitId, today, 6) }
        update(at("19:00"))
        update(at("20:00"))
        val said = Voice.entries.map { voice ->
            Voice.choose(app, voice)
            update(at("20:01"))
            shown().getValue(water.habitId).also { assertEquals("Add 1", it.actions.single().title) }.says()
        }
        assertEquals("Not done yet · 6 of 8 glasses", said.first())
        assertEquals("each has its own words: $said", said.size, said.distinct().size)
        assertTrue("$said", said.all { it.endsWith(" · 6 of 8 glasses") })
        assertTrue("another voice is no news", shown().getValue(water.habitId).flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
    }

    @Test
    fun aSwipedReminderDoesNotComeBackWhenMoreIsCounted() {
        edit { remind(water, "20:00") }
        update(at("19:00"))
        update(at("20:00"))
        notifications.cancelAll()
        edit { setHabitAmount(water.habitId, today, 3) }
        update(at("20:05"))
        assertTrue(shown().isEmpty())
    }

    @Test
    fun aButtonFromBeforeTheHabitWasChangedDoesNothing() {
        edit { saveHabit(water) }
        send(HabitReceiver.tickIntent(water.habitId, today, true).setAction(HabitReceiver.TICK), at("12:00"))
        assertTrue(checks().isEmpty())
        edit { saveHabit(stretch) }
        send(HabitReceiver.addIntent(stretch.habitId, today, 1).setAction(HabitReceiver.TICK), at("12:00"))
        assertTrue(counts().isEmpty())
    }

    @Test
    fun eachTapOnTheWidgetAdds() {
        edit { saveHabit(water.copy(goal = HabitGoal(10, "minutes", 5))) }
        assertEquals(listOf("Water, 0 of 10 minutes, not done yet"), widget().said())
        for (n in 1..3) {
            tapFirstRow() // Reaches the receiver by itself here, and sending it again would count twice, as a second tap should.
            val deadline = System.nanoTime() + 10_000_000_000
            while (counts() != listOf(today to 5 * n)) assertTrue("tap $n: ${counts()}", System.nanoTime() < deadline).also { Thread.sleep(20) }
        }
        assertEquals(listOf("Water, 15 of 10 minutes, done"), widget().said())
        assertEquals("1 of 1 done", widget().text(R.id.done))
    }

    /** A late evening's habit must not land on the next day. */
    @Test
    fun aTapAfterMidnightCountsForTheDayOfTheReminder() {
        edit { remind(stretch, "23:30") }
        update(at("22:00"))
        update(at("23:30"))
        val night = at("00:20", today.plusDays(1))
        update(night)
        assertEquals("still there after midnight", listOf("Stretch"), titles())
        send(shadowOf(shown().values.single().actions.single().actionIntent).savedIntent, night)
        assertEquals(listOf(stretch.habitId to today), checks())
        assertTrue(shown().isEmpty())
    }

    @Test
    fun yesterdaysReminderIsGoneInTheMorning() {
        edit { remind(stretch, "23:30") }
        update(at("22:00"))
        update(at("23:30"))
        assertEquals(3.5 * 60 * 60_000, shown().values.single().timeoutAfter.toDouble(), 0.0)
        update(at("07:00", today.plusDays(1)))
        assertTrue(shown().isEmpty())
    }

    @Test
    fun aTripToAnotherTimeZoneKeepsTheTimeOnTheClock() {
        edit { remind(stretch, "20:00") }
        update(at("12:00", zone = ZoneId.of("America/Chicago")))
        val tokyo = ZoneId.of("Asia/Tokyo")
        send(Intent(Intent.ACTION_TIMEZONE_CHANGED), at("15:00", zone = tokyo))
        assertTrue(shown().isEmpty())
        assertEquals(at("20:00", zone = tokyo).toInstant().toEpochMilli(), nextReminder()!!.triggerAtMs)
    }

    @Test
    fun hidingOrRemovingRemindersTakesThemAway() {
        edit { remind(stretch, "08:00") }
        update(at("07:00"))
        update(at("08:00"))
        FeatureVisibility.load(app).setShown("habits.reminders", false)
        update(at("08:01"))
        assertTrue(shown().isEmpty())
        assertNull(nextReminder())
        FeatureVisibility.load(app).setShown("habits.reminders", true)
        update(at("08:02"))
        assertTrue("not a second time today", shown().isEmpty())
        assertEquals(at("08:00", today.plusDays(1)).toInstant().toEpochMilli(), nextReminder()!!.triggerAtMs)
        edit { setHabitReminder(stretch.habitId, null) }
        update(at("08:03"))
        assertNull(nextReminder())
    }

    @Test
    fun damagedDataNeitherCrashesNorTakesRemindersAway() {
        app.getDatabasePath("the-lab.db").apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(8192) { 7 })
        send(HabitReceiver.tickIntent(stretch.habitId, today, true).setAction(HabitReceiver.TICK), at("08:00"))
        assertEquals("Your saved data can't be read right now. Nothing was deleted.", widget().text(R.id.message))
    }

    @Test
    fun aReminderComesLaterWhenTheDataCannotBeReadAtItsTime() {
        edit { remind(stretch, "08:00") }
        update(at("07:00"))
        val database = SQLiteDatabase.openDatabase(app.getDatabasePath("the-lab.db").path, null, SQLiteDatabase.OPEN_READWRITE)
        database.use { it.execSQL("ALTER TABLE records RENAME TO away") }
        update(at("08:00"))
        assertTrue(shown().isEmpty())
        assertEquals(at("08:30").toInstant().toEpochMilli(), nextReminder()!!.triggerAtMs)
        SQLiteDatabase.openDatabase(app.getDatabasePath("the-lab.db").path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("ALTER TABLE away RENAME TO records") }
        update(at("08:30"))
        assertEquals(listOf("Stretch"), titles())
    }

    private val mornings = List(6) { "07:00" }
    private fun reminderTime() = runBlocking { store.read { habitReminders() } }[stretch.habitId]
    private fun choose(mode: AutoMode) = edit { setMode(REMINDER_TIMES, mode) }

    private fun usedAt(times: List<String>, reminder: String = "21:00") {
        edit { saveHabit(stretch) }
        runBlocking { app.usedAt(stretch.habitId, reminder, times, today) }
    }

    @Test
    fun aReminderOnlyMovesByItselfWhenAllowed() {
        usedAt(mornings)
        for (mode in listOf(null, AutoMode.ASK, AutoMode.OFF)) {
            mode?.let(::choose)
            update(at("05:00"))
            assertEquals(LocalTime.of(21, 0), reminderTime())
        }
        choose(AutoMode.DO_IT)
        update(at("05:00"))
        assertEquals(LocalTime.of(7, 0), reminderTime())
        assertEquals("the alarm follows at once", at("07:00").toInstant().toEpochMilli(), nextReminder()!!.triggerAtMs)
        val change = runBlocking { store.read { automaticChanges(today, 5) } }.single()
        assertEquals("Stretch reminder from 9:00 PM to 7:00 AM", change.data.title)
        assertEquals("You usually do it around 7:00 AM: 6 of the last 6 times.", change.data.why)
        assertTrue(change.canUndo)
        val rev = runBlocking { store.read { rev } }
        update(at("05:01"))
        assertEquals("and that was all", rev, runBlocking { store.read { rev } })
        update(at("07:00"))
        assertEquals(listOf("Stretch"), titles())
    }

    @Test
    fun movingAReminderNeverCostsTodaysOne() {
        usedAt(mornings)
        choose(AutoMode.DO_IT)
        update(at("12:00"))
        assertEquals("7:00 is over, so it waits", LocalTime.of(21, 0), reminderTime())
        update(at("21:00"))
        assertEquals("today's still came", listOf("Stretch"), titles())
        assertEquals("then it moved", LocalTime.of(7, 0), reminderTime())
        update(at("21:01"))
        assertEquals("and what is on screen stays", listOf("Stretch"), titles())
        assertEquals(at("07:00", today.plusDays(1)).toInstant().toEpochMilli(), nextReminder()!!.triggerAtMs)
    }

    @Test
    fun aTripToAnotherTimeZoneDoesNotMoveReminders() {
        usedAt(List(6) { "21:00" })
        choose(AutoMode.DO_IT)
        update(at("05:00"))
        for (hour in listOf(5, 6)) {
            update(at("0$hour:30", zone = ZoneOffset.ofHours(at("05:00").offset.totalSeconds / 3600 - 6)))
            assertEquals(LocalTime.of(21, 0), reminderTime())
        }
    }

    @Test
    fun hiddenRemindersStayWhereTheyAre() {
        usedAt(mornings)
        choose(AutoMode.DO_IT)
        FeatureVisibility.load(app).setShown(HabitsFeature.REMINDERS.id, false)
        update(at("05:00"))
        assertEquals(LocalTime.of(21, 0), reminderTime())
    }

    /** Draws the widget the way a Home Screen would. */
    private fun widget(now: ZonedDateTime = at("12:00"), width: Int = 380, height: Int = 400): View {
        val views = runBlocking { HabitWidgets.views(app, now) }
        val density = app.resources.displayMetrics.density
        fun exactly(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * density).toInt(), View.MeasureSpec.EXACTLY)
        val context = ContextThemeWrapper(app, android.R.style.Theme_DeviceDefault_DayNight)
        // Android fills the list only inside this view, but Robolectric's own version of it doesn't pass that on.
        return AppWidgetHostView(context).apply {
            addView(views.apply(context, this))
            measure(exactly(width), exactly(height))
            layout(0, 0, measuredWidth, measuredHeight)
        }
    }

    private fun View.text(id: Int) = findViewById<TextView>(id).takeIf { it.visibility == View.VISIBLE }?.text?.toString()
    private fun View.rows() = findViewById<ListView>(R.id.habits).run { (0 until childCount).map(::getChildAt) }
    private fun View.said() = rows().map { it.descriptionOfRow() }
    private fun View.descriptionOfRow() = (findViewById<View>(R.id.row)).contentDescription.toString()

    private fun tapFirstRow() {
        val list = widget().findViewById<ListView>(R.id.habits)
        list.performItemClick(list.getChildAt(0), 0, list.getItemIdAtPosition(0))
        shadowOf(app.mainLooper).idle()
    }

    private fun ticksSent() = shadowOf(app).broadcastIntents.filter { it.action == HabitReceiver.TICK }

    private fun fill() {
        val automatic = listOf(habit("Weigh-in", auto = AutoTick.WEIGH_IN), habit("Protein", auto = AutoTick.PROTEIN))
        // One at a time, as the owner would, because the list is in the order they were made.
        for (habit in listOf(stretch, habit("Read", weekdays = null, times = 5)) + automatic + habit("Vitamins") + habit("Meal", listOf(DayOfWeek.SUNDAY))) {
            edit { saveHabit(habit) }
        }
        edit {
            setHabitDone("habit-read", today, true)
            setHabitDone("habit-read", today.minusDays(1), true)
            add(WEIGH_IN, WeighIn(today, at("07:00").toOffsetDateTime(), 80_000))
        }
    }

    @Test
    fun theWidgetListsTodaysHabits() {
        fill()
        val widget = widget()
        assertEquals("2 of 5 done", widget.text(R.id.done))
        assertNull(widget.text(R.id.message))
        assertEquals(listOf("Stretch, not done yet", "Read, done", "Weigh-in, done", "Protein, not done yet", "Vitamins, not done yet"), widget.said())
    }

    @Test
    fun aTapOnTheWidgetTicksAndASecondOneTakesItBack() {
        edit { saveHabit(stretch) }
        shadowOf(AppWidgetManager.getInstance(app)).run { createWidget(HabitWidget::class.java, R.layout.habit_widget) }
        fun tap() {
            tapFirstRow()
            val sent = ticksSent().last()
            assertEquals(ComponentName(app, HabitReceiver::class.java), sent.component)
            repeat(2) { send(sent, at("12:01")) }
        }
        tap()
        assertEquals(listOf(stretch.habitId to today), checks())
        assertEquals("1 of 1 done", widget().text(R.id.done))
        tap()
        assertTrue(checks().isEmpty())
    }

    @Test
    fun theWidgetCannotTickWhatTicksItself() {
        val protein = habit("Protein", auto = AutoTick.PROTEIN)
        edit { saveHabit(protein) }
        tapFirstRow()
        // It must say "no habit". Without that, Android would repeat what this row held before the list was scrolled.
        val sent = ticksSent().single()
        assertTrue("$sent", sent.extras == null || sent.extras!!.isEmpty)
        send(sent, at("12:00"))
        // Such as a tap on a list from before the habit was changed.
        send(HabitReceiver.tickIntent(protein.habitId, today, true).setAction(HabitReceiver.TICK), at("12:00"))
        assertTrue(checks().isEmpty())
    }

    @Test
    fun theWidgetSaysWhyItIsEmpty() {
        assertEquals("No habits yet. Tap to add one.", widget().text(R.id.message))
        edit { saveHabit(habit("Meal", listOf(DayOfWeek.SUNDAY))) }
        assertEquals("Nothing is planned for today.", widget().text(R.id.message))
        assertEquals(listOf("Meal, not done yet"), widget(at("00:01", today.plusDays(1))).said())
        FeatureVisibility.load(app).setShown(HabitsFeature.id, false)
        assertEquals("Habits are hidden. Turn them back on in The Lab's Settings.", widget().text(R.id.message))
    }

    @Test
    fun theWidgetIsDrawnAgainAtMidnight() {
        update(at("12:00"))
        assertTrue("no widget, no alarm", alarms.scheduledAlarms.isEmpty())
        shadowOf(AppWidgetManager.getInstance(app)).createWidget(HabitWidget::class.java, R.layout.habit_widget)
        update(at("12:00"))
        assertEquals(at("00:00", today.plusDays(1)).toInstant().toEpochMilli(), alarms.scheduledAlarms.single().triggerAtMs)
    }

    private fun pictures(suffix: String) {
        val empty = widget(width = 280, height = 110)
        fill()
        edit { saveHabit(water); setHabitAmount(water.habitId, today, 5) }
        val wide = widget(height = 280)
        val tall = widget(width = 180, height = 300)
        val preview = View.inflate(ContextThemeWrapper(app, android.R.style.Theme_DeviceDefault_DayNight), R.layout.habit_widget_preview, null) as ViewGroup
        compose.setContent {
            LabTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                        AndroidView({ wide }, Modifier.size(380.dp, 280.dp))
                        AndroidView({ tall }, Modifier.size(180.dp, 300.dp))
                        AndroidView({ empty }, Modifier.size(280.dp, 110.dp))
                        AndroidView({ preview }, Modifier.size(380.dp, 160.dp))
                    }
                }
            }
        }
        compose.onNode(isRoot()).saveScreenshot("habits-widget-$suffix")
    }

    @Test
    fun light() = pictures("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = pictures("dark")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        pictures("large-text")
    }
}
