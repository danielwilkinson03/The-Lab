package com.thelab.weight

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.LabStore
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeighIn
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.preferences
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sin

/** Uses the real screens on made-up weights. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class WeightTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.now()

    private fun save(day: LocalDate, grams: Long) = runBlocking {
        store.edit { add(WEIGH_IN, WeighIn(day, day.atTime(7, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime(), grams)) }
    }

    private fun useUnit(unit: WeightUnit) = runBlocking { store.edit { set(PREFERENCES, Preferences(unit, WeekStart.MONDAY)) } }

    /** A slow gain with bumps, no weigh-in every fourth day, and three weeks away. */
    private fun fillMonths(days: Int) = runBlocking {
        useUnit(WeightUnit.LB)
        store.edit {
            for (n in days downTo 1) if (n % 4 != 0 && n !in 50..70) {
                val day = today.minusDays(n.toLong())
                val grams = 80_000 + (days - n) * 25L + (700 * sin(n * 2.3)).toLong()
                add(WEIGH_IN, WeighIn(day, day.atTime(7, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime(), grams))
            }
        }
    }

    private fun weighIns() = runBlocking { store.read { all(WEIGH_IN) } }.map { it.data }

    private fun show(first: NavKey = WeightHome) = compose.setContent {
        var screens by remember { mutableStateOf(listOf(first)) }
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                screens = screens + screen
            }

            override fun back() {
                screens = if (screens.size > 1) screens.dropLast(1) else listOf(WeightHome)
            }
        }
        LabTheme {
            Surface(color = MaterialTheme.colorScheme.background) {
                when (val screen = screens.last()) {
                    is LogWeight -> LogWeightScreen(screen, onDone = navigator::back)
                    else -> WeightScreen(navigator)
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

    private fun type(keys: String) = keys.forEach {
        compose.onNodeWithContentDescription(if (it == '.') "Decimal point" else "$it").performClick()
    }

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    @Test
    fun theFirstWeighInStartsTheTrendAndSettlesTheUnit() {
        show()
        waitFor("Your trend starts with one weigh-in")
        picture("weight-empty")
        tap("Log today's weight")
        tap("kg")
        type("80.2")
        picture("weight-first-entry")
        compose.onNodeWithContentDescription("Save").performClick()
        waitFor("Change today's weight")
        compose.onNodeWithText("Estimated from your weigh-ins").assertIsDisplayed()
        picture("weight-first-day")
        assertEquals(listOf(today to 80_200L), weighIns().map { it.day to it.weightG })
        assertEquals(WeightUnit.KG, runBlocking { store.read { preferences().weightUnit } })
    }

    private fun months(suffix: String) {
        fillMonths(120)
        show()
        waitFor("Over 28 days")
        picture("weight-$suffix")
        compose.onNodeWithText("All").performClick()
        compose.onNodeWithContentDescription("Chart of", substring = true).performTouchInput { click(center.copy(x = width * 0.8f)) }
        waitFor(", trend")
        picture("weight-all-$suffix")
        compose.onNodeWithText("Show earlier days").performScrollTo()
        assertTrue(compose.onAllNodes(hasText("No weigh-in")).fetchSemanticsNodes().size >= 3)
        picture("weight-days-$suffix")
    }

    @Test
    fun monthsLight() = months("light")

    @Test
    fun askClaudeSharesTheNumbersOnThePage() {
        fillMonths(120)
        show()
        waitFor("Over 28 days")
        compose.onNodeWithContentDescription("Ask Claude").performClick()
        waitFor("This is everything that gets shared.")
        compose.onNode(isDialog()).saveScreenshot("weight-ask-claude")
        val history = runBlocking { store.read { weightHistory(today) } }
        val text = askAbout(history, today)!!
        compose.onNodeWithText(text).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        val trend = history.trend!!
        val shown = listOf(trend.weightG.let(WeightUnit.LB::text), WeightUnit.LB.changeText(trend.change7DaysG!!), WeightUnit.LB.changeText(trend.change28DaysG!!))
        for (number in shown) {
            compose.onNodeWithText(number).assertExists()
            assertTrue(number, number in text)
        }
        val listed = text.lines().filter { it.startsWith("- ") }
        assertEquals(14, listed.size)
        assertTrue(listed.first(), listed.first().endsWith(": No weigh-in"))
        for (line in listed) assertTrue(line, compose.onAllNodes(hasText(line.substringAfterLast(": "))).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun nothingToAskBeforeTheFirstWeighIn() {
        show()
        waitFor("Your trend starts with one weigh-in")
        compose.onNodeWithContentDescription("Ask Claude").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "+night")
    fun monthsDark() = months("dark")

    @Test
    fun monthsLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        months("large-text")
    }

    @Test
    fun aMissedDayCanBeFilledInLater() {
        useUnit(WeightUnit.LB)
        save(today.minusDays(2), 80_000)
        show()
        waitFor("Yesterday")
        compose.onNodeWithText("Yesterday").performScrollTo().performClick()
        waitFor("Last weigh-in")
        type("177")
        compose.onNodeWithContentDescription("Save").performClick()
        waitFor("177.0 lb")
        assertEquals(today.minusDays(1), weighIns().last().day)
        assertEquals("noon, because the time isn't known", 12, weighIns().last().at.hour)
    }

    @Test
    fun aSlipOfTheFingerIsQuestionedOnce() {
        useUnit(WeightUnit.LB)
        save(today.minusDays(1), 80_000)
        show(LogWeight("$today"))
        waitFor("Last weigh-in")
        type("76.4")
        compose.onNodeWithContentDescription("Save").performClick()
        waitFor("100.0 lb below your trend")
        picture("weight-unusual")
        assertEquals(1, weighIns().size)
        compose.onNodeWithContentDescription("Save").performClick()
        waitFor("Change today's weight")
        assertEquals(2, weighIns().size)
    }

    @Test
    fun correctingKeepsTheTimeAndSavingUnchangedChangesNothing() {
        useUnit(WeightUnit.LB)
        save(today.minusDays(1), 80_012)
        val before = weighIns().single()
        val id = runBlocking { store.read { all(WEIGH_IN).single().id } }
        show(LogWeight("${before.day}", id))
        waitFor("Delete this weigh-in")
        picture("weight-change")
        compose.onNodeWithContentDescription("Save").performClick()
        waitFor("Weigh-ins")
        assertEquals("not even by a rounding", before, weighIns().single())

        compose.onNodeWithText("Yesterday").performScrollTo().performClick()
        waitFor("Delete this weigh-in")
        type("177")
        compose.onNodeWithContentDescription("Save").performClick()
        waitFor("177.0 lb")
        assertEquals(before.at, weighIns().single().at)
        assertEquals(80_286L, weighIns().single().weightG)
    }

    @Test
    fun aDeletedWeighInCanBeBroughtBack() {
        useUnit(WeightUnit.LB)
        save(today, 80_000)
        val before = weighIns()
        show()
        tap("Change today's weight")
        tap("Delete this weigh-in")
        waitFor("is no longer in your trend")
        picture("weight-deleted")
        assertEquals(0, weighIns().size)
        tap("Undo")
        waitFor("Change today's weight")
        assertEquals(before, weighIns())
    }

    @Test
    fun undoSurvivesAndroidClosingTheApp() {
        useUnit(WeightUnit.LB)
        save(today, 80_000)
        val before = weighIns()
        val id = runBlocking { store.read { all(WEIGH_IN).single().id } }
        val tester = StateRestorationTester(compose)
        tester.setContent { LabTheme { Surface { LogWeightScreen(LogWeight("$today", id), onDone = {}) } } }
        tap("Delete this weigh-in")
        waitFor("Undo")
        tester.emulateSavedInstanceStateRestore()
        tap("Undo")
        compose.waitUntil(10_000) { weighIns() == before }
    }

    @Test
    fun aDayLoggedFromAnotherTabMeanwhileIsCorrectedNotDoubled() {
        useUnit(WeightUnit.LB)
        show(LogWeight("$today"))
        waitFor("Log weight")
        save(today, 80_000)
        waitFor("Saved now: 176.4 lb")
        type("177")
        compose.onNodeWithContentDescription("Save").performClick()
        waitFor("Change today's weight")
        assertEquals(80_286L, weighIns().single().weightG)
    }

    @Test
    fun theFirstDaysChartEndsToday() {
        useUnit(WeightUnit.LB)
        save(today, 80_000)
        show()
        tap("All")
        compose.onNodeWithContentDescription("Chart of", substring = true).performTouchInput { click(centerRight) }
        waitFor("Today: 176.4 lb, trend 176.4 lb")
        picture("weight-first-day-all")
    }

    @Test
    fun theTodayCardOpensTheNumberPadUntilTodayIsLogged() {
        useUnit(WeightUnit.LB)
        save(today.minusDays(1), 80_000)
        var opened: NavKey? = null
        compose.setContent {
            LabTheme {
                Surface {
                    Column {
                        WeightFeature.TodayCard(object : Navigator {
                            override fun open(screen: NavKey) {
                                opened = screen
                            }

                            override fun back() = Unit
                        })
                    }
                }
            }
        }
        tap("No weigh-in yet today. Tap to log it.")
        assertEquals(LogWeight("$today"), opened)
        picture("weight-today-card")
        save(today, 80_500)
        tap("Weighed in at 177.5 lb today")
        assertEquals(WeightHome, opened)
    }

    @Test
    fun damagedDataDoesNotCloseTheApp() {
        RuntimeEnvironment.getApplication().getDatabasePath("the-lab.db").apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(8192) { 7 })
        show()
        waitFor("Your saved data can't be read right now.")
    }

    @Test
    fun theChartUsesRoundNumbers() {
        fun lines(vararg values: Double) = Scale.around(values.toList()).lines
        assertEquals(listOf(176.0, 177.0, 178.0), lines(176.4, 176.6))
        assertEquals(listOf(170.0, 172.0, 174.0, 176.0, 178.0), lines(171.2, 177.9))
        assertEquals(listOf(80.0, 81.0, 82.0), lines(80.0))
        for (high in 81..400) assertTrue(lines(80.3, high + 0.9).let { it.size <= 7 && it.first() <= 80.3 && it.last() >= high + 0.9 })
    }
}
