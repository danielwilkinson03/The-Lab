package com.thelab.workouts.clubs

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.LabStore
import com.thelab.core.data.LiftSession
import com.thelab.core.data.Muscle
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.Record
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.newId
import com.thelab.core.data.sessions
import com.thelab.core.data.toGrams
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.ExerciseInfo
import com.thelab.workouts.WorkoutHistory
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.session.FinishWorkout
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset

private const val BENCH = "std-barbell-bench-press"
private const val SQUAT = "std-barbell-squat"
private const val DEADLIFT = "std-deadlift"
private const val PRESS = "std-barbell-overhead-press"

/** The sums, and the real screens, with made-up workouts. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class ClubsTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val today = LocalDate.now()

    private class Lift(val id: String, val load: String, val reps: Long, val type: SetType = SetType.WORKING)

    private fun workout(on: LocalDate, vararg lifts: Lift, unit: WeightUnit = WeightUnit.LB, ended: Boolean = true): Workout {
        val at = on.atTime(18, 0).atOffset(ZoneOffset.UTC)
        val exercises = lifts.map { lift ->
            val exercise = Exercise(lift.id.removePrefix("std-").replace('-', ' ').replaceFirstChar(Char::uppercase), Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
            val set = WorkoutSet(newId(), lift.type, null, at, unit.toGrams(BigDecimal(lift.load)), lift.reps, null, null, null)
            WorkoutExercise(newId(), null, lift.id, exercise, null, null, null, listOf(set))
        }
        return Workout(on, at, at.plusMinutes(50).takeIf { ended }, "Upper A", null, null, null, null, exercises)
    }

    private fun sessions(vararg workouts: Workout): List<LiftSession> =
        workouts.reversed().mapIndexed { i, it -> Record("workout-$i", 0, it) }.sessions().values.flatten()

    private fun bench(load: String, reps: Long, unit: WeightUnit = WeightUnit.LB, withMax: Boolean = true) =
        ClubLift.BENCH.standing(sessions(workout(today, Lift(BENCH, load, reps), unit = unit)), unit, withMax)!!

    @Test
    fun everyLiftIsInTheListAndCountsOnce() {
        val library = ExerciseLibrary.of(app)
        val ids = ClubLift.entries.flatMap { it.ids }
        assertEquals(ids.distinct(), ids)
        for (id in ids) {
            val exercise = runBlocking { store.read { library.find(this, id)?.exercise } }
            assertNotNull(id, exercise)
            assertEquals(id, Tracking.WEIGHT_REPS, exercise!!.tracking)
        }
    }

    @Test
    fun clubsArePlatesOnABar() {
        assertEquals(listOf(135, 225, 315, 405), (1..4).map(WeightUnit.LB::clubWeight))
        assertEquals(listOf(60, 100, 140, 180), (1..4).map(WeightUnit.KG::clubWeight))
        // Each of these weights, lifted once, is exactly its club. Rounding to grams must not take it away.
        for (unit in WeightUnit.entries) for (plates in 1..12) {
            val standing = bench("${unit.clubWeight(plates)}", 1, unit)
            assertEquals(plates, standing.plates)
            assertEquals(0f, standing.share, 0.001f)
            assertEquals(2 * unit.plate, standing.toGo)
            assertEquals(true, standing.lifted)
        }
        assertEquals(1, bench("224", 1).plates)
        assertEquals(1, bench("221", 1).plates)
        assertEquals(1, bench("224.5", 1).toGo)
        assertEquals(1, bench("99.75", 1, WeightUnit.KG).toGo)
    }

    @Test
    fun beforeTheFirstPlate() {
        val standing = bench("90", 1)
        assertEquals(0, standing.plates)
        assertEquals(0.5f, standing.share, 0.001f)
        assertNull(standing.since)
        assertEquals("45 lb to one plate (135 lb)", standing.nextText())
        // Lighter than an empty bar is still a start.
        assertEquals(0f, bench("35", 1).share, 0f)
        assertEquals(100, bench("35", 1).toGo)
    }

    @Test
    fun anEstimateCountsAndSaysSo() {
        // 205 lb × 5 is about 230.6 lb.
        val standing = bench("205", 5)
        assertEquals(2, standing.plates)
        assertEquals("85 lb to three plates (315 lb)", standing.nextText())
        assertEquals("By your estimated max. You haven't logged a set with 225 lb yet.", standing.estimateText())
        assertEquals("2 × 45 per side", standing.setup.text)
        val withoutMax = bench("205", 5, withMax = false)
        assertEquals(1, withoutMax.plates)
        assertEquals("20 lb to two plates (225 lb)", withoutMax.nextText())
        assertNull(withoutMax.estimateText())
        // Too many reps for an estimate, but the weight was on the bar.
        assertEquals(2, bench("225", 15).plates)
        assertNull(bench("225", 15).estimateText())
    }

    @Test
    fun aClubStaysAndIsFromTheFirstTime() {
        val standing = ClubLift.BENCH.standing(
            sessions(
                workout(today.minusDays(40), Lift(BENCH, "135", 1)),
                workout(today.minusDays(30), Lift("std-paused-bench-press", "225", 1)),
                workout(today.minusDays(20), Lift(BENCH, "230", 1)),
                workout(today, Lift(BENCH, "95", 5)),
            ),
            WeightUnit.LB, withMax = true,
        )!!
        assertEquals(2, standing.plates)
        assertEquals(today.minusDays(30), standing.since)
        assertEquals(today.minusDays(20), standing.best.day)
        assertEquals(BENCH, standing.exerciseId)
    }

    @Test
    fun warmUpsAndFailedSetsDontCount() {
        assertNull(ClubLift.BENCH.standing(sessions(workout(today, Lift(BENCH, "225", 1, SetType.WARM_UP), Lift(BENCH, "225", 0))), WeightUnit.LB, true))
    }

    private fun save(vararg workouts: Workout): List<String> = runBlocking {
        store.edit {
            set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.MONDAY))
            workouts.map { add(WORKOUT, it) }
        }
    }

    private fun newOnes(id: String, withMax: Boolean = true) = runBlocking { store.read { newClubs(get(WORKOUT, id)!!, withMax).map { it.lift to it.plates } } }

    @Test
    fun onlyAClubThatNoEarlierWorkoutReachedIsNew() {
        val (_, first, again, estimate) = save(
            workout(today.minusDays(9), Lift(BENCH, "185", 1), Lift(SQUAT, "115", 1)),
            workout(today.minusDays(6), Lift(BENCH, "225", 1), Lift(SQUAT, "120", 1), Lift(DEADLIFT, "315", 1)),
            workout(today.minusDays(3), Lift(BENCH, "245", 1)),
            workout(today, Lift(SQUAT, "125", 5), ended = false),
        )
        assertEquals(listOf(ClubLift.BENCH to 2, ClubLift.DEADLIFT to 3), newOnes(first))
        assertEquals(emptyList<Any>(), newOnes(again))
        assertEquals(listOf(ClubLift.SQUAT to 1), newOnes(estimate))
        assertEquals(emptyList<Any>(), newOnes(estimate, withMax = false))
    }

    private fun fill() = save(
        workout(today.minusDays(50), Lift(BENCH, "185", 5), Lift(DEADLIFT, "315", 3), Lift(PRESS, "95", 5)),
        workout(today.minusDays(4), Lift(BENCH, "205", 5), Lift(DEADLIFT, "365", 3), Lift(PRESS, "105", 6), Lift("std-barbell-hip-thrust", "405", 8)),
        workout(today, Lift(BENCH, "185", 3), Lift(PRESS, "120", 5), ended = false),
    )

    private fun show(vararg opened: NavKey, visibility: FeatureVisibility = FeatureVisibility()) {
        var screens by mutableStateOf(opened.toList().withIndex().toList())
        var opens = opened.size
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                screens = screens + IndexedValue(opens++, screen)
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
                        holder.SaveableStateProvider(screens.last().index) { entries(screens.last().value).Content() }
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

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun lookAround(suffix: String) {
        val workout = fill().last()
        show(FinishWorkout(workout), WorkoutHistory)
        waitFor("Plate clubs")
        picture("clubs-history-$suffix")
        tap("Plate clubs")
        waitFor("Two-plate club")
        waitFor("There since ")
        // The workout that isn't finished yet doesn't count here.
        waitFor("Before the first plate")
        waitFor("Once you log a set with a barbell, these show up here too: squat.")
        picture("clubs-$suffix")
        compose.onAllNodesWithText("Hip thrust").onFirst().performScrollTo()
        picture("clubs-end-$suffix")
        tap("Bench press")
        waitFor("Plate club: Bench press")
        compose.onAllNodesWithText("Plate club: Bench press").onFirst().performScrollTo()
        picture("clubs-exercise-$suffix")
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
    fun theFinishPageSaysWhichClubIsNew() {
        val workout = fill().last()
        show(FinishWorkout(workout))
        waitFor("New plate club")
        waitFor("Overhead press: One-plate club")
        assertEquals(0, count("Bench press: "))
        compose.onAllNodesWithText("New plate club").onFirst().performScrollTo()
        picture("clubs-finish")
    }

    @Test
    fun hiddenClubsAreGone() {
        assertEquals(1, WorkoutsFeature.parts.count { it.id == CLUBS_PART.id })
        val workout = fill().last()
        show(ExerciseInfo(BENCH), FinishWorkout(workout), WorkoutHistory, visibility = FeatureVisibility(setOf(CLUBS_PART.id)))
        waitFor("Strength goals")
        assertEquals(0, count("Plate clubs"))
    }

    @Test
    fun hiddenClubsAreGoneFromTheOtherPagesToo() {
        val workout = fill().last()
        show(FinishWorkout(workout), visibility = FeatureVisibility(setOf(CLUBS_PART.id)))
        waitFor("New records")
        assertEquals(0, count("New plate club"))
    }

    @Test
    fun withoutHistoryThePageSaysHowItStarts() {
        save()
        show(PlateClubs)
        waitFor("these show up here too: bench press, squat, deadlift, overhead press.")
    }

    @Test
    fun withoutEstimatesOnlyRealWeightsCount() {
        fill()
        show(PlateClubs, visibility = FeatureVisibility(setOf(ESTIMATED_MAX_PART.id)))
        waitFor("20 lb to two plates (225 lb)")
        assertEquals(0, count("stimated max"))
    }

    @Test
    fun askClaudeSharesWhatIsOnThePage() {
        fill()
        show(PlateClubs)
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Ask Claude").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Ask Claude").performClick()
        waitFor("Bench press: Two-plate club, first reached on ")
        waitFor("- Estimated max: 230.6 lb, from 205 lb × 5")
        waitFor("- 85 lb to three plates (315 lb)")
    }
}
