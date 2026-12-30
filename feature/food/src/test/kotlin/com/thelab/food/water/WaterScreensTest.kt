package com.thelab.food.water

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.VolumeUnit
import com.thelab.core.data.WATER_ENTRY
import com.thelab.core.data.WATER_SETTINGS
import com.thelab.core.data.WaterCup
import com.thelab.core.data.WaterEntry
import com.thelab.core.data.WaterSettings
import com.thelab.core.data.setWaterGoal
import com.thelab.core.data.toMicroliters
import com.thelab.core.data.waterDays
import com.thelab.core.data.waterSettings
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabTheme
import com.thelab.food.FoodFeature
import com.thelab.food.FoodHome
import com.thelab.food.log.FoodLog
import com.thelab.food.log.LocalNow
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** The real screens on the real saved data, at a made-up time. The tests' phone is set to the US, so sizes are in ounces. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class WaterScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val now = ZonedDateTime.of(2031, 4, 5, 16, 5, 0, 0, ZoneId.systemDefault())
    private val today: LocalDate = now.toLocalDate()
    private val oz = VolumeUnit.FL_OZ
    private fun ounces(text: String) = oz.toMicroliters(BigDecimal(text))

    private val stack = mutableStateListOf<NavKey>()
    private val navigator = object : Navigator {
        override fun open(screen: NavKey) {
            stack += screen
        }

        override fun back() {
            stack.removeAt(stack.lastIndex)
        }
    }

    private object TodayPage : NavKey

    private fun show(first: NavKey, visibility: FeatureVisibility = FeatureVisibility()) {
        stack.apply { clear(); add(first) }
        val provider = entryProvider<NavKey> {
            entry<TodayPage> { Column(Modifier.padding(16.dp)) { WaterTodayCard(navigator) } }
            with(FoodFeature) { screens(navigator) }
        }
        compose.setContent {
            CompositionLocalProvider(LocalNow provides { now }, LocalFeatureVisibility provides visibility) {
                LabTheme {
                    LabHued(LabHue.GREEN) {
                        Surface(color = MaterialTheme.colorScheme.background) {
                            val key = stack.last()
                            rememberSaveableStateHolder().SaveableStateProvider("${stack.size}-$key") { provider(key).Content() }
                        }
                    }
                }
            }
        }
    }

    private fun save(vararg sizes: String, day: LocalDate = today, goal: String? = "64") = runBlocking {
        store.edit {
            if (goal != null) setWaterGoal(today.minusDays(40), ounces(goal))
            sizes.forEachIndexed { i, size -> add(WATER_ENTRY, WaterEntry(day, day.atTime(8 + 2 * i, 10).atZone(now.zone).toOffsetDateTime(), if (size == "8") "Glass" else null, ounces(size))) }
        }
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodes(hasText(text, substring = true) or hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    /** For what isn't on a screen: only looking at one lets the save go on by itself. */
    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(10_000) {
        shadowOf(app.mainLooper).idle()
        condition()
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performClick()
    private fun tapButton(description: String) = compose.onNodeWithContentDescription(description).performClick()
    private fun type(number: String) = number.forEach { tapButton(if (it == '.') "Decimal point" else "$it") }
    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot("water-$name")
    private fun drinks(day: LocalDate = today) = runBlocking { store.read { between(WATER_ENTRY, day, day) } }.map { it.data }
    private fun cups() = runBlocking { store.read { waterSettings() } }.let { settings -> settings.cupsToShow.map { "${it.name} ${settings.unit.text(it.volumeUl)}" } }

    /** Shows a month of made-up days, with a gap. */
    private fun saveMonth() {
        for (i in 1L..25L) if (i != 9L) save("8", "16.9", *Array((i % 4).toInt()) { "16" }, day = today.minusDays(i))
        save("8", "24")
        runBlocking { store.edit { set(WATER_SETTINGS, WaterSettings(oz, listOf("Glass" to "8", "Gym bottle" to "24", "Big flask" to "40", "Mug" to "12").mapIndexed { i, (name, size) -> WaterCup("made-up-cup-$i", name, ounces(size)) })) } }
    }

    private fun pictures(suffix: String) {
        saveMonth()
        show(TodayPage)
        waitFor("32 / 64 oz")
        picture("today-$suffix")
        tap("Water")
        waitFor("32 oz to go")
        picture("page-$suffix")
        compose.onNodeWithContentDescription("Chart of", substring = true).performScrollTo()
        picture("page-below-$suffix")
        compose.onNodeWithText("Change your cups and bottles").performScrollTo().performClick()
        waitFor("Gym bottle")
        picture("cups-$suffix")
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

    /** The point of the card: one tap a drink, without the buttons moving. */
    @Test
    fun oneTapOnTodayLogsACupAndUndoTakesItBack() {
        save("8")
        show(TodayPage)
        waitFor("8 / 64 oz")
        fun top() = compose.onNodeWithContentDescription("Add Glass, 8 oz").getUnclippedBoundsInRoot().top
        val before = top()
        tapButton("Add Bottle, 16.9 oz")
        waitFor("24.9 / 64 oz")
        assertEquals(before, top())
        assertEquals(WaterEntry(today, now.toOffsetDateTime(), "Bottle", ounces("16.9")), drinks().last())
        picture("today-just-added")
        tapButton("Undo: Added Bottle, 16.9 oz")
        waitFor("8 / 64 oz")
        compose.waitUntil(10_000) { drinks().size == 1 }
        assertNull(FoodLog.of(app).lastWaterChange)
    }

    /** Logging water right after a meal: the meal can still be undone, and the other way round. */
    @Test
    fun waterAndFoodEachKeepTheirUndo() {
        val log = FoodLog.of(app)
        show(TodayPage)
        waitFor("Add Glass, 8 oz")
        waitUntil { runCatching { compose.onNodeWithText("0 oz").assertExists() }.isSuccess }
        compose.runOnUiThread { log.add(listOf(FoodEntry(today, now.toOffsetDateTime(), "Made-up food", null, "made_up", 1.0, "1 cup", null, Nutrients.UNKNOWN))) }
        waitUntil { log.lastChange != null }
        tapButton("Add Glass, 8 oz")
        waitFor("Undo: Added Glass, 8 oz")
        assertEquals("Added Made-up food", log.lastChange?.text)
        tapButton("Undo: Added Glass, 8 oz")
        waitUntil { drinks().isEmpty() }
        assertEquals("Added Made-up food", log.lastChange?.text)
    }

    @Test
    fun aDoubleTapLogsATypedAmountOnceAndKeepsTheUndoOfARemovedCup() {
        val log = FoodLog.of(app)
        compose.runOnUiThread { repeat(2) { log.addDrink(null, ounces("20"), null, now, oz, page = "made-up-page") } }
        waitUntil { log.lastWaterChange != null }
        assertEquals(1, drinks().size)
        fun remove() = log.changeWaterSettings("Removed Glass") { it.copy(cups = it.cupsToShow.drop(if (it.cups == null) 1 else 0)) }
        compose.runOnUiThread { repeat(2) { remove() } }
        waitUntil { cups().size == 2 && log.lastWaterChange?.text == "Removed Glass" }
        compose.runOnUiThread { log.undo(log.lastWaterChange!!) }
        waitUntil { cups().size == 3 }
    }

    /** As when the cups page is open in another tab too. */
    @Test
    fun aHalfTypedAmountIsDroppedWhenTheUnitChanges() {
        val page = OtherWater()
        show(page)
        waitFor("Amount")
        type("24")
        waitFor("24")
        stack += WaterCups
        waitFor("Milliliters")
        tap("Milliliters")
        waitFor("250 ml")
        navigator.back()
        waitFor("Amount")
        compose.waitUntil(10_000) { runCatching { compose.onNodeWithText("ml", substring = true).assertExists() }.isSuccess }
        compose.onNodeWithText("24").assertDoesNotExist()
        tapButton("Add")
        waitFor("Type an amount first.")
        assertEquals(0, drinks().size)
    }

    /** Milliliters have the longest numbers. */
    @Test
    fun longAmountsInLargeTextStayOnOneLine() {
        RuntimeEnvironment.setFontScale(1.5f)
        save("40", "40")
        runBlocking { store.edit { set(WATER_SETTINGS, WaterSettings(VolumeUnit.ML)) } }
        show(TodayPage)
        waitFor("2,366 / 1,893 ml")
        fun top() = compose.onNodeWithContentDescription("Add Glass, 250 ml").getUnclippedBoundsInRoot().top
        val before = top()
        tapButton("Add Glass, 250 ml")
        waitFor("2,616 / 1,893 ml")
        assertEquals(before, top())
        picture("today-long")
    }

    @Test
    fun quickTapsAllCount() {
        show(TodayPage)
        waitFor("Add Glass, 8 oz")
        compose.waitUntil(10_000) { runCatching { compose.onNodeWithText("0 oz").assertExists() }.isSuccess }
        repeat(3) { tapButton("Add Glass, 8 oz") }
        waitFor("24 oz")
        assertEquals(3, drinks().size)
    }

    @Test
    fun anotherAmountCanBeLoggedForAnEarlierDay() {
        save("8", day = today.minusDays(1))
        show(Water())
        waitFor("Other amount")
        tapButton("Day before")
        waitFor("of 64 oz")
        waitFor("Yesterday")
        tap("Other amount")
        waitFor("Amount")
        tapButton("Add")
        waitFor("Type an amount first.")
        type("999")
        tapButton("Add")
        waitFor("That's more than 338.1 oz")
        tapButton("Delete")
        repeat(3) { tapButton("Delete") }
        type("20.5")
        picture("other-amount")
        tapButton("Add")
        waitFor("28.5")
        waitFor("Added 20.5 oz")
        assertEquals(listOf(ounces("8"), ounces("20.5")), drinks(today.minusDays(1)).map { it.volumeUl })
        assertEquals(emptyList<WaterEntry>(), drinks())
    }

    @Test
    fun aDrinkCanBeCorrectedAndDeleted() {
        save("8")
        show(Water())
        waitFor("56 oz to go")
        tap("Glass")
        waitFor("Delete this drink")
        type("12")
        tapButton("Save")
        waitFor("52 oz to go")
        assertEquals(ounces("12"), drinks().single().volumeUl)
        tap("Glass")
        waitFor("Delete this drink")
        tap("Delete this drink")
        waitFor("64 oz to go")
        assertEquals(0, drinks().size)
        tap("Undo")
        waitFor("52 oz to go")
        assertEquals(1, drinks().size)
    }

    @Test
    fun aGoalCanBeSetChangedAndRemoved() {
        save("8", goal = null)
        fun goal() = runBlocking { store.read { waterDays(today, today) } }.single().goalUl
        show(Water())
        waitFor("Set a daily goal")
        tap("Set a daily goal")
        waitFor("common place to start")
        picture("goal")
        assertNull("nothing is chosen for the owner", goal())
        type("100")
        tapButton("Save")
        waitFor("92 oz to go")
        assertEquals(ounces("100"), goal())
        compose.onNodeWithText("Goal: 100 oz a day").performScrollTo().performClick()
        waitFor("Remove the goal")
        tap("Remove the goal")
        waitFor("Set a daily goal")
        assertNull(goal())
    }

    @Test
    fun cupsCanBeAddedMovedChangedAndRemoved() {
        save("8")
        show(WaterCups)
        waitFor("Large bottle")
        assertEquals(listOf("Glass 8 oz", "Bottle 16.9 oz", "Large bottle 32 oz"), cups())
        tap("Add a cup or bottle")
        waitFor("Size in oz")
        tap("Save")
        waitFor("Type a name first.")
        compose.onNodeWithText("Name").performTextInput("Gym bottle")
        compose.onNodeWithText("Size in oz").performTextInput("24,55")
        waitFor("24.5")
        picture("new-cup")
        tap("Save")
        waitFor("Added Gym bottle to your cups")
        assertEquals("Gym bottle 24.5 oz", cups().last())
        repeat(3) { tapButton("Move Gym bottle up") }
        compose.waitUntil(10_000) { cups().first() == "Gym bottle 24.5 oz" }
        tap("Glass")
        waitFor("Size in oz")
        compose.onNodeWithText("Name").performTextReplacement("Tumbler")
        compose.onNodeWithText("Size in oz").performTextReplacement("10")
        tap("Save")
        waitFor("Changed Tumbler")
        assertEquals("what was logged stays", "Glass" to ounces("8"), drinks().single().let { it.name to it.volumeUl })
        tap("Bottle")
        waitFor("Remove Bottle")
        tap("Remove Bottle")
        waitFor("Removed Bottle")
        assertEquals(listOf("Gym bottle 24.5 oz", "Tumbler 10 oz", "Large bottle 32 oz"), cups())
        tap("Undo")
        compose.waitUntil(10_000) { cups().size == 4 }
    }

    @Test
    fun ouncesAndMillilitersShowTheSameWater() {
        save("8", "8")
        show(WaterCups)
        waitFor("Milliliters")
        tap("Milliliters")
        waitFor("250 ml")
        assertEquals("round sizes, as long as they are the app's own", listOf("Glass 250 ml", "Bottle 500 ml", "Large bottle 1,000 ml"), cups())
        stack += Water()
        waitFor("1,420 ml to go")
    }

    @Test
    fun theFoodLogShowsTheDaysWaterAndHidingItTakesItAway() {
        save("8", "16")
        val visibility = FeatureVisibility()
        show(FoodHome, visibility)
        waitFor("24 / 64 oz")
        picture("in-food-log")
        compose.onNodeWithText("Water").performScrollTo().performClick()
        waitFor("40 oz to go")
        assertEquals(Water(), stack.last())
        navigator.back()
        visibility.setShown(WATER_PART.id, false)
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("24 / 64 oz")).fetchSemanticsNodes().isEmpty() }
        assertEquals("hiding deletes nothing", 2, drinks().size)
    }

    @Test
    fun whatClaudeGetsMatchesThePage() {
        save("8", "16.9", day = today.minusDays(2))
        save("8")
        val text = runBlocking { askAbout(store.read { waterLog(today, WATER_DAYS - 1) }, today)!! }
        assertTrue(text, "24.9 oz a day on average, over 1 day with water logged." in text)
        assertTrue(text, text.endsWith("- Sat, Apr 5, 2031: 8 oz, goal 64 oz, not over yet\n- Fri, Apr 4, 2031: nothing logged, goal 64 oz\n- Thu, Apr 3, 2031: 24.9 oz, goal 64 oz"))
        assertNull(runBlocking { askAbout(store.read { waterLog(today.minusDays(9), 5) }, today) })
    }
}
