package com.thelab.workouts.lighter

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.Navigator
import com.thelab.core.data.AutoMode
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.LIGHTER_WEEK
import com.thelab.core.data.LIGHTER_WEEKS
import com.thelab.core.data.LabStore
import com.thelab.core.data.LighterWeek
import com.thelab.core.data.Muscle
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.PlannedWorkout
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.Workout
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.lighterWeeks
import com.thelab.core.data.planLighterWeek
import com.thelab.core.data.setMode
import com.thelab.core.data.undoAutomatic
import com.thelab.core.data.weekStart
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import com.thelab.workouts.advice.suggestions
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.ROW
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.anExercise
import com.thelab.workouts.session.followProgram
import com.thelab.workouts.session.newWorkout
import com.thelab.workouts.session.now
import com.thelab.workouts.session.planned
import com.thelab.workouts.session.programChanges
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class LighterWeekTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val today = LocalDate.now()
    private var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome))

    private val squat = Exercise("Squat", Muscle.QUADS, listOf(Muscle.GLUTES), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    private val curl = Exercise("Curl", Muscle.BICEPS, emptyList(), Equipment.DUMBBELL, Tracking.WEIGHT_REPS)
    private val drop = PlannedSet(SetType.DROP)
    private val fullBody = Routine(
        "routine-full", "Full body",
        listOf(
            planned("bench", BENCH, listOf(PlannedSet(SetType.WARM_UP, repsMin = 5)) + List(4) { EIGHT_TO_TWELVE }),
            planned("squat", squat, List(3) { EIGHT_TO_TWELVE }),
            planned("row", ROW, List(3) { EIGHT_TO_TWELVE } + drop),
            planned("curl", curl, listOf(EIGHT_TO_TWELVE)),
        ),
    )

    /** Three weekly workouts in which bench, squat and row go down, and curls go up. */
    private fun tiredWeeks() = runBlocking {
        store.edit {
            followProgram(today.minusDays(40), fullBody)
            for ((n, back) in listOf(15L, 8L, 1L).withIndex()) {
                val at = now().minusDays(back)
                fun sets(id: String, grams: Long, reps: Long, count: Int) = Array(count) { aSet("$id$it", grams, reps, at, plan = EIGHT_TO_TWELVE) }
                add(WORKOUT, aWorkout(
                    anExercise("bench", BENCH, *sets("b", 80_000, 11L - n, 4), planId = "plan-bench-00"),
                    anExercise("squat", squat, *sets("s", 100_000, 10L - n, 3), planId = "plan-squat-00"),
                    anExercise("row", ROW, *sets("r", 60_000, 11L - n, 3), planId = "plan-row-00"),
                    anExercise("curl", curl, *sets("c", 15_000, 8L + n, 1), planId = "plan-curl-00"),
                    at = at, endedAt = at.plusHours(1), routineId = "routine-full",
                ))
            }
        }
    }

    private fun start(): Workout = runBlocking { store.read { newWorkout("program-1", fullBody, now(), ExerciseLibrary.of(app)) } }
    private fun plan(from: LocalDate) = runBlocking { store.edit { planLighterWeek(from, today) } }
    private fun planned() = runBlocking { store.read { lighterWeeks() } }

    @Test
    fun halfTheSetsKeepsWarmUpsAndTheFirstSets() {
        fun half(vararg types: SetType) = types.withIndex().toList().half { it.value }.map { it.index }
        val (work, warm) = SetType.WORKING to SetType.WARM_UP
        assertEquals(listOf(0, 1, 2), half(warm, work, work, work, work))
        assertEquals("rounded up", listOf(0, 1), half(work, work, work))
        assertEquals("never none", listOf(0), half(work))
        assertEquals("without what makes a set harder", listOf(0), half(work, SetType.DROP, work, SetType.REST_PAUSE))
        assertEquals(emptyList<Int>(), half())
    }

    @Test
    fun aWorkoutInALighterWeekIsLighterAndTheNextOneGoesOnFromBefore() = runBlocking {
        tiredWeeks()
        val before = start()
        assertEquals(listOf(5, 3, 4, 1), before.exercises.map { it.sets.size })
        plan(today)
        val lighter = start()
        assertEquals("half of 4, 3, 3 and 1, and the warm-up", listOf(3, 2, 2, 1), lighter.exercises.map { it.sets.size })
        val bench = lighter.exercises.first().sets.last()
        assertEquals("the same weight, with reps to spare", 80_000L to 7L, bench.weightG to bench.reps)
        assertTrue(store.read { suggestions(lighter.exercises.first(), lighter) }.last()!!.reason.startsWith("Lighter week"))
        assertEquals("fewer sets are not offered as a change of the program", emptyList<String>(), store.read { programChanges(lighter, today, emptyMap()) }.map { it.text })

        // It is done as suggested, and then the week is over.
        store.edit {
            all(LIGHTER_WEEK).forEach { change(LIGHTER_WEEK, it.id, LighterWeek(today.minusDays(7), today.minusDays(1))) }
            val at = now().minusHours(20).takeIf { it.toLocalDate() < today } ?: now().minusDays(1)
            // Yesterday's normal workout moves back, so that only the lighter one is in the week.
            all(WORKOUT).last().let { change(WORKOUT, it.id, it.data.copy(day = today.minusDays(8), at = it.data.at.minusDays(7))) }
            add(WORKOUT, lighter.copy(day = today.minusDays(1), at = at, endedAt = at.plusHours(1), exercises = lighter.exercises.map { e -> e.copy(sets = e.sets.map { it.copy(doneAt = at) }) }))
        }
        val after = start()
        assertEquals("the whole program is back", listOf(5, 3, 4, 1), after.exercises.map { it.sets.size })
        assertEquals("numbers as if the lighter week wasn't there", before.numbers(), after.numbers())
    }

    private fun Workout.numbers() = exercises.map { exercise -> exercise.sets.filter { it.type == SetType.WORKING }.map { it.weightG to it.reps } }

    // ---- On screen ----

    private fun show() {
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                screens = screens + screen
            }

            override fun back() {
                screens = screens.dropLast(1)
            }

            override fun close(screen: NavKey) {
                if (screens.last() == screen) back()
            }
        }
        val entries = entryProvider<NavKey> { with(WorkoutsFeature) { screens(navigator) } }
        compose.setContent {
            LabTheme { Surface(color = MaterialTheme.colorScheme.background) { entries(screens.last()).Content() } }
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(text: String) = compose.waitUntil(10_000) { shows(text) }
    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)
    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodes(hasText(text)).onLast().performClick()
    }

    private fun lookAround(suffix: String) {
        tiredWeeks()
        show()
        waitFor("Consider a lighter week")
        waitFor("Bench press, Squat and Cable row went down at the same time")
        picture("lighter-week-card-$suffix")
        tap("Consider a lighter week")
        waitFor("3 of 4 lifts are stuck")
        waitFor("Down over 3 workouts")
        picture("lighter-week-page-$suffix")
        tap("Use it next week")
        waitFor("Planned")
        val monday = today.weekStart(WeekStart.MONDAY).plusWeeks(1)
        assertEquals(LighterWeek(monday, monday.plusDays(6)), planned().single())
        picture("lighter-week-planned-$suffix")
        tap("Call it off")
        waitFor("Why now")
        assertEquals(0, planned().size)
    }

    @Test
    fun light() = lookAround("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = lookAround("dark")

    @Test
    fun oneTapOnTheCardPlansIt() {
        tiredWeeks()
        show()
        tap("Use it next week")
        waitFor("Starts ")
        assertFalse(shows("Consider a lighter week"))
        assertEquals(1, planned().size)
    }

    @Test
    fun aWeekStartedTodayShowsAndCanBeEnded() {
        tiredWeeks()
        show()
        tap("Consider a lighter week")
        tap("Start today")
        waitFor("Going on now")
        compose.runOnIdle { screens = listOf(WorkoutsHome) }
        waitFor("Half the sets.")
        picture("lighter-week-going-on")
        tap("Start Full body")
        waitFor("Lighter week: your usual weight")
        picture("lighter-week-workout")
        assertEquals("the warm-up counts too", "0 of 8", Regex("0 of \\d+").find(progress())?.value)
        compose.runOnIdle { screens = listOf(WorkoutsHome) }
        tap("Lighter week")
        tap("End it now")
        waitFor("Today is the last day.")
        assertFalse(shows("End it now"))
        assertEquals("a workout was started, so today stays in it", listOf(LighterWeek(today, today)), planned())
    }

    private fun progress() = compose.onAllNodes(hasText("sets done", substring = true)).fetchSemanticsNodes().joinToString { it.config.toString() }

    @Test
    fun notNowKeepsQuiet() {
        tiredWeeks()
        show()
        tap("Consider a lighter week")
        waitFor("Not now")
        compose.onAllNodes(hasText("Not now")).onLast().performScrollTo().performClick()
        waitFor("Example program")
        assertFalse(shows("Consider a lighter week"))
        assertTrue(NotNow(app).isQuiet(today.plusDays(13)))
        assertFalse(NotNow(app).isQuiet(today.plusDays(14)))
        assertFalse("a clock that was wrong", NotNow(app).isQuiet(today.minusDays(30)))
        assertEquals(0, planned().size)
    }

    @Test
    fun aYesIsListedAndCanBeUndoneUntilItIsUsed() {
        tiredWeeks()
        show()
        tap("Use it next week")
        waitFor("Starts ")
        fun change() = runBlocking { store.read { automaticChanges(today, 5, LIGHTER_WEEKS) } }.single()
        assertTrue(change().data.title.startsWith("Lighter week from "))
        assertEquals("Bench press, Squat and Cable row went down at the same time.", change().data.why)
        assertTrue(change().canUndo)
        val id = change().id
        runBlocking { store.edit { undoAutomatic(id, now()) } }
        waitForGone("Starts ")
        assertEquals(0, planned().size)
        assertFalse("what was undone isn't suggested again right away", shows("Consider a lighter week"))
        assertFalse(runBlocking { store.read { lighterNews(today) } }.suggest)

        runBlocking { store.edit { takeLighterWeek(today, today, now()) } }
        fun newest() = runBlocking { store.read { automaticChanges(today, 1, LIGHTER_WEEKS) } }.single()
        assertTrue(newest().canUndo)
        runBlocking { store.edit { add(WORKOUT, newWorkout("program-1", fullBody, now(), ExerciseLibrary.of(app))) } }
        assertFalse("a workout was started in it", newest().canUndo)
    }

    private fun waitForGone(text: String) = compose.waitUntil(10_000) { !shows(text) }

    @Test
    fun turnedOffItSuggestsNothing() {
        tiredWeeks()
        assertTrue(runBlocking { store.read { lighterNews(today) } }.suggest)
        runBlocking { store.edit { setMode(LIGHTER_WEEKS, AutoMode.OFF) } }
        show()
        waitFor("Example program")
        assertFalse(shows("Consider a lighter week"))
        runBlocking { store.edit { takeLighterWeek(today, today, now()) } }
        assertEquals("it can still be taken by hand", 1, planned().size)
        assertEquals(0, runBlocking { store.read { automaticChanges(today, 5) } }.size)
    }

    @Test
    fun aWorkoutPlannedForOneDayKeepsItsSets() {
        plan(today)
        val once = PlannedWorkout(today, "Hotel gym", null, null, fullBody.exercises)
        val workout = runBlocking { store.read { newWorkout("made-up-once", once, now(), ExerciseLibrary.of(app)) } }
        assertEquals(listOf(5, 3, 4, 1), workout.exercises.map { it.sets.size })
    }

    @Test
    fun withoutAReasonItCanStillBeTaken() {
        runBlocking { store.edit { followProgram(today.minusDays(3), fullBody) } }
        show()
        waitFor("Example program")
        assertFalse(shows("lighter week"))
        tap("Example program")
        waitFor("Take a lighter week")
        compose.onAllNodes(hasText("Take a lighter week")).onLast().performScrollTo().performClick()
        waitFor("There aren't enough workouts yet")
        picture("lighter-week-no-reason")
    }
}
