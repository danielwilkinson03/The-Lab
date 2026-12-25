package com.thelab.workouts.timer

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.AutoMode
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.LIGHTER_WEEK
import com.thelab.core.data.LabStore
import com.thelab.core.data.LighterWeek
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.SetType
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.programs
import com.thelab.core.data.setMode
import com.thelab.core.data.undoAutomatic
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.FinishScreen
import com.thelab.workouts.session.FinishWorkout
import com.thelab.workouts.session.PUSH
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.anExercise
import com.thelab.workouts.session.followProgram
import com.thelab.workouts.session.now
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

/** When rest gets longer or shorter, with made-up workouts, and how the finish page asks. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class RestTimesTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val today = now().toLocalDate()
    private val id = "made-up-bench-press"
    private var closed = 0

    /** Bench press with these reps, and [rested] seconds between the sets on top of the time a set takes. */
    private fun bench(
        vararg reps: Long, rested: Long = 125, daysAgo: Long = 0, rir: List<Long>? = null, restS: Long? = null, plan: PlannedSet? = null, prefix: String = "",
        weightG: (Int) -> Long = { 80_000 }, type: (Int) -> SetType = { SetType.WORKING },
    ): WorkoutExercise {
        var at = now().minusDays(daysAgo).minusMinutes(40)
        val sets = reps.mapIndexed { i, count ->
            if (i > 0) at = at.plusSeconds(rested + 15 + 4 * count)
            aSet("$daysAgo-$i", weightG(i), count, at, type(i), plan).let { it.copy(id = prefix + it.id, rirTenths = rir?.get(i)?.times(10)) }
        }
        return anExercise("bench", BENCH, *sets.toTypedArray(), planId = "plan-bench-00").copy(restS = restS)
    }

    private fun workout(exercise: WorkoutExercise, daysAgo: Long = 0): Workout = now().minusDays(daysAgo).minusHours(1).let { at ->
        aWorkout(exercise, at = at, endedAt = if (daysAgo > 0) at.plusHours(1) else null, routineId = "routine-push")
    }

    private fun save(exercise: WorkoutExercise, daysAgo: Long = 0) = runBlocking { store.edit { add(WORKOUT, workout(exercise, daysAgo)) } }

    private fun mode(mode: AutoMode) = runBlocking { store.edit { setMode(REST_TIMES, mode) } }

    private fun suggested(exercise: WorkoutExercise) = runBlocking { store.read { restSuggestions("workout-now", workout(exercise), today) { false } } }.singleOrNull()

    private fun rest() = runBlocking { store.read { get(EXERCISE_SETTINGS, id)?.data?.restS } }
    private fun changes() = runBlocking { store.read { automaticChanges(today, 10, REST_TIMES) } }

    /** The rest it would become after the same thing in [times] workouts, or `null` for no change. */
    private fun after(times: Int, exercise: (Long) -> WorkoutExercise): Long? {
        runBlocking { store.edit { all(WORKOUT).forEach { delete(WORKOUT, it.id) } } }
        for (daysAgo in 1L until times) save(exercise(daysAgo), daysAgo)
        return suggested(exercise(0))?.to
    }

    @Test
    fun repsThatDropOffTwiceMakeItLonger() {
        assertNull("one odd day", after(1) { bench(10, 8, 6, daysAgo = it) })
        assertEquals(150L, after(2) { bench(10, 8, 6, daysAgo = it) })
        val suggestion = suggested(bench(10, 8, 7))!!
        assertEquals("Bench press rest from 2:00 to 2:30", suggestion.title)
        assertEquals("Your reps went 10-8-6, then 10-8-7 with at least 2:05 of rest.", suggestion.why)
    }

    @Test
    fun aDropThatHasAnotherReasonChangesNothing() {
        assertNull("a normal loss", after(3) { bench(10, 9, 8, daysAgo = it) })
        assertNull("the rest was cut short", after(3) { bench(10, 8, 6, rested = 60, daysAgo = it) })
        assertNull("a long break", after(3) { bench(10, 8, 6, rested = 600, daysAgo = it) })
        assertNull("stopped earlier on purpose", after(3) { bench(10, 8, rir = listOf(1, 3), daysAgo = it) })
        assertNull("still all the reps", after(3) { bench(16, 12, plan = EIGHT_TO_TWELVE, daysAgo = it) })
        assertNull("other weights", after(3) { day -> bench(10, 6, weightG = { 80_000L + it * 5_000 }, daysAgo = day) })
        assertNull("a drop set in between", after(3) { day -> bench(10, 8, 6, type = { if (it == 1) SetType.DROP else SetType.WORKING }, daysAgo = day) })
        assertNull("a superset", after(3) { bench(10, 8, 6, daysAgo = it).copy(superset = 1) })
        assertNull("imported, so without real times", after(3) { bench(10, 8, 6, prefix = "mf-", daysAgo = it) })
    }

    @Test
    fun clearlyReadyThreeTimesMakesItShorter() {
        val spare = listOf(3L, 3L, 2L)
        assertNull(after(2) { bench(10, 10, 10, rir = spare, daysAgo = it) })
        assertEquals(90L, after(3) { bench(10, 10, 10, rir = spare, daysAgo = it) })
        assertEquals("You kept all your reps 3 workouts in a row, with reps to spare.", suggested(bench(10, 10, 10, rir = spare))!!.why)
        assertEquals("started early each time", 90L, after(3) { bench(10, 10, 10, rested = 80, daysAgo = it) })
        assertEquals("You kept all your reps 3 workouts in a row, with 1:20 of rest or less.", suggested(bench(10, 10, 10, rested = 80))!!.why)
        assertNull("nobody knows how hard it was", after(3) { bench(10, 10, 10, daysAgo = it) })
        assertNull("nothing left at the end", after(3) { bench(10, 10, 10, rir = listOf(3, 1, 0), daysAgo = it) })
        assertNull("written down afterwards", after(3) { bench(10, 10, 10, rested = -50, daysAgo = it) })
        assertNull("heavy sets keep 2 minutes", after(3) { bench(5, 5, 5, rested = 80, daysAgo = it) })
    }

    @Test
    fun easierDaysAndLighterWeeksSayNothing() {
        val easy = bench(10, 10, 10, rested = 80)
        for (day in 1L..2L) save(bench(10, 10, 10, rested = 80, daysAgo = day), day)
        assertEquals(90L, suggested(easy)?.to)
        assertTrue(runBlocking { store.read { restSuggestions("workout-now", workout(easy).copy(easier = true), today) { false } } }.isEmpty())
        runBlocking { store.edit { add(LIGHTER_WEEK, LighterWeek(today.minusDays(8), today.minusDays(2))) } }
        assertNull("only one of the two before it still counts", suggested(easy))
        runBlocking { store.edit { add(LIGHTER_WEEK, LighterWeek(today, today.plusDays(6))) } }
        save(bench(10, 10, 10, rested = 80, daysAgo = 9), 9)
        assertNull("today is in a lighter week", suggested(easy))
    }

    @Test
    fun itDoesNotGoUpAndDown() {
        // At 1:30 the reps fell, and at 2:00 there is plenty left.
        for (day in 4L..5L) save(bench(10, 8, 6, rested = 90, daysAgo = day), day)
        for (day in 1L..2L) save(bench(10, 10, 10, rir = listOf(3, 3, 3), daysAgo = day), day)
        assertNull(suggested(bench(10, 10, 10, rir = listOf(3, 3, 3))))
    }

    @Test
    fun whatTheOwnerSetStaysUntilThereIsSomethingNew() {
        for (day in 1L..3L) save(bench(10, 8, 6, daysAgo = day), day)
        runBlocking { store.edit { set(EXERCISE_SETTINGS, id, ExerciseSettings(restS = 90)) } }
        assertNull(suggested(bench(10, 8, 6)))
        runBlocking { store.edit { set(EXERCISE_SETTINGS, id, ExerciseSettings(restS = 0)) } }
        assertNull("no timer, nothing to change", suggested(bench(10, 8, 6)))
    }

    /** Opens the finish page of a workout that calls for a longer rest. */
    private fun finishPage(restS: Long? = null) {
        runBlocking { store.edit { followProgram(today.minusDays(30), PUSH.copy(exercises = PUSH.exercises.map { if (it.id == "plan-bench-00") it.copy(restS = restS) else it })) } }
        save(bench(10, 8, 6, daysAgo = 3, restS = restS), 3)
        val workout = save(bench(10, 7, 6, restS = restS))
        val navigator = object : Navigator {
            override fun open(screen: NavKey) = Unit
            override fun back() = Unit
            override fun close(screen: NavKey) {
                closed++
            }
        }
        compose.setContent {
            LabTheme { Surface(color = MaterialTheme.colorScheme.background) { FinishScreen(FinishWorkout(workout), navigator) } }
        }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Note (optional)")).fetchSemanticsNodes().isNotEmpty() }
    }

    private val row = "Bench press: 2:30 instead of 2:00"

    private fun flip() {
        compose.onNodeWithText(row, substring = true).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun finish() {
        compose.onNodeWithText("Finish").performClick()
        // The save runs on the main thread, which has nothing on screen to wait for.
        compose.waitUntil(10_000) {
            shadowOf(app.mainLooper).idle()
            closed > 0
        }
    }

    private fun asks() = compose.onAllNodes(hasText(row, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    @Test
    fun askingFirstChangesNothingUntilASwitchIsOn() {
        finishPage()
        picture("rest-times-ask")
        finish()
        assertNull(rest())
        assertTrue(changes().isEmpty())
        // Not asked again for a while.
        assertTrue(RefusedRests.of(app).has("Bench press rest from 2:00 to 2:30", today.plusDays(27)))
        assertFalse(RefusedRests.of(app).has("Bench press rest from 2:00 to 2:30", today.plusDays(28)))
    }

    @Test
    fun aYesChangesItAndUndoBringsItBack() {
        finishPage()
        flip()
        finish()
        assertEquals(150L, rest())
        val change = changes().single()
        assertFalse(change.data.byItself)
        assertTrue(runBlocking { store.edit { undoAutomatic(change.id, now()) } })
        assertNull(rest())
        // The same reps would call for it again after new workouts, but the owner took it back.
        save(bench(10, 8, 6, daysAgo = 1), 1)
        assertNull(suggested(bench(10, 8, 6)))
    }

    @Test
    @Config(qualifiers = "+night")
    fun doItChangesItWithoutATap() {
        mode(AutoMode.DO_IT)
        finishPage()
        picture("rest-times-do-it-dark")
        finish()
        assertEquals(150L, rest())
        assertTrue(changes().single().data.byItself)
    }

    @Test
    fun doItCanStillBeTurnedOffOnce() {
        mode(AutoMode.DO_IT)
        finishPage()
        flip()
        finish()
        assertNull(rest())
    }

    @Test
    fun offSaysNothing() {
        mode(AutoMode.OFF)
        finishPage()
        assertFalse(asks())
    }

    @Test
    fun theProgramsOwnRestOnlyChangesAfterAYes() {
        mode(AutoMode.DO_IT)
        finishPage(restS = 120)
        picture("rest-times-program")
        flip()
        finish()
        val versions = runBlocking { store.read { programs(today) } }.single().data
        assertEquals(150L, versions.routines[0].exercises[0].restS)
        assertNull("the exercise's own rest stays", rest())
        assertFalse(changes().single().data.byItself)
    }

    @Test
    fun theProgramsOwnRestStaysWithoutAYes() {
        mode(AutoMode.DO_IT)
        finishPage(restS = 120)
        assertTrue(asks())
        finish()
        assertEquals(120L, runBlocking { store.read { programs(today) } }.single().data.routines[0].exercises[0].restS)
        assertTrue(changes().isEmpty())
    }

    @Test
    fun theExercisePageSaysWhatChangedAndCanUndoIt() {
        for (day in 1L..2L) save(bench(10, 8, 6, daysAgo = day), day)
        mode(AutoMode.DO_IT)
        runBlocking { store.edit { changeRests("workout-now", workout(bench(10, 8, 6)), setOf("Bench press rest from 2:00 to 2:30"), now()) } }
        assertEquals(150L, rest())
        compose.setContent { LabTheme { Surface { RestCard(id, 150) {} } } }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("The app changed this from 2:00 to 2:30", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        picture("rest-times-exercise")
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(10_000) { rest() == null }
    }
}
