package com.thelab.workouts.body

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.SetGoal
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.newId
import com.thelab.core.data.saveSetGoals
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.history.WeeklySets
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
import java.time.OffsetDateTime
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class BodyMapTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val now = OffsetDateTime.now()
    private val opened = mutableListOf<NavKey>()
    private val navigator = object : Navigator {
        override fun open(screen: NavKey) {
            opened += screen
        }

        override fun back() = Unit
    }

    private fun lift(main: Muscle, vararg others: Muscle, sets: Int) =
        Exercise("Example ${main.name.lowercase()}", main, others.toList(), Equipment.BARBELL, Tracking.WEIGHT_REPS) to sets

    private fun workout(ended: OffsetDateTime, vararg lifts: Pair<Exercise, Int>) = Workout(
        ended.toLocalDate(), ended.minusHours(1), ended, "Example", null, null, null, null,
        lifts.map { (exercise, sets) ->
            WorkoutExercise(newId(), null, newId(), exercise, null, null, null, List(sets) { WorkoutSet(newId(), SetType.WORKING, null, ended, 60_000, 8, null, null, null) })
        },
    )

    /** The week starts far enough back that every workout is in it. */
    private fun save(goals: Boolean = true) = runBlocking {
        val today = now.toLocalDate()
        store.edit {
            set(PREFERENCES, Preferences(WeightUnit.KG, if (today.dayOfWeek.value in 1..3) WeekStart.SUNDAY else WeekStart.MONDAY))
            if (goals) saveSetGoals(listOf(SetGoal(listOf(Muscle.CHEST), 6), SetGoal(listOf(Muscle.LATS, Muscle.UPPER_BACK, Muscle.TRAPS, Muscle.LOWER_BACK), 16), SetGoal(listOf(Muscle.HAMSTRINGS), 10)), null, today)
            add(WORKOUT, workout(now.minusMinutes(5), lift(Muscle.CHEST, Muscle.TRICEPS, Muscle.FRONT_DELTS, sets = 6), lift(Muscle.UPPER_BACK, Muscle.LATS, Muscle.BICEPS, sets = 4), lift(Muscle.HAMSTRINGS, Muscle.GLUTES, sets = 3), lift(Muscle.QUADS, sets = 5)))
        }
    }

    private fun show(visibility: FeatureVisibility = FeatureVisibility(), content: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
            LabTheme { LabHued(LabHue.ORANGE) { Surface(color = MaterialTheme.colorScheme.background) { content() } } }
        }
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    /** The body is painted in the background, after the text is there. So it has to show the tab's color, and stay as it is. */
    private fun picture(name: String) {
        var before = 0
        compose.waitUntil(20_000) {
            Thread.sleep(300)
            val shown = body().captureToImage().asAndroidBitmap()
            val pixels = IntArray(shown.width * shown.height).also { shown.getPixels(it, 0, shown.width, 0, 0, shown.width, shown.height) }
            val hash = pixels.contentHashCode()
            val colored = pixels.count { (it shr 16 and 0xFF) > 2 * (it and 0xFF) + 40 } > pixels.size / 100
            (colored && hash == before).also { before = hash }
        }
        compose.onNode(isRoot()).saveScreenshot(name)
    }

    private fun body() = compose.onNodeWithContentDescription("Body from the front and the back", substring = true)

    private fun lookAround(suffix: String) {
        save()
        show { BodyMapScreen(navigator) }
        waitFor("6 of 6 sets")
        picture("body-map-sets-$suffix")

        compose.onNodeWithText("Recovery").performClick()
        waitFor("Full color means ready")
        waitFor("6 sets")
        // The front of the left thigh.
        body().performTouchInput { click(Offset(width * 0.16f, height * 0.58f)) }
        waitFor("5 sets")
        picture("body-map-recovery-$suffix")
    }

    @Test
    fun light() = lookAround("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = lookAround("dark")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        lookAround("large-text")
    }

    @Test
    @Config(qualifiers = "+night")
    fun theTodayCardRemembersWhatWasLookedAt() {
        save(goals = false)
        app.getSharedPreferences("body_map", 0).edit().putString("shows", "RECOVERY").commit()
        show { Column { BodyTodayCard(navigator) } }
        waitFor("Body map · recovery")
        compose.waitUntil(10_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("recovered", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        picture("body-map-today")
        compose.onNodeWithText("Body map · recovery").performClick()
        assertEquals(listOf<NavKey>(BodyMap), opened)
    }

    @Test
    fun aWeekWithoutWorkoutsIsFresh() {
        show { BodyMapScreen(navigator) }
        waitFor("0 sets")
        compose.onNodeWithText("Weekly sets").performClick()
        assertEquals(listOf<NavKey>(WeeklySets), opened)
        compose.onNodeWithText("Recovery").performClick()
        waitFor("Every muscle is fresh")
        waitFor("No sets in the last few days")
    }

    @Test
    fun itCanBeHidden() {
        show(FeatureVisibility(setOf(BODY_MAP_PART.id))) { BodyMapCard(navigator) }
        compose.onNodeWithText("Body map").assertDoesNotExist()
    }

    @Test
    fun aGoalForAnAreaColorsAllOfIt() {
        save()
        val body = runBlocking { store.read { bodyWeek(now, true) } }
        val shares = body.shares(Shows.SETS)
        assertEquals(1f, shares.getValue(Muscle.CHEST))
        assertEquals(0.25f, shares.getValue(Muscle.LATS))
        assertEquals(0.25f, shares.getValue(Muscle.UPPER_BACK))
        assertEquals("the most of those without a goal", 1f, shares.getValue(Muscle.QUADS))
        assertEquals(0f, shares.getValue(Muscle.CALVES))
        assertEquals("4 of 16 sets", body.row(Muscle.LATS, Shows.SETS).value)
        assertEquals("the muscle with the most sets is the most tired", Muscle.CHEST, body.tired.first())
        assertTrue(body.question().contains("Chest: 6 of 6 sets this week"))
    }

    @Test
    fun timesAreNoMoreExactThanTheGuess() {
        val today = LocalDate.of(2031, 4, 7)
        fun at(day: Long, hour: Int) = today.plusDays(day).atTime(hour, 10).atOffset(ZoneOffset.UTC).about(today)
        assertEquals(listOf("this evening", "tomorrow morning", "Wednesday afternoon"), listOf(at(0, 18), at(1, 8), at(2, 15)))
    }

    /** The pictures number the muscles by their order in the app, so a new or moved one needs new pictures. */
    @Test
    fun everyMuscleIsWhereItBelongs() {
        val (front, back) = listOf("front", "back").map { Figure.read(app, it) }
        assertEquals(Figure.SHAPE, front.asBitmap().run { width.toFloat() / height }, 0.0001f)
        fun Figure.at(x: Double, y: Double) = muscleAt((x * width).toInt(), (y * 1400).toInt(), 0)
        // Shares of the width and height. The left of the picture.
        assertEquals(Muscle.CHEST, front.at(0.38, 0.23))
        assertEquals(Muscle.FRONT_DELTS, front.at(0.24, 0.20))
        assertEquals(Muscle.BICEPS, front.at(0.21, 0.29))
        assertEquals(Muscle.ABS, front.at(0.45, 0.35))
        assertEquals(Muscle.QUADS, front.at(0.33, 0.58))
        assertEquals(Muscle.SHINS, front.at(0.34, 0.80))
        assertEquals(Muscle.REAR_DELTS, back.at(0.22, 0.21))
        assertEquals(Muscle.TRICEPS, back.at(0.21, 0.28))
        assertEquals(Muscle.UPPER_BACK, back.at(0.45, 0.22))
        assertEquals(Muscle.LATS, back.at(0.33, 0.28))
        assertEquals(Muscle.LOWER_BACK, back.at(0.46, 0.40))
        assertEquals(Muscle.GLUTES, back.at(0.38, 0.49))
        assertEquals(Muscle.HAMSTRINGS, back.at(0.36, 0.60))
        assertEquals(Muscle.CALVES, back.at(0.36, 0.78))
        val seen = listOf(front, back).flatMap { figure -> (0 until 1400 step 4).flatMap { y -> (0 until figure.width step 4).mapNotNull { x -> figure.muscleAt(x, y, 0) } } }.toSet()
        assertEquals(Muscle.entries.toSet(), seen)
        assertEquals("next to the body is close enough", Muscle.SIDE_DELTS, front.muscleAt((0.13 * front.width).toInt(), (0.21 * 1400).toInt(), 40))
        assertEquals(null, front.at(0.02, 0.02))
    }

    private fun Figure.asBitmap() = painted(IntArray(Muscle.entries.size + 1) { -1 }, null, 0).asAndroidBitmap()
}
