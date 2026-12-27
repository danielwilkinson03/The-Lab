package com.thelab.workouts.stuck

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
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.LIFE_PAUSE
import com.thelab.core.data.LabStore
import com.thelab.core.data.LifePause
import com.thelab.core.data.LiftGoal
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Routine
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.activeProgram
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.planLighterWeek
import com.thelab.core.data.saveProgram
import com.thelab.core.data.setMode
import com.thelab.core.data.startLifePause
import com.thelab.core.data.undoAutomatic
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.lighter.NotNow
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.followProgram
import com.thelab.workouts.session.newWorkout
import com.thelab.workouts.session.now
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.DayOfWeek
import com.thelab.workouts.workoutWeekTips
import com.thelab.core.data.weekStart
import com.thelab.core.data.weekReview
import com.thelab.core.data.preferences
import com.thelab.core.data.ACTIVE_PROGRAM
import com.thelab.core.data.ActiveProgram
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.Program
import com.thelab.core.FeatureVisibility
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class StuckTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val library = ExerciseLibrary.of(app)
    private val today = LocalDate.now()
    private var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome))

    private val bench = "std-barbell-bench-press"
    private val raise = "std-dumbbell-lateral-raise"
    private val squat = "std-barbell-squat"

    private fun plan(id: String, vararg sets: PlannedSet = Array(3) { EIGHT_TO_TWELVE }, place: String = "a") =
        PlannedExercise("plan-$place-$id", id, library.original(id)!!, sets.toList())

    private val upper = Routine("routine-upper", "Upper", listOf(plan(bench), plan(raise)))

    /** Weekly workouts of [routine], in which each exercise gets these reps on every set at its weight. The last was yesterday. */
    private fun weeks(routine: Routine, vararg lifts: Triple<String, Long, List<Long>>) = runBlocking {
        store.edit {
            for (week in lifts.first().third.indices) {
                val at = now().minusDays(1 + 7L * (lifts.first().third.lastIndex - week))
                add(WORKOUT, aWorkout(
                    *lifts.map { (id, grams, reps) ->
                        val planned = routine.exercises.first { it.exerciseId == id }
                        WorkoutExercise(
                            "exercise-$id", planned.id, id, planned.exercise, null, null, null,
                            planned.sets.mapIndexed { i, set -> aSet("$id-$i", grams, reps[week], at, plan = set) },
                        )
                    }.toTypedArray(),
                    at = at, endedAt = at.plusHours(1), routineId = routine.id,
                ))
            }
        }
    }

    private fun follow(vararg routines: Routine) = runBlocking { store.edit { followProgram(today.minusDays(60), *routines) } }

    /** The bench press stands still for five weeks, while lateral raises go up. */
    private fun stuckBench() {
        follow(upper)
        weeks(upper, Triple(bench, 80_000L, listOf(9L, 9, 8, 9, 9)), Triple(raise, 10_000L, listOf(8L, 9, 10, 11, 11)))
    }

    private fun news() = runBlocking { store.read { stuckNews(today, now(), library) } }
    private fun program() = runBlocking { store.read { activeProgram(today)!!.data } }
    private fun planned(id: String) = program().routines.flatMap { it.exercises }.filter { it.exerciseId == id }
    private fun accept(fix: Int) = news().lifts.first().let { lift -> runBlocking { store.edit { take(lift, lift.fixes[fix], today, now()) } } }

    @Test
    fun aStuckLiftGetsOtherRepsOrACloseVariation() {
        stuckBench()
        val lift = news().lifts.single()
        assertEquals("Barbell bench press", lift.name)
        assertEquals(listOf("Change to 5–8 reps", "Swap for Dumbbell bench press"), lift.fixes.map { it.button })
        assertTrue(lift.fixes[0].why, Regex("Fewer reps with more weight .* Start with about \\d.* kg for \\d reps\\.").matches(lift.fixes[0].why))
        assertFalse("not the same weight again", " 80 kg" in lift.fixes[0].why)
        assertTrue(lift.fixes[1].why.endsWith("Pick the weight the first time you do it."))
    }

    @Test
    fun otherRepsKeepTheRestOfTheProgramAndCanBeUndone() {
        stuckBench()
        val before = program()
        val workouts = runBlocking { store.read { all(WORKOUT) } }
        assertTrue(accept(0))
        val after = planned(bench).single()
        assertEquals(List(3) { EIGHT_TO_TWELVE.copy(repsMin = 5, repsMax = 8) }, after.sets)
        assertEquals(before.routines, program().routines.map { routine -> routine.copy(exercises = routine.exercises.map { if (it == after) it.copy(sets = List(3) { EIGHT_TO_TWELVE }) else it }) })
        assertEquals("history stays", workouts, runBlocking { store.read { all(WORKOUT) } })
        assertEquals("nothing more to change until it was done", 0, news().lifts.size)
        val next = runBlocking { store.read { newWorkout("program-1", activeProgram(today)!!.data.routines.single(), now(), library) } }.exercises.first().sets.first()
        assertTrue("heavier for fewer reps", next.weightG!! > 80_000 && next.reps!! in 5L..8L)

        val change = news().justChanged!!
        assertEquals("Barbell bench press: 5–8 reps instead of 8–12", change.data.title)
        assertTrue(change.data.why, change.data.why.startsWith("It was no better in the 4 workouts since "))
        assertTrue(runBlocking { store.edit { undoAutomatic(change.id, now()) } })
        assertEquals(before.routines, program().routines)
        assertNull(news().justChanged)
        assertEquals("not repeated right after an undo", 0, news().lifts.size)
    }

    @Test
    fun aVariationTakesThePlaceInTheProgram() {
        stuckBench()
        val old = planned(bench).single()
        assertTrue(accept(1))
        val new = program().routines.single().exercises.first()
        assertEquals("std-dumbbell-bench-press" to old.id, new.exerciseId to new.id)
        assertEquals(old.sets, new.sets)
    }

    @Test
    fun nothingHappensWhenTheProgramWasChangedInTheMeantime() {
        stuckBench()
        val lift = news().lifts.single()
        val changed = program().let { it.copy(routines = it.routines.map { routine -> routine.copy(exercises = routine.exercises.map { planned -> planned.copy(sets = planned.sets.take(2)) }) }) }
        runBlocking { store.edit { saveProgram(changed, today) } }
        assertFalse(runBlocking { store.edit { take(lift, lift.fixes[0], today, now()) } })
        assertEquals(2, planned(bench).single().sets.size)
        assertEquals(0, runBlocking { store.read { automaticChanges(today, 5) } }.size)
    }

    @Test
    fun afterOtherRepsTheVariationComesFirstUnlessTheLiftHasAGoal() {
        val before = Routine("routine-upper", "Upper", listOf(plan(bench, *Array(3) { PlannedSet(repsMin = 5, repsMax = 8) })))
        follow(upper)
        weeks(upper, Triple(bench, 80_000L, listOf(9L, 9, 8, 9, 9)))
        runBlocking {
            store.edit {
                val at = now().minusDays(43)
                add(WORKOUT, aWorkout(
                    WorkoutExercise("exercise-old", "plan-a-$bench", bench, before.exercises[0].exercise, null, null, null, listOf(aSet("old", 85_000, 6, at, plan = before.exercises[0].sets[0]))),
                    at = at, endedAt = at.plusHours(1), routineId = "routine-upper",
                ))
            }
        }
        assertEquals("Swap for Dumbbell bench press", news().lifts.single().fixes.first().button)
        runBlocking { store.edit { set(EXERCISE_SETTINGS, bench, ExerciseSettings(goal = LiftGoal(100_000, today))) } }
        assertEquals("Change to 5–8 reps", news().lifts.single().fixes.first().button)
    }

    @Test
    fun theSameGoalInTwoWorkoutsChangesTogether() {
        val other = Routine("routine-other", "Upper B", listOf(plan(bench, place = "b")))
        val light = Routine("routine-light", "Light", listOf(plan(bench, PlannedSet(repsMin = 15, repsMax = 20), place = "c")))
        follow(upper, other, light)
        val same = Triple(bench, 80_000L, listOf(9L, 9, 8, 9, 9))
        weeks(upper, same)
        weeks(other, same)
        val lift = news().lifts.single()
        assertEquals("the light day has goals of its own", "Barbell bench press in Upper and Upper B", lift.name)
        accept(0)
        assertEquals(listOf(5L, 5L, 5L, 5L, 5L, 5L, 15L), planned(bench).flatMap { it.sets }.map { it.repsMin })
    }

    @Test
    fun aSchemeOfItsOwnIsLeftAlone() {
        val topSet = Routine("routine-upper", "Upper", listOf(plan(bench, PlannedSet(repsMin = 3, repsMax = 5), PlannedSet(repsMin = 8, repsMax = 12))))
        follow(topSet)
        weeks(topSet, Triple(bench, 80_000L, listOf(4L, 4, 4, 4, 4)))
        assertEquals("only another exercise", listOf("Swap for Dumbbell bench press"), news().lifts.single().fixes.map { it.button })
        val percent = Routine("routine-upper", "Upper", listOf(plan(bench, PlannedSet(repsMin = 5, percentTenths = 850))))
        runBlocking { store.edit { saveProgram(activeProgram(today)!!.data.copy(routines = listOf(percent)), today) } }
        weeks(percent, Triple(bench, 80_000L, listOf(5L, 5, 5, 5, 5)))
        assertEquals("the program names the weight", 0, news().lifts.size)
    }

    @Test
    fun itKeepsQuietWhenAnotherReasonIsMoreLikely() {
        stuckBench()
        runBlocking { store.edit { setMode(STUCK_LIFTS, AutoMode.OFF) } }
        assertEquals("turned off", 0, news().lifts.size)
        runBlocking {
            store.edit {
                setMode(STUCK_LIFTS, AutoMode.ASK)
                addVersion(GOAL, Goal(today.minusDays(30), Goal.Phase.CUT, null, null))
            }
        }
        assertEquals("holding on in a cut is good", 0, news().lifts.size)
        runBlocking { store.edit { addVersion(GOAL, Goal(today, Goal.Phase.BULK, null, null)) } }
        assertEquals(1, news().lifts.size)
        runBlocking { store.edit { startLifePause(LifePause.Reason.TRAVELING, today) } }
        assertEquals("on hold", 0, news().lifts.size)
        runBlocking { store.edit { all(LIFE_PAUSE).forEach { delete(LIFE_PAUSE, it.id) } } }
        assertEquals(1, news().lifts.size)
        runBlocking { store.edit { planLighterWeek(today.plusDays(3), today) } }
        assertEquals("a lighter week comes first", 0, news().lifts.size)
    }

    @Test
    fun newRepsAreClearlyDifferent() {
        val press = library.original(bench)!!
        val small = library.original(raise)!!
        for (exercise in listOf(press, small)) for ((least, most) in listOf(3L to 5L, 5L to 5L, 4L to 6L, 5L to 8L, 6L to 8L, 6L to 10L, 8L to 10L, 8L to 12L, 10L to 15L, 12L to 15L, 15L to 20L)) {
            val new = newRange(exercise, least, most)
            assertTrue("$least–$most to $new", Math.abs(new.first + new.last - least - most) >= 5)
            assertTrue("no heavy lateral raises", exercise == press || new.first >= 8)
        }
    }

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
        compose.onAllNodes(hasText(text)).onLast().performScrollTo().performClick()
    }

    private fun lookAround(suffix: String) {
        stuckBench()
        show()
        waitFor("Barbell bench press is stuck")
        picture("stuck-card-$suffix")
        tap("Barbell bench press is stuck")
        waitFor("Swap for Dumbbell bench press")
        picture("stuck-page-$suffix")
        tap("Change to 5–8 reps")
        waitFor("Your program was changed")
        waitFor("No lift needs a change now.")
        picture("stuck-changed-$suffix")
        assertEquals(5L, planned(bench).single().sets.first().repsMin)
        tap("Undo")
        compose.waitUntil(10_000) { !shows("Your program was changed") }
        assertEquals(8L, planned(bench).single().sets.first().repsMin)
    }

    @Test
    fun light() = lookAround("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = lookAround("dark")

    @Test
    fun oneTapOnTheCardChangesIt() {
        stuckBench()
        show()
        tap("Change to 5–8 reps")
        waitFor("Barbell bench press: 5–8 reps instead of 8–12")
        assertFalse(shows("is stuck"))
    }

    @Test
    fun notNowKeepsThatLiftQuiet() {
        stuckBench()
        show()
        tap("Barbell bench press is stuck")
        tap("Not now")
        waitFor("No lift needs a change now.")
        assertTrue(NotNow(app, "stuck_lifts", bench).isQuiet(today.plusDays(13)))
        assertFalse(NotNow(app, "stuck_lifts", squat).isQuiet(today))
        compose.runOnIdle { screens = listOf(WorkoutsHome) }
        waitFor("Example program")
        assertFalse(shows("is stuck"))
    }

    @Test
    fun aLighterWeekIsSuggestedFirstWhenEverythingIsStuck() {
        val full = Routine("routine-full", "Full", listOf(plan(bench), plan(raise), plan(squat)))
        follow(full)
        val same = listOf(9L, 9, 9, 9, 9)
        weeks(full, Triple(bench, 80_000L, same), Triple(raise, 10_000L, same), Triple(squat, 100_000L, same))
        assertEquals(3, news().lifts.size)
        show()
        waitFor("Consider a lighter week")
        assertFalse(shows("is stuck"))
        NotNow(app).say(today)
        compose.runOnIdle { screens = listOf(StuckLifts) }
        waitFor("Swap for Dumbbell bench press")
        picture("stuck-several")
        compose.runOnIdle { screens = listOf(WorkoutsHome) }
        waitFor("Barbell bench press is stuck")
        waitFor("2 more are stuck too.")
    }

    private fun tips() = runBlocking { store.read { workoutWeekTips(weekReview(today, 1), now(), app, FeatureVisibility()) } }

    @Test
    fun theWeeklyReviewSuggestsTheSameFix() {
        stuckBench()
        val tip = tips().single { it.id == "workouts.stuck.$bench" }
        assertTrue(tip.button!!, tip.button!!.startsWith("Change to"))
        runBlocking { store.edit { tip.take!!(now()) } }
        assertEquals(1, runBlocking { store.read { automaticChanges(today, 5, STUCK_LIFTS) } }.size)
        assertTrue(tips().none { it.id == tip.id })
    }

    @Test
    fun theWeeklyReviewLeavesOutWhatWasTurnedDown() {
        stuckBench()
        NotNow(app, "stuck_lifts", bench).say(today)
        assertTrue(tips().none { it.id == "workouts.stuck.$bench" })
    }

    @Test
    fun aProgramThatAsksTooMuchForThreeWeeksShouldFitTheWeek() {
        val everyOtherDay = listOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)
        val days = everyOtherDay.map { upper.copy(id = "routine-$it", exercises = listOf(plan(squat, place = "$it")), weekdays = listOf(it)) }
        val thisWeek = runBlocking { store.read { today.weekStart(preferences().weekStartsOn) } }
        runBlocking {
            store.edit {
                addVersion(PROGRAM, Program(today.minusDays(60), "made-up-fixed", "Made-up fixed", Program.Order.WEEKDAYS, days))
                addVersion(ACTIVE_PROGRAM, ActiveProgram(today.minusDays(60), "made-up-fixed"))
                for ((week, workouts) in listOf(3L to 2, 2L to 1, 1L to 2)) for (n in 0 until workouts) {
                    val at = now().with(thisWeek.minusWeeks(week).plusDays(2L * n)).withHour(12)
                    add(WORKOUT, aWorkout(WorkoutExercise("exercise-$n", null, squat, library.original(squat)!!, null, null, null, listOf(aSet("set-$n", 80_000, 8, at))), at = at, endedAt = at.plusHours(1)))
                }
            }
        }
        val tip = tips().single { it.id == "workouts.fewer-days" }
        assertEquals("Fit your program to 2 days a week", tip.title)
        assertEquals("You trained 2, 1 and 2 times in the last 3 weeks, and it asks for 4. With fewer days, every muscle still gets its turn.", tip.why)
    }
}
