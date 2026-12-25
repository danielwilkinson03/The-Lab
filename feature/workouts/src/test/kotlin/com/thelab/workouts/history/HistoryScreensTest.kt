package com.thelab.workouts.history

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.height
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.MuscleSets
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.newId
import com.thelab.core.data.toGrams
import com.thelab.core.data.weekStart
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.Saved
import com.thelab.core.ui.inFull
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.PastWorkout
import com.thelab.workouts.WorkoutHistory
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset

/** Taps through the real screens with made-up workouts. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class HistoryScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.now()
    private val unit = WeightUnit.KG
    private val bench = "std-barbell-bench-press" to Exercise("Barbell bench press", Muscle.CHEST, listOf(Muscle.FRONT_DELTS, Muscle.TRICEPS), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    private val pullUp = "std-pull-up" to Exercise("Pull-up", Muscle.LATS, listOf(Muscle.BICEPS), Equipment.BODYWEIGHT, Tracking.BODYWEIGHT_REPS)
    private val plank = "std-plank" to Exercise("Plank", Muscle.ABS, emptyList(), Equipment.BODYWEIGHT, Tracking.TIME)

    private fun set(load: String? = null, reps: Long? = null, type: SetType = SetType.WORKING, rir: Long? = null, seconds: Long? = null) =
        WorkoutSet(newId(), type, null, today.atTime(18, 0).atOffset(ZoneOffset.UTC), load?.let { unit.toGrams(BigDecimal(it)) }, reps, rir, seconds, null)

    private fun workout(on: LocalDate, name: String, vararg exercises: Pair<Pair<String, Exercise>, List<WorkoutSet>>, ended: Boolean = true) = Workout(
        on, on.atTime(18, 0).atOffset(ZoneOffset.UTC), on.atTime(18, 52).atOffset(ZoneOffset.UTC).takeIf { ended }, name, null, null, null, null,
        exercises.map { (exercise, sets) -> WorkoutExercise(newId(), null, exercise.first, exercise.second, null, null, null, sets) },
    )

    /** Ten made-up weeks, with the last workout today. */
    private fun saveWorkouts() = runBlocking {
        store.edit {
            set(PREFERENCES, Preferences(unit, WeekStart.MONDAY))
            for (week in 10 downTo 1) {
                val load = "${80 + 2.5.toBigDecimal().multiply(BigDecimal((10 - week) / 2)).toDouble() - if (week == 4) 5 else 0}"
                add(WORKOUT, workout(today.minusWeeks(week.toLong()), "Push A", bench to listOf(set("40", 10, SetType.WARM_UP), set(load, 6 - week % 2L, rir = 10), set(load, 5), set("60", 12))))
            }
            add(
                WORKOUT,
                workout(
                    today, "Push A",
                    bench to listOf(set("40", 10, SetType.WARM_UP), set("92.5", 6, rir = 10), set("95", 3), set("70", 11, SetType.DROP)),
                    pullUp to listOf(set(null, 9), set("10", 5)),
                    plank to listOf(set(seconds = 95)),
                ),
            )
            add(WORKOUT, workout(today, "Still going", bench to listOf(set("200", 1)), ended = false))
        }
    }

    private fun show(vararg opened: NavKey, visibility: FeatureVisibility = FeatureVisibility()) {
        var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome) + opened)
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                screens = screens + screen
            }

            override fun back() {
                screens = screens.dropLast(1)
            }
        }
        val entries = entryProvider<NavKey> { with(WorkoutsFeature) { screens(navigator) } }
        compose.setContent {
            val holder = rememberSaveableStateHolder()
            CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
                LabTheme {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        holder.SaveableStateProvider(screens.size) { entries(screens.last()).Content() }
                    }
                }
            }
        }
    }

    private fun count(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    private fun waitFor(text: String) = compose.waitUntil(10_000) { count(text) > 0 }

    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text).onFirst().performScrollTo().performClick()
    }

    /** For a button that stays in place while the page scrolls. */
    private fun press(text: String) = compose.onNodeWithText(text).performClick()

    private fun back() = compose.onNodeWithContentDescription("Back").performScrollTo().performClick()

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun lookAround(suffix: String) {
        saveWorkouts()
        show()
        waitFor("Last: Push A")
        waitFor("Today · 52 min · 6 sets")
        picture("history-card-$suffix")
        tap("History and records")
        waitFor("Barbell bench press, Pull-up, Plank")
        assertEquals("a workout that is going on isn't history", 0, count("Still going"))
        picture("history-$suffix")

        tap("Push A")
        waitFor("Record: heaviest weight")
        waitFor("Record: highest estimated max")
        picture("history-workout-$suffix")
        back()

        tap("Records")
        waitFor("1:35")
        picture("history-records-$suffix")
        tap("Barbell bench press")
        waitFor("Most reps at each weight")
        picture("history-exercise-$suffix")
        compose.onAllNodesWithText("Most reps at each weight").onFirst().performScrollTo()
        compose.onNodeWithContentDescription("Chart of", substring = true).performScrollTo().performTouchInput { click(centerRight) }
        waitFor("Today: 111.0 kg, from 92.5 kg × 6")
        picture("history-exercise-chart-$suffix")
        compose.onAllNodesWithText("Show earlier sets").onFirst().performScrollTo()
        picture("history-exercise-sets-$suffix")
        back()
        back()

        tap("Weekly sets")
        waitFor("This week")
        picture("history-weekly-sets-$suffix")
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

    /** The cards below would move away from under a tap. */
    @Test
    fun theHistoryCardKeepsItsHeightWhenItsDataArrives() {
        var saved by mutableStateOf(Saved<List<Workout>>(null))
        compose.setContent { LabTheme { HistoryCard(saved, today, onClick = {}) } }
        fun height() = compose.onNodeWithText("History and records").getUnclippedBoundsInRoot().height
        val loading = height()
        saved = Saved(emptyList())
        waitFor("No finished workouts yet")
        assertEquals(loading, height())
        saved = Saved(listOf(workout(today.minusDays(1), "Push A", bench to listOf(set("80", 5)))))
        waitFor("Last: Push A")
        assertEquals(loading, height())
    }

    @Test
    fun nothingLoggedYet() {
        show()
        waitFor("No finished workouts yet")
        tap("History and records")
        waitFor("No finished workouts yet.")
        tap("Records")
        waitFor("Your best sets show up here")
        back()
        tap("Weekly sets")
        waitFor("This week · 0 sets")
        back()
    }

    @Test
    fun anExerciseWithoutHistorySaysSo() {
        show(ExerciseInfo("std-barbell-bench-press"))
        waitFor("Your sets and records show up here after a finished workout.")
    }

    @Test
    fun aDeletedWorkoutIsNotAnEmptyOne() {
        val id = runBlocking { store.edit { set(PREFERENCES, Preferences(unit, WeekStart.MONDAY)); add(WORKOUT, workout(today, "Push A", bench to listOf(set("80", 8)))) } }
        show(WorkoutHistory, PastWorkout(id))
        waitFor("80 kg × 8")
        runBlocking { store.edit { delete(WORKOUT, id) } }
        waitFor("Workout deleted")
    }

    @Test
    fun weeksGoBackAndForth() {
        val monday = today.weekStart(WeekStart.MONDAY)
        runBlocking {
            store.edit {
                set(PREFERENCES, Preferences(unit, WeekStart.MONDAY))
                add(WORKOUT, workout(monday, "This one", bench to listOf(set("80", 8), set("80", 8))))
                add(WORKOUT, workout(monday.minusDays(1), "Last one", bench to listOf(set("80", 8))))
            }
        }
        show(WeeklySets)
        waitFor("This week · 2 sets")
        waitFor("1 the week before")
        press("Week before")
        waitFor("Last week · 1 set")
        press("Week after")
        waitFor("This week · 2 sets")
    }

    @Test
    fun hiddenPartsAreGone() {
        saveWorkouts()
        show(WorkoutHistory, visibility = FeatureVisibility(setOf(ESTIMATED_MAX_PART.id, WEEKLY_SETS_PART.id)))
        waitFor("Records")
        assertEquals(0, count("Weekly sets"))
        tap("Push A")
        waitFor("Record: heaviest weight")
        assertEquals(0, count("estimated max"))
        tap("Barbell bench press")
        waitFor("Heaviest over time")
        assertEquals(0, count("Estimated max"))
        back()
        back()
        tap("Records")
        waitFor("Heaviest")
        assertEquals(0, count("Estimated max"))
    }

    @Test
    fun earlierWorkoutsCanBeShown() {
        runBlocking { store.edit { for (n in 0L..24L) add(WORKOUT, workout(today.minusDays(n), "Number $n")) } }
        show(WorkoutHistory)
        waitFor("Number 19")
        assertEquals(0, count("Number 20"))
        tap("Show earlier workouts")
        waitFor("Number 24")
        assertEquals(0, count("Show earlier workouts"))
    }

    @Test
    fun askClaudeSharesWhatIsOnThePage() {
        saveWorkouts()
        show(Records)
        waitFor("Records")
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Ask Claude").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Ask Claude").performClick()
        waitFor("- Estimated max: 111.0 kg, from 92.5 kg × 6, ${today.inFull()}")
        waitFor("- Heaviest: 95 kg, from 95 kg × 3, ${today.inFull()}")
        picture("history-ask-claude")
    }

    @Test
    fun claudeIsToldTheSameWeekAsThePage() {
        val week = Week(LocalDate.parse("2031-03-31"), mapOf(Muscle.CHEST to MuscleSets(3, 0), Muscle.TRICEPS to MuscleSets(1, 3)), mapOf(Muscle.QUADS to MuscleSets(2, 0)))
        val text = askAbout(week, LocalDate.parse("2031-04-02"))!!
        for (part in listOf("Mon, Mar 31, 2031, which isn't over yet: 4 sets", "- Triceps: 1 set, 3 more as a helper · 0 the week before", "- Quads: 0 sets, 2 the week before")) {
            assertTrue(part, part in text)
        }
        assertEquals(null, askAbout(Week(week.start, emptyMap(), emptyMap()), week.start))
    }

    @Test
    fun aPastWorkoutCanBeOpenedToCorrectIt() {
        saveWorkouts()
        show(WorkoutHistory)
        tap("Push A")
        tap("Change this workout")
        waitFor("Delete this workout")
    }

    @Test
    fun theFinishPageShowsNewRecords() {
        saveWorkouts()
        show()
        tap("Continue workout")
        waitFor("Finish workout")
        press("Finish workout")
        waitFor("New records")
        waitFor("Heaviest weight")
        picture("workout-finish-records")
    }
}
