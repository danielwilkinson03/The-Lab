package com.thelab.food.today

import android.app.AlarmManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Background
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import com.thelab.core.data.SetType
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.data.Tracking
import com.thelab.core.data.WEEKLY_TARGETS
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.doItself
import com.thelab.core.data.foodDays
import com.thelab.core.ui.LabTheme
import com.thelab.food.AddFood
import com.thelab.food.FoodFeature
import com.thelab.food.FoodHome
import com.thelab.food.R
import com.thelab.food.log.LocalNow
import com.thelab.food.log.dayLog
import com.thelab.food.targets.TargetsHome
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** The Today card and the widget, on the real saved data at a made-up time. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class TodayAndWidgetTest {
    @get:Rule
    val compose = createComposeRule()

    private val app: Application = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val now = ZonedDateTime.of(2031, 4, 5, 16, 5, 0, 0, ZoneId.systemDefault())
    private val today: LocalDate = now.toLocalDate()

    private fun food(nutrients: Nutrients, day: LocalDate = today) =
        FoodEntry(day, now.minusHours(3).toOffsetDateTime(), "Made-up food", null, "made_up", 1.0, "1 cup", null, nutrients)

    private fun save(vararg entries: FoodEntry, targets: Nutrients? = TARGET, from: LocalDate = today.minusDays(90)) = runBlocking {
        store.edit {
            entries.forEach { add(FOOD_ENTRY, it) }
            if (targets != null) addVersion(TARGETS, Targets(from, targets, null, null))
        }
    }

    private val opened = mutableListOf<NavKey>()

    private val navigator = object : Navigator {
        override fun open(screen: NavKey) {
            opened += screen
        }
        override fun back() = Unit
    }

    @Composable
    private fun TodayCard() = FoodTodayCards(navigator)

    /** Draws the widget the way a Home Screen would, at each size. */
    private fun widget(width: Int, height: Int): View = runBlocking {
        val views = FoodWidgets.views(app, now)
        val fitting = views.filterKeys { it.width <= width && it.height <= height }.maxBy { it.key.width * it.key.height }.value
        fitting.apply(ContextThemeWrapper(app, android.R.style.Theme_DeviceDefault_DayNight), FrameLayout(app))
    }

    private fun View.words(): List<String> = when (this) {
        is TextView -> listOf(text.toString()).filter { visibility == View.VISIBLE }
        is ViewGroup -> if (visibility != View.VISIBLE) emptyList() else (0 until childCount).flatMap { getChildAt(it).words() }
        else -> emptyList()
    }

    private fun show(visibility: FeatureVisibility = FeatureVisibility(), content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalNow provides { now }, LocalFeatureVisibility provides visibility) {
            LabTheme { Surface(color = MaterialTheme.colorScheme.background) { content() } }
        }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun top(text: String) = bounds(text).top

    private fun bottom(text: String) = bounds(text).bottom

    private fun bounds(text: String) = compose.onNode(hasText(text), useUnmergedTree = true).getUnclippedBoundsInRoot()

    private fun pictures(suffix: String) {
        save(food(LUNCH), food(DINNER))
        val wide = widget(380, 200)
        val low = widget(300, 110)
        val small = widget(180, 200)
        val smallest = widget(140, 160)
        show {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                TodayCard()
                AndroidView({ wide }, Modifier.size(380.dp, 200.dp))
                AndroidView({ low }, Modifier.size(300.dp, 110.dp))
                AndroidView({ small }, Modifier.size(180.dp, 200.dp))
            }
        }
        waitFor("850 kcal left")
        compose.onNode(isRoot()).saveScreenshot("left-today-$suffix")
        assertTrue(smallest.words().contains("850"))
    }

    /** Drawing that goes on after its test would fail the next one, because its app is gone by then. */
    @After
    fun stopDrawing() = Background.stop(app)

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

    /** As with a bigger display size, or half of a split screen. */
    @Test
    @Config(qualifiers = "w320dp-h952dp-port-xxhdpi")
    fun aNarrowScreenPutsTheMacrosBelowTheRing() {
        save(food(LUNCH), food(DINNER))
        show { TodayCard() }
        waitFor("850 kcal left")
        compose.onNode(isRoot()).saveScreenshot("left-today-narrow")
        assertTrue("below the ring", top("Protein") >= bottom("850 kcal left"))
    }

    /** The check from the build plan: today's numbers match the food log. */
    @Test
    fun theCardAndTheWidgetMatchTheFoodLog() {
        save(food(LUNCH), food(DINNER), food(LUNCH, today.minusDays(1)))
        val log = runBlocking { store.read { foodDays(today, today).single() } }.totals
        val left = listOf(Nutrient.ENERGY, Nutrient.PROTEIN, Nutrient.CARBS, Nutrient.FAT).map { n ->
            "%,.${if (n == Nutrient.ENERGY) 0 else 1}f".format(n.shown(n.of(TARGET)!!) - n.shown(n.of(log)!!))
        }
        assertEquals(listOf("850", "42.3", "96.1", "31.0"), left)
        show { TodayCard() }
        waitFor("${left[0]} kcal left")
        for (grams in left.drop(1)) waitFor("$grams g left")
        assertEquals(
            listOf(left[0], "kcal left", "Ate 1,650 of 2,500", "Protein", "${left[1]} g left", "Carbs", "${left[2]} g left", "Fat", "${left[3]} g left"),
            widget(380, 200).words(),
        )
        assertEquals(listOf(left[0], "kcal left", "Ate 1,650 of 2,500", "Protein", "${left[1]} g left"), widget(180, 200).words())
    }

    private fun updateTargets(on: LocalDate) {
        save(food(LUNCH), food(DINNER), targets = TARGET)
        runBlocking {
            store.edit {
                val higher = TARGET.copy(energyCal = 2_600_000, carbsMg = TARGET.carbsMg!! + 25_000)
                doItself(WEEKLY_TARGETS, "Daily calories from 2,500 kcal to 2,600 kcal", "You burn about 2,400 kcal a day. Your pace needs about 200 kcal a day more than that.", on.atTime(0, 5).atZone(now.zone).toOffsetDateTime()) {
                    addVersion(TARGETS, Targets(on, higher, null, null))
                }
            }
        }
    }

    @Test
    fun saysWhatTheWeeklyUpdateDidAndOpensThePageWithUndo() {
        updateTargets(today.minusDays(1))
        show { Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) { TodayCard() } }
        waitFor("950 kcal left")
        waitFor("You burn about 2,400 kcal a day.")
        compose.onNode(isRoot()).saveScreenshot("left-today-targets-updated")
        compose.onNodeWithText("Your targets were updated").performClick()
        assertEquals(listOf<NavKey>(TargetsHome), opened)
    }

    @Test
    fun theUpdateStillShowsWhenTheFoodCardIsTakenOffToday() {
        updateTargets(today.minusDays(1))
        show { FOOD_TODAY_CARDS.first { it.startsOn }.whenOff(navigator) }
        waitFor("Your targets were updated")
        compose.onNodeWithText("950 kcal left").assertDoesNotExist()
    }

    @Test
    fun theNewsOfAnUpdateIsGoneAfterTwoDays() {
        updateTargets(today.minusDays(2))
        show { TodayCard() }
        waitFor("950 kcal left")
        compose.onNodeWithText("Your targets were updated").assertDoesNotExist()
    }

    @Test
    fun aNewDayStartsWithTheWholeTarget() {
        save(food(LUNCH, today.minusDays(1)))
        assertEquals(listOf("2,500", "kcal left", "Nothing logged yet"), widget(180, 200).words().take(3))
    }

    @Test
    fun withoutTargetsBothShowWhatWasEaten() {
        save(food(LUNCH), targets = null)
        show { TodayCard() }
        waitFor("950 kcal")
        assertEquals(listOf("950", "kcal eaten", "today", "Protein", "60.2 g eaten"), widget(180, 200).words())
        assertEquals(View.GONE, widget(180, 200).findViewById<View>(R.id.calories_bar).visibility)
    }

    @Test
    fun missingNumbersAreNeverShownAsExact() {
        save(food(LUNCH), food(Nutrients(null, 10_000, null, null, null)))
        show { TodayCard() }
        waitFor("Up to 1,550 kcal left")
        waitFor("numbers missing")
        compose.onNode(isRoot()).saveScreenshot("left-today-missing-numbers")
        // Laid out as while loading, so the cards below stay where they are.
        assertTrue("beside the ring", top("Protein") < bottom("Up to 1,550 kcal left"))
        assertEquals(listOf("≤ 1,550", "kcal left"), widget(180, 200).words().take(2))
        assertTrue("≤ 176.1 g left" in widget(380, 200).words())
    }

    @Test
    fun hidingTargetsOrFoodAlsoCountsForTheWidget() {
        save(food(LUNCH))
        val saved = FeatureVisibility.load(app)
        saved.setShown("food.targets", false)
        assertEquals(listOf("950", "kcal eaten"), widget(180, 200).words().take(2))
        saved.setShown("food", false)
        assertEquals(listOf(app.getString(R.string.food_widget_hidden)), widget(380, 200).words())
    }

    @Test
    fun addFoodOpensOnTopOfTheLog() {
        save(food(LUNCH))
        show { TodayCard() }
        waitFor("kcal left")
        compose.onNodeWithText("Add food").performClick()
        assertEquals(FoodHome, opened.first())
        assertEquals(AddFood(), (opened.last() as AddFood).copy(opened = 0))
        assertTrue(FoodFeature.screenAt(ADD_FOOD_LINK) is AddFood)
        assertEquals(FoodHome, FoodFeature.screenAt(FOOD_LINK))
    }

    /** Uses Android's own list of placed widgets, and the messages Android sends. */
    @Test
    fun aPlacedWidgetFollowsEverySaveAndPlansForMidnight() {
        val manager = shadowOf(AppWidgetManager.getInstance(app))
        val id = manager.createWidget(FoodWidget::class.java, R.layout.food_widget_message)
        fun shown() = manager.getViewFor(id).words()
        FoodWidgets.keepUpToDate(app)
        save(food(LUNCH, LocalDate.now()), from = LocalDate.now())
        compose.waitUntil(10_000) {
            shadowOf(app.mainLooper).idle()
            "1,550" in shown()
        }
        save(food(DINNER, LocalDate.now()), targets = null)
        compose.waitUntil(10_000) {
            shadowOf(app.mainLooper).idle()
            "850" in shown()
        }
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.single()
        assertEquals(LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), alarm.triggerAtMs)
        val component = shadowOf(alarm.operation).savedIntent.component
        assertEquals(ComponentName(app, FoodWidget::class.java), component)
    }

    private companion object {
        val TARGET = Nutrients(2_500_000, 160_000, 300_000, 80_000, null)
        val LUNCH = Nutrients(950_000, 60_200, 123_900, 29_000, 8_000)
        val DINNER = Nutrients(700_000, 57_500, 80_000, 20_000, 6_000)
    }

    /** Separate targets were once saved but never shown. The card, the widget and the food log have to agree on them. */
    @Test
    fun aRestDayBecomesATrainingDayWithTheFirstSet() {
        val rest = TARGET.copy(energyCal = 2_200_000, carbsMg = 200_000)
        val training = TARGET.copy(energyCal = 2_900_000, carbsMg = 380_000)
        runBlocking { store.edit { addVersion(TARGETS, Targets(today.minusDays(9), TARGET, trainingDay = training, restDay = rest)) } }
        show { TodayCard() }
        waitFor("2,200 kcal left")
        compose.onNodeWithText("Rest day targets", substring = true).assertExists()
        assertTrue("2,200" in widget(400, 200).words())
        assertEquals(rest, runBlocking { store.read { dayLog(today) } }.targets?.nutrients)

        val at = now.minusHours(1).toOffsetDateTime()
        val press = Exercise("Example press", Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
        val sets = listOf(WorkoutSet("set-0001", SetType.WORKING, null, at, 80_000, 8, null, null, null))
        runBlocking { store.edit { add(WORKOUT, Workout(today, at, null, "Example", null, null, null, null, listOf(WorkoutExercise("exercise-1", null, "example-press", press, null, null, null, sets)))) } }
        waitFor("2,900 kcal left")
        compose.onNodeWithText("Training day targets").assertExists()
        assertTrue("2,900" in widget(400, 200).words())
        assertEquals(training, runBlocking { store.read { dayLog(today) } }.targets?.nutrients)
        compose.onNode(isRoot()).saveScreenshot("left-today-training-day")
    }
}
