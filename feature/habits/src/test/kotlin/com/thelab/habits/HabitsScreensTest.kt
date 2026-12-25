package com.thelab.habits

import android.app.NotificationManager
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.AutoTick
import com.thelab.core.data.Editor
import com.thelab.core.data.HABIT
import com.thelab.core.data.HABIT_CHECK
import com.thelab.core.data.Habit
import com.thelab.core.data.LabStore
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeighIn
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.daysThrough
import com.thelab.core.data.habitReminders
import com.thelab.core.data.habits
import com.thelab.core.data.saveHabit
import com.thelab.core.data.setHabitDone
import com.thelab.core.data.setHabitReminder
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Uses the real screens on made-up habits. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class HabitsScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.now()
    private var screens by mutableStateOf(listOf<NavKey>(HabitsHome))

    private val navigator = object : Navigator {
        override fun open(screen: NavKey) {
            screens = screens + screen
        }

        override fun back() {
            screens = if (screens.size > 1) screens.dropLast(1) else listOf(HabitsHome)
        }
    }

    private fun edit(block: Editor.() -> Unit) = runBlocking { store.edit(block) }

    private fun habit(
        name: String, daysAgo: Long = 0, weekdays: List<DayOfWeek>? = DayOfWeek.entries.toList(), times: Int? = null, auto: AutoTick? = null, paused: Boolean = false,
    ) = Habit(today.minusDays(daysAgo), "habit-${name.lowercase().replace(' ', '-')}", name, weekdays, times, auto, paused)

    private fun fill() = edit {
        set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.MONDAY))
        val stretch = habit("Stretch", 60)
        val read = habit("Read 10 pages", 45, weekdays = null, times = 5)
        val tomorrow = habit("Meal prep", 30, listOf(today.plusDays(1).dayOfWeek))
        for (habit in listOf(stretch, read, habit("Weigh in", 40, auto = AutoTick.WEIGH_IN), habit("Hit protein", 10, auto = AutoTick.PROTEIN), tomorrow, habit("Cold shower", 90, paused = true))) saveHabit(habit)
        for ((n, day) in today.minusDays(60).daysThrough(today.minusDays(1)).withIndex()) {
            if (n % 7 != 3) setHabitDone(stretch.habitId, day, true)
            if (n > 15 && n % 3 != 0) setHabitDone(read.habitId, day, true)
        }
        for (n in 0L..20L) {
            val day = today.minusDays(n)
            if (n != 4L) add(WEIGH_IN, WeighIn(day, day.atTime(7, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime(), 80_000))
        }
    }

    private fun show(visibility: FeatureVisibility = FeatureVisibility()) = compose.setContent {
        CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
            LabTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    when (val screen = screens.last()) {
                        is HabitInfo -> HabitInfoScreen(screen, navigator)
                        is EditHabit -> EditHabitScreen(screen, navigator)
                        else -> HabitsScreen(navigator)
                    }
                }
            }
        }
    }

    private fun waitFor(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performClick()
    }

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun tick(name: String) = compose.onNode(hasContentDescription(name) and isToggleable())

    private fun checks() = runBlocking { store.read { all(HABIT_CHECK) } }.map { it.data.habitId to it.data.day }

    private fun versions() = runBlocking { store.read { all(HABIT) } }.map { it.data }

    @Test
    fun askClaudeSharesWhatIsOnThePage() {
        fill()
        show()
        waitFor("Stretch")
        picture("habits-ask-button")
        val habits = runBlocking { store.read { habits(today) } }
        val text = askAbout(habits, today, withStrength = true)!!
        compose.onNodeWithContentDescription("Ask Claude").performClick()
        waitFor("This is everything that gets shared.")
        compose.onNode(isDialog()).saveScreenshot("habits-ask-claude")
        compose.onNodeWithText(text).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        val listed = text.lines().filter { it.startsWith("- ") }
        assertEquals(5, listed.size)
        for (habit in habits.filterNot { it.habit.paused }) {
            compose.onNodeWithText(habit.summary(withStrength = true), substring = true).assertExists()
            val done = if (habit.isDoneToday) "done today" else if (habit.isForToday) "not done yet today" else "not needed today"
            assertTrue(text, "- ${habit.habit.name}: ${habit.summary(withStrength = true)} · $done" in listed)
        }
        assertFalse("the page doesn't show paused habits", "Cold shower" in text)
    }

    @Test
    fun askClaudeLeavesOutWhatThePageHides() {
        assertNull(askAbout(emptyList(), today, withStrength = true))
        edit { saveHabit(habit("Cold shower", paused = true)) }
        assertNull(askAbout(runBlocking { store.read { habits(today) } }, today, withStrength = true))
        edit { saveHabit(habit("Stretch")) }
        val text = askAbout(runBlocking { store.read { habits(today) } }, today, withStrength = false)!!
        assertFalse(text, "trength" in text)
    }

    @Test
    fun aFirstHabitIsMadeAndTickedWithOneTap() {
        show()
        waitFor("No habits yet")
        picture("habits-empty")
        tap("Add a habit")
        tap("Save")
        waitFor("Type a name first.")
        compose.onNode(hasSetTextAction()).performTextInput("Stretch ")
        tap("Certain days")
        tap("Save")
        waitFor("Pick at least one day.")
        tap("Times a week")
        tap("4")
        picture("habits-new")
        tap("Save")
        waitFor("0 of 4 this week · strength 0%")
        tick("Stretch").assertIsOff().performClick()
        waitFor("1 of 4 this week")
        tick("Stretch").assertIsOn()
        val saved = versions().single()
        assertEquals(listOf("Stretch", 4, null, today), listOf(saved.name, saved.timesAWeek, saved.weekdays, saved.effectiveFrom))
        assertEquals(listOf(saved.habitId to today), checks())
        tick("Stretch").performClick()
        waitFor("0 of 4 this week")
        assertTrue(checks().isEmpty())
    }

    @Test
    fun aHalfFilledFormAsksBeforeItIsThrownAway() {
        show()
        tap("Add a habit")
        waitFor("Who ticks it")
        compose.onNode(hasSetTextAction()).performTextInput("Stretch")
        compose.onNodeWithContentDescription("Back").performClick()
        tap("Keep editing")
        compose.onNodeWithText("Stretch").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        tap("Leave")
        waitFor("No habits yet")
    }

    private fun full(suffix: String) {
        fill()
        show()
        waitFor("Stretch")
        compose.onNodeWithText("Not needed today").assertExists()
        picture("habits-$suffix")
        tap("Stretch")
        waitFor("Strength")
        picture("habits-info-$suffix")
        compose.onNodeWithText("Pause habit").performScrollTo()
        picture("habits-info-end-$suffix")
        compose.onNodeWithText("Change habit").performScrollTo().performClick()
        waitFor("Who ticks it")
        picture("habits-change-$suffix")
    }

    @Test
    fun fullLight() = full("light")

    @Test
    @Config(qualifiers = "+night")
    fun fullDark() = full("dark")

    @Test
    fun fullLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        full("large-text")
    }

    @Test
    fun aForgottenDayIsFixedFromTheHistory() {
        edit { saveHabit(habit("Stretch", 10)) }
        show()
        tap("Stretch")
        val yesterday = today.minusDays(1).text(today)
        waitFor("History")
        compose.onNode(hasContentDescription(yesterday) and hasStateDescription("Missed")).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription(yesterday) and hasStateDescription("Done")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("habit-stretch" to today.minusDays(1)), checks())
        compose.onNodeWithContentDescription(yesterday).performClick()
        compose.waitUntil(10_000) { checks().isEmpty() }
    }

    @Test
    fun anAutomaticHabitTicksItselfAndCannotBeTapped() {
        show()
        tap("Add a habit")
        tap("Weigh-in")
        compose.onNodeWithText("Weigh in").assertExists()
        tap("Protein target")
        tap("Save")
        waitFor("Hit protein")
        edit { saveHabit(habit("Weigh in", auto = AutoTick.WEIGH_IN)) }
        waitFor("Weigh in")
        compose.onNode(hasContentDescription("Weigh in") and hasStateDescription("Not done yet, ticks itself")).assertExists()
        tick("Weigh in").assertDoesNotExist()
        edit { add(WEIGH_IN, WeighIn(today, today.atTime(7, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime(), 80_000)) }
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Weigh in") and hasStateDescription("Done")).fetchSemanticsNodes().isNotEmpty() }
        tap("Hit protein")
        waitFor("You have no protein target yet.")
        picture("habits-needs-target")
    }

    @Test
    fun pausingAndRenamingKeepHistory() {
        fill()
        val before = checks()
        show()
        tap("Stretch")
        waitFor("Pause habit")
        compose.onNodeWithText("Pause habit").performScrollTo().performClick()
        waitFor("Resume habit")
        compose.onNodeWithText("Change habit").performScrollTo().performClick()
        waitFor("Who ticks it")
        compose.onNode(hasSetTextAction()).performTextReplacement("read 10 PAGES")
        tap("Save")
        waitFor("There is already a habit with that name.")
        compose.onNode(hasSetTextAction()).performTextReplacement("Morning stretch")
        tap("Save")
        waitFor("Resume habit")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Show paused habits (2)")
        compose.onNodeWithText("Show paused habits (2)").performScrollTo().performClick()
        waitFor("Morning stretch")
        picture("habits-paused")
        assertEquals(before, checks())
        assertEquals(listOf(false, true, true), versions().filter { it.habitId == "habit-stretch" }.map { it.paused })
    }

    @Test
    fun theStrengthScoreCanBeHidden() {
        fill()
        show(FeatureVisibility(setOf("habits.strength")))
        waitFor("Stretch")
        compose.onNode(hasText("strength", substring = true)).assertDoesNotExist()
        tap("Stretch")
        waitFor("History")
        compose.onNodeWithText("Strength").assertDoesNotExist()
    }

    @Test
    fun theTodayCardTicksWithoutOpeningAnything() {
        var opened: NavKey? = null
        val card = object : Navigator {
            override fun open(screen: NavKey) {
                opened = screen
            }

            override fun back() = Unit
        }
        compose.setContent { LabTheme { Surface { Column { HabitsFeature.TodayCard(card) } } } }
        tap("No habits yet. Tap to add one.")
        assertEquals(HabitsHome, opened)
        opened = null
        fill()
        waitFor("1 of ")
        tick("Stretch").performClick()
        waitFor("2 of ")
        assertEquals(null, opened)
        picture("habits-today-card")
        tap("Stretch")
        assertEquals(HabitInfo("habit-stretch"), opened)
    }

    @Test
    fun aReminderIsSetWithTheHabitAndTakenAwayAgain() {
        fun saved() = runBlocking { store.read { habitReminders() } }.values.toList()
        val notifications = shadowOf(RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java))
        notifications.setNotificationsEnabled(false)
        show()
        tap("Add a habit")
        waitFor("Who ticks it")
        compose.onNode(hasSetTextAction()).performTextInput("Stretch")
        compose.onNodeWithText("Remind me").performScrollTo().performClick()
        waitFor("OK")
        compose.onNode(isDialog()).saveScreenshot("habits-choose-time")
        tap("Cancel")
        compose.onNodeWithText("Remind me").assertIsOff().performClick()
        tap("OK")
        waitFor("At 8:00 PM")
        compose.onNodeWithText("Remind me").assertIsOn()
        compose.onNodeWithText("At 8:00 PM").performScrollTo()
        picture("habits-reminder")
        tap("Save")
        waitFor("Your reminders can't show")
        picture("habits-reminders-blocked")
        assertEquals(listOf(LocalTime.of(20, 0)), saved())

        tap("Stretch")
        waitFor("Reminds you at 8:00 PM if it isn't done yet.")
        compose.onNodeWithText("Change habit").performScrollTo().performClick()
        waitFor("At 8:00 PM")
        compose.onNodeWithText("Remind me").performScrollTo().performClick()
        tap("Save")
        waitFor("Pause habit")
        assertTrue(saved().isEmpty())
        assertEquals("a reminder isn't part of a habit's history", 1, versions().size)
    }

    @Test
    fun remindersCanBeHidden() {
        edit {
            saveHabit(habit("Stretch"))
            setHabitReminder("habit-stretch", LocalTime.of(20, 0))
        }
        show(FeatureVisibility(setOf("habits.reminders")))
        waitFor("Stretch")
        compose.onNodeWithText("Your reminders can't show").assertDoesNotExist()
        tap("Stretch")
        waitFor("History")
        compose.onNode(hasText("Reminds you", substring = true)).assertDoesNotExist()
        compose.onNodeWithText("Change habit").performScrollTo().performClick()
        waitFor("Who ticks it")
        compose.onNodeWithText("Remind me").assertDoesNotExist()
        tap("Save")
        waitFor("Pause habit")
        assertEquals("hiding never deletes", 1, runBlocking { store.read { habitReminders() } }.size)
    }

    @Test
    fun damagedDataDoesNotCloseTheApp() {
        RuntimeEnvironment.getApplication().getDatabasePath("the-lab.db").apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(8192) { 7 })
        show()
        waitFor("Your saved data can't be read right now.")
    }
}
