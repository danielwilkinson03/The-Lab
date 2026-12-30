package com.thelab.app

import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.thelab.core.Voice
import com.thelab.core.data.CUSTOM_FOOD
import com.thelab.core.data.CustomFood
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Habit
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.PROPOSAL
import com.thelab.core.data.Proposal
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.saveHabit
import com.thelab.core.link
import com.thelab.core.openAppAt
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZonedDateTime

/** Opens the real app and uses it the way a person would. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class AppTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    private fun openMenu() = app.onNodeWithContentDescription("Menu").performClick()

    private fun tapTab(label: String) {
        openMenu()
        app.onNode(hasText(label) and isSelectable()).performClick()
    }

    private fun assertOnScreen(title: String) = app.onNode(hasText(title) and isHeading()).assertIsDisplayed()

    private fun openSettings() {
        tapTab("Today")
        app.onNodeWithContentDescription("Settings").performClick()
        assertOnScreen("Settings")
    }

    private fun saveEveryTab(suffix: String) {
        for (tab in listOf("Today", "Food", "Weight", "Workouts", "Habits")) {
            tapTab(tab)
            assertOnScreen(tab)
            app.onNode(isRoot()).saveScreenshot("${tab.lowercase()}-$suffix")
            openMenu()
            app.onNode(isRoot()).saveScreenshot("menu-${tab.lowercase()}-$suffix")
            app.onNodeWithContentDescription("Close menu").performClick()
        }
        openSettings()
        app.onNode(isRoot()).saveScreenshot("settings-$suffix")
    }

    @Test
    fun theVoiceIsPickedInSettingsWithAnExample() {
        openSettings()
        for (voice in Voice.entries) {
            val chip = app.onNode(hasText(voice.label) and isSelectable())
            chip.performScrollTo().performClick()
            val example = VOICE_EXAMPLE.inVoice(voice, 0)!!
            for (fact in listOf("5 lb", "190 lb", "22 g")) assertEquals("$voice: $example", true, fact in example)
            app.onNodeWithText(example).performScrollTo().assertIsDisplayed()
            assertEquals(voice, Voice.of(app.activity))
            app.onNode(isRoot()).saveScreenshot("settings-voice-${voice.name.lowercase()}")
        }
    }

    @Test
    fun everyTabOpens() = saveEveryTab("light")

    @Test
    @Config(qualifiers = "+night")
    fun everyTabOpensInDarkMode() = saveEveryTab("dark")

    @Test
    fun largeTextStillFits() {
        RuntimeEnvironment.setFontScale(1.5f)
        app.activityRule.scenario.recreate()
        saveEveryTab("large-text")
    }

    @Test
    fun todayCardOpensItsTabAndBackReturns() {
        assertOnScreen("Today")
        // The cards above get their real height once saved data is read. A tap before that could land on another card.
        app.waitUntil(10_000) { app.onAllNodes(hasText("Nothing logged yet.")).fetchSemanticsNodes().isNotEmpty() }
        app.onNode(hasText("Workouts") and hasClickAction() and !isSelectable()).performScrollTo().performClick()
        assertOnScreen("Workouts")
        app.runOnUiThread { app.activity.onBackPressedDispatcher.onBackPressed() }
        assertOnScreen("Today")
    }

    @Test
    fun tabIsRememberedWhenAndroidRestartsTheScreen() {
        tapTab("Habits")
        app.activityRule.scenario.recreate()
        assertOnScreen("Habits")
    }

    /** The goal for the food log is 3 taps or fewer, counted from opening the app. */
    @Test
    fun aUsualMealTakesTwoTapsFromOpeningTheApp() {
        val store = LabStore.of(app.activity)
        val now = ZonedDateTime.now()
        fun food(name: String, at: ZonedDateTime) = FoodEntry(
            at.toLocalDate(), at.toOffsetDateTime(), name, null, "made_up", 1.0, "1 cup", null, Nutrients(200_000, 10_000, 20_000, 5_000, null),
        )
        runBlocking {
            store.edit {
                for (daysAgo in 1L..3L) for (name in listOf("Oats", "Milk")) add(FOOD_ENTRY, food(name, now.minusDays(daysAgo)))
            }
        }
        tapTab("Food")
        app.waitUntil(10_000) { app.onAllNodes(hasText("Log this meal")).fetchSemanticsNodes().isNotEmpty() }
        app.onNodeWithText("Log this meal").performClick()
        app.waitUntil(10_000) { app.onAllNodes(hasText("Added 2 foods")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(8, runBlocking { store.read { all(FOOD_ENTRY) } }.size)
        tapTab("Today")
        app.waitUntil(10_000) { app.onAllNodes(hasText("400 kcal")).fetchSemanticsNodes().isNotEmpty() }
        app.onNode(isRoot()).saveScreenshot("today-after-logging")
    }

    /** What tapping the widget does while the app is open with something half done. */
    @Test
    fun theWidgetsButtonOpensAddFoodAndKeepsWhatWasOpen() {
        tapTab("Food")
        app.onNodeWithText("Add food").performClick()
        app.onNodeWithText("My foods").performClick()
        app.onNodeWithText("New food").performClick()
        app.onNodeWithText("Name").performTextInput("Peanut bar")
        tapTab("Habits")

        val tap = shadowOf(openAppAt(app.activity, "the-lab:food/add")).savedIntent
        assertEquals(MainActivity::class.java.name, tap.component?.className)
        app.activityRule.scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, tap) }
        waitFor("Quick add")
        app.runOnUiThread { app.activity.onBackPressedDispatcher.onBackPressed() }
        app.onNodeWithText("Peanut bar").assertIsDisplayed()
    }

    /** Otherwise the food would land on the day that was chosen last time. */
    @Test
    fun theWidgetsButtonForgetsTheDayChosenOnAPageLeftOpen() {
        fun tapWidget() = app.activityRule.scenario.onActivity {
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, shadowOf(openAppAt(it, "the-lab:food/add")).savedIntent)
        }
        tapWidget()
        waitFor("Quick add")
        app.onNodeWithContentDescription("Day: Today").performClick()
        app.onNodeWithText("Yesterday").performClick()
        app.onNodeWithContentDescription("Day: Yesterday").assertIsDisplayed()
        tapWidget()
        app.waitUntil(10_000) { app.onAllNodes(hasContentDescription("Day: Today")).fetchSemanticsNodes().isNotEmpty() }
        // The page left open is gone, so one step back is the log.
        app.runOnUiThread { app.activity.onBackPressedDispatcher.onBackPressed() }
        assertOnScreen("Food")
    }

    @Test
    fun aLinkIsFollowedOnlyOnce() {
        val tap = shadowOf(openAppAt(app.activity, "the-lab:food")).savedIntent
        assertEquals("the-lab:food", tap.link)
        app.activityRule.scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, tap) }
        assertOnScreen("Food")
        tapTab("Habits")
        app.activityRule.scenario.recreate()
        assertOnScreen("Habits")
        assertNull("the list of recent apps repeats an old link", tap.addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY).link)
    }

    private val shortcuts get() = app.activity.getSystemService(ShortcutManager::class.java)
    private fun offered() = shortcuts.dynamicShortcuts.sortedBy { it.rank }.map { "${it.shortLabel}" }
    private fun waitForOffered(vararg labels: String) = app.waitUntil(10_000) { offered() == labels.toList() }

    private fun useShortcut(label: String) {
        waitForOffered("Scan food", "Weigh in", "Start workout")
        val tap = shortcuts.dynamicShortcuts.single { "${it.shortLabel}" == label }.intent!!
        assertEquals(MainActivity::class.java.name, tap.component?.className)
        app.activityRule.scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, tap) }
    }

    @Test
    fun holdingTheIconOffersWhatTheAppShows() {
        waitForOffered("Scan food", "Weigh in", "Start workout")
        openSettings()
        fun flip(label: String) = app.onNode(hasText(label) and isToggleable()).performScrollTo().performClick()
        app.onNode(hasText("Shortcuts on the app's icon")).performScrollTo()
        app.onNode(isRoot()).saveScreenshot("settings-shortcuts")
        app.onNodeWithText("Add the Scan button").performScrollTo()
        app.onNode(isRoot()).saveScreenshot("settings-scan-button")
        flip("Barcode scanner")
        waitForOffered("Weigh in", "Start workout")
        app.onNodeWithText("Add the Scan button").assertDoesNotExist()
        flip("Weight")
        waitForOffered("Start workout")
        flip("Shortcuts on the app's icon")
        waitForOffered()
        flip("Shortcuts on the app's icon")
        flip("Weight")
        flip("Barcode scanner")
        waitForOffered("Scan food", "Weigh in", "Start workout")
    }

    @Test
    fun aShortcutOpensTheScannerOnTopOfTheFoodLog() {
        useShortcut("Scan food")
        waitFor("Scan barcode")
        app.runOnUiThread { app.activity.onBackPressedDispatcher.onBackPressed() }
        assertOnScreen("Food")
    }

    @Test
    fun aShortcutOpensTheNumberPadForTodaysWeight() {
        useShortcut("Weigh in")
        waitFor("Log weight")
        app.runOnUiThread { app.activity.onBackPressedDispatcher.onBackPressed() }
        assertOnScreen("Weight")
    }

    /** Using it again must go on with the same workout, not start a second one. */
    @Test
    fun aShortcutStartsOneWorkout() {
        val store = LabStore.of(app.activity)
        fun workouts() = runBlocking { store.read { all(WORKOUT) } }
        repeat(2) {
            tapTab("Today")
            useShortcut("Start workout")
            waitFor("Add exercise")
            assertEquals(1, workouts().size)
        }
        app.runOnUiThread { app.activity.onBackPressedDispatcher.onBackPressed() }
        assertOnScreen("Workouts")
    }

    @Test
    fun doubleTappingTheGearOpensSettingsOnce() {
        val gear = app.onNodeWithContentDescription("Settings").fetchSemanticsNode()
        app.runOnUiThread { repeat(2) { gear.config[SemanticsActions.OnClick].action!!() } }
        assertOnScreen("Settings")
        app.onNodeWithContentDescription("Back").performClick()
        assertOnScreen("Today")
    }

    @Test
    fun claudeConnectionOpensFromSettings() {
        openSettings()
        val row = app.onNode(hasText("Claude connection") and hasClickAction())
        row.performScrollTo().performClick()
        assertOnScreen("Claude connection")
        app.onNodeWithContentDescription("Back").performClick()
        // Settings is still scrolled to where it was, which can be too far down to see its title.
        row.assertIsDisplayed()
    }

    @Test
    fun hidingAFeatureIsRememberedAndCanBeUndone() {
        openSettings()
        app.onNode(hasText("Habits") and isToggleable()).performScrollTo().assertIsOn().performClick()
        openMenu()
        app.onNode(hasText("Habits") and isSelectable()).assertDoesNotExist()
        app.onNodeWithContentDescription("Close menu").performClick()

        // Starting over reads the choice back from the phone.
        app.activityRule.scenario.recreate()
        app.onNode(hasText("Habits") and isToggleable()).assertIsOff()
        app.onNodeWithContentDescription("Back").performClick()
        assertOnScreen("Today")
        app.onNodeWithText("Habits").assertDoesNotExist()
        app.onNode(isRoot()).saveScreenshot("today-habits-hidden")

        openSettings()
        app.onNode(hasText("Habits") and isToggleable()).performScrollTo().performClick()
        tapTab("Habits")
        assertOnScreen("Habits")
    }

    /** One habit can be open in the Today tab and the Habits tab at once. */
    @Test
    fun savingAHabitClosesTheFormOnScreen() {
        val habit = Habit(LocalDate.now(), "habit-0001", "Stretch", DayOfWeek.entries.toList(), null)
        runBlocking { LabStore.of(app.activity).edit { saveHabit(habit) } }
        // In the evening, Today suggests the habit at the top too. That card has buttons, and can't be tapped itself.
        val row = hasText("Stretch") and hasClickAction()
        for (tab in listOf("Today", "Habits")) {
            tapTab(tab)
            app.waitUntil(5_000) { app.onAllNodes(row).fetchSemanticsNodes().isNotEmpty() }
            app.onNode(row).performScrollTo().performClick()
            waitFor("Change habit")
            app.onNodeWithText("Change habit").performScrollTo().performClick()
            waitFor("Who ticks it")
        }
        app.onNodeWithText("Weigh-in").performScrollTo().performClick()
        app.onNodeWithText("Save").performClick()
        waitFor("Pause habit")
        tapTab("Today")
        app.onNodeWithText("Who ticks it").assertExists()
    }

    @Test
    fun theAskClaudeButtonCanBeHiddenInSettings() {
        tapTab("Food")
        app.waitUntil(10_000) { app.onAllNodesWithContentDescription("Ask Claude").fetchSemanticsNodes().isNotEmpty() }
        tapTab("Today")
        openSettings()
        app.onNode(hasText("Ask Claude button") and isToggleable()).performScrollTo().assertIsOn().performClick()
        tapTab("Food")
        assertOnScreen("Food")
        app.waitUntil(10_000) { app.onAllNodes(hasText("Nothing logged yet.")).fetchSemanticsNodes().isNotEmpty() }
        app.onNodeWithContentDescription("Ask Claude").assertDoesNotExist()
    }

    @Test
    fun aHalfTypedFoodIsNotLostByTappingTabsAndDeletingCanBeUndoneLater() {
        tapTab("Food")
        app.onNodeWithText("Add food").performClick()
        app.onNodeWithText("My foods").performClick()
        app.onNodeWithText("New food").performClick()
        app.onNodeWithText("Name").performTextInput("Peanut bar")
        tapTab("Food")
        app.onNodeWithText("Keep editing").performClick()
        tapTab("Habits")
        tapTab("Food")
        app.onNodeWithText("Peanut bar").assertIsDisplayed()

        app.onNodeWithText("Calories").performClick()
        app.onNodeWithContentDescription("5").performClick()
        app.onNodeWithText("Save food").performClick()
        waitFor("Your food")
        app.onNodeWithText("Peanut bar").performClick()
        waitFor("Change this food")
        app.onNodeWithText("Change this food").performScrollTo().performClick()
        waitFor("Delete food")
        app.onNodeWithText("Delete food").performScrollTo().performClick()
        waitFor("Undo")
        tapTab("Habits")
        tapTab("Food")
        app.activityRule.scenario.recreate()
        app.onNodeWithText("Undo").performClick()
        waitFor("Your food")
    }

    @Test
    fun aBarcodeLeadsToLoggingItsFood() {
        val store = LabStore.of(app.activity)
        val bar = CustomFood("Made-up bar", null, "36000291452", "1 bar", 60_000, null, Nutrients(250_000, 20_000, 23_000, 9_000, null))
        runBlocking { store.edit { add(CUSTOM_FOOD, bar) } }
        tapTab("Food")
        app.onNodeWithText("Add food").performClick()
        app.onNodeWithText("Scan").performClick()
        // There is no camera here, which is also what the owner sees after refusing it.
        waitFor("Scanning needs the camera")
        app.onNodeWithText("Type the number").performClick()
        app.onNodeWithText("Number under the bars").performTextInput("036000291452")
        app.onNodeWithText("Find food").performClick()
        app.waitUntil(30_000) { app.onAllNodes(hasText("How much?")).fetchSemanticsNodes().isNotEmpty() }
        app.onNodeWithText("Made-up bar").assertIsDisplayed()
        app.onNode(isRoot()).saveScreenshot("scanned-food-to-log")
        app.onNodeWithContentDescription("Log").performClick()
        // Back to the scanner, ready for the next package.
        waitFor("Number under the bars")
        assertEquals(listOf("Made-up bar" to 250_000L), runBlocking { store.read { all(FOOD_ENTRY) } }.map { it.data.name to it.data.energyCal })
    }

    @Test
    fun aFoodTypedInsideARecipeAndTheRecipeAreBothKept() {
        tapTab("Food")
        app.onNodeWithText("Add food").performClick()
        app.onNodeWithText("My foods").performClick()
        app.onNodeWithText("New recipe").performClick()
        app.onNodeWithText("Name").performTextInput("Soup")
        app.onNodeWithText("Add ingredient").performClick()
        app.onNodeWithText("Add a food that isn't listed").performClick()
        app.onNodeWithText("Name").performTextInput("Made-up stock")
        tapTab("Habits")
        tapTab("Food")
        app.onNodeWithText("Made-up stock").assertIsDisplayed()

        tapTab("Food")
        app.onNodeWithText("Leave").performClick()
        app.onNodeWithContentDescription("Back").performClick()
        app.onNodeWithText("Soup").assertIsDisplayed()
        tapTab("Food")
        app.onNodeWithText("Leave without saving?").assertIsDisplayed()
    }

    private fun waitFor(text: String) =
        app.waitUntil(5_000) { app.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun todayShowsWhatClaudeSuggestedOnlyWhileItWaits() {
        app.onNodeWithText("Claude's suggestions").assertDoesNotExist()
        val now = OffsetDateTime.now()
        val food = FoodEntry(now.toLocalDate(), now, "Made-up burrito", null, "claude", 1.0, "burrito", null, Nutrients.UNKNOWN)
        val proposal = Proposal("food_entry", Json.encodeToJsonElement(food).jsonObject, "Made-up reason", null, Proposal.Status.WAITING, now, null)
        runBlocking { LabStore.of(app.activity).edit { add(PROPOSAL, proposal) } }
        app.waitUntil(10_000) { app.onAllNodes(hasText("Claude's suggestions")).fetchSemanticsNodes().isNotEmpty() }
        app.onNode(isRoot()).saveScreenshot("today-with-suggestion")
        app.onNodeWithText("1 is waiting for your answer.").performClick()
        assertOnScreen("Claude's suggestions")
        app.waitUntil(10_000) { app.onAllNodes(hasText("Reject")).fetchSemanticsNodes().isNotEmpty() }
        app.onNodeWithText("Reject").performClick()
        app.waitUntil(10_000) { app.onAllNodes(hasText("Nothing waiting")).fetchSemanticsNodes().isNotEmpty() }
        app.onNodeWithContentDescription("Back").performClick()
        assertOnScreen("Today")
        app.onNodeWithText("Claude's suggestions").assertDoesNotExist()
    }

    /**
     * The internet permission is for the services docs/SECURITY.md allows, and nothing else. When a feature needs a new
     * permission, read docs/SECURITY.md first, then add it here.
     */
    @Test
    fun asksForNoUnexpectedPermissions() {
        val context = app.activity
        val requested = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty().toSet()
        val addedByAndroidX = "${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
        val syncToTheOwnersRelay = setOf(
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.RECEIVE_BOOT_COMPLETED",
        )
        // It also looks up unknown barcodes, with the internet permission above.
        val barcodeScanner = "android.permission.CAMERA"
        // The rest timer and the habit reminders. The reminders are also set again after the phone restarts.
        // None of them give access to any data.
        val notifications = setOf(
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.POST_PROMOTED_NOTIFICATIONS",
            "android.permission.USE_EXACT_ALARM",
        )
        assertEquals(syncToTheOwnersRelay + barcodeScanner + notifications, requested - addedByAndroidX)
    }
}
