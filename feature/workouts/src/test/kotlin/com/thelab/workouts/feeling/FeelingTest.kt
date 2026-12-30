package com.thelab.workouts.feeling

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.EXERCISE
import com.thelab.core.data.Feeling
import com.thelab.core.data.Feeling.Question
import com.thelab.core.data.LabStore
import com.thelab.core.data.LifePause
import com.thelab.core.data.PLANNED_WORKOUT
import com.thelab.core.data.PlannedWorkout
import com.thelab.core.data.Readiness
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.feeling
import com.thelab.core.data.setFeeling
import com.thelab.core.data.startLifePause
import com.thelab.core.data.workoutInProgress
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.PUSH
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.anExercise
import com.thelab.workouts.session.askAbout
import com.thelab.workouts.session.followProgram
import com.thelab.workouts.session.now
import com.thelab.workouts.session.planned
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
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class FeelingTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val visibility = FeatureVisibility.load(RuntimeEnvironment.getApplication())
    private var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome))
    private val today = LocalDate.now()
    private val routine = PUSH.copy(exercises = listOf(planned("bench", BENCH, List(3) { EIGHT_TO_TWELVE })))

    /** A bench press three days ago, and an older one that had [best] reps with the same weight. */
    private fun fill(best: Long) = runBlocking {
        store.edit {
            set(EXERCISE, "made-up-bench-press", BENCH)
            followProgram(today.minusDays(30), routine)
            for ((daysAgo, reps) in listOf(10L to best, 3L to 8L)) {
                val at = now().minusDays(daysAgo)
                val sets = List(3) { aSet("p$daysAgo$it", 60_000, reps, at.plusMinutes(3L * it), plan = EIGHT_TO_TWELVE) }
                add(WORKOUT, aWorkout(anExercise("past$daysAgo", BENCH, *sets.toTypedArray(), planId = routine.exercises[0].id), at = at, endedAt = at.plusMinutes(18)))
            }
        }
        Unit
    }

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
            val holder = rememberSaveableStateHolder()
            LabTheme {
                CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
                    Surface(color = MaterialTheme.colorScheme.background) { holder.SaveableStateProvider(screens.size) { entries(screens.last()).Content() } }
                }
            }
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(text: String) = compose.waitUntil(10_000) { shows(text) }
    private fun tap(text: String, scroll: Boolean = false) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText(text)).onLast().let { if (scroll) it.performScrollTo() else it }.performClick()
    }

    private fun saved() = runBlocking { store.read { feeling(today) } }
    private fun current(): Workout? = runBlocking { store.read { workoutInProgress() } }?.data
    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun answer(sleep: Int, muscles: Int, energy: Int) {
        for ((question, value) in listOf("Sleep" to sleep, "Muscles" to muscles, "Energy" to energy)) {
            val chip = hasContentDescription("$question $value of 5")
            compose.waitUntil(10_000) { compose.onAllNodes(chip).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(chip).performClick()
        }
        compose.waitUntil(10_000) { saved() == Feeling(today, sleep, muscles, energy) }
    }

    private fun startButton() = compose.onNode(hasText("Start Upper A")).getUnclippedBoundsInRoot().top

    private fun roughDay(suffix: String) {
        fill(best = 12)
        show()
        waitFor("1 is rough, 5 is great")
        picture("feeling-ask-$suffix")
        val before = startButton()
        answer(2, 1, 2)
        waitFor("Take it easier")
        assertEquals("the start button doesn't move from under a finger", before, startButton())
        picture("feeling-easier-$suffix")
    }

    @Test
    fun light() {
        roughDay("light")
        tap("Not feeling it")
        waitFor("Easier today: fewer sets")
        assertTrue(current()!!.easier)
    }

    @Test
    @Config(qualifiers = "+night")
    fun dark() = roughDay("dark")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        fill(best = 12)
        show()
        waitFor("1 is rough, 5 is great")
        answer(2, 1, 2)
        waitFor("Take it easier")
        picture("feeling-large-text")
    }

    @Test
    fun aGoodDayNamesARecordToTryAndChangesNothing() {
        // The plan has 9 reps, and the best is 10.
        fill(best = 10)
        show()
        answer(5, 4, 4)
        waitFor("Go for it")
        waitFor("A good day to try a record: Bench press 60 kg × 11. That's 2 reps more than planned.")
        picture("feeling-push")
        compose.onNode(hasContentDescription("Sleep 5 of 5")).assertIsSelected()
        tap("Start Upper A")
        compose.waitUntil(10_000) { current() != null }
        assertEquals(List(3) { 60_000L to 9L }, current()!!.exercises.single().sets.map { it.weightG to it.reps })
        waitFor("Sleep 5, muscles 4, energy 4")
        picture("feeling-in-workout")
    }

    @Test
    fun aSecondTapTakesAnAnswerBack() {
        fill(best = 12)
        show()
        answer(3, 3, 4)
        waitFor("Upper A as written.")
        compose.onNode(hasContentDescription("Muscles 3 of 5")).performClick()
        waitFor("1 is rough, 5 is great")
        assertEquals(Feeling(today, sleep = 3, energy = 4), saved())
    }

    @Test
    fun itCanBeAnsweredAfterStartingButNotAfterTheFirstSet() {
        fill(best = 12)
        show()
        tap("Start Upper A")
        tap("How do you feel?")
        waitFor("Back to the workout")
        answer(1, 2, 2)
        waitFor("Take it easier")
        picture("feeling-page")
        tap("Not feeling it")
        waitFor("Made the rest easier")
        assertTrue(current()!!.easier)
        tap("Back to full")
        compose.waitUntil(10_000) { !current()!!.easier }
        waitFor("Sleep 1, muscles 2, energy 2")
        tap("Log 60 kg × 9")
        waitFor("Rough day?")
        assertFalse(shows("Sleep 1"))
    }

    @Test
    fun afterTrainingItIsTooLateToAsk() {
        fill(best = 12)
        val at = now().minusMinutes(1)
        runBlocking { store.edit { add(WORKOUT, aWorkout(anExercise("done", BENCH, aSet("done", 60_000, 9, at)), at = at, endedAt = at, routineId = routine.id)) } }
        show()
        waitFor("done today")
        assertFalse(shows("1 is rough"))
    }

    @Test
    fun aWorkoutForOneDayAsksToo() {
        fill(best = 12)
        runBlocking { store.edit { add(PLANNED_WORKOUT, PlannedWorkout(today, "Hotel", null, null, listOf(planned("hotel", BENCH, List(3) { EIGHT_TO_TWELVE })))) } }
        show()
        answer(1, 1, 1)
        waitFor("Start it, then tap \"Not feeling it\"")
    }

    @Test
    fun itCanBeHidden() {
        visibility.setShown(FEELING_PART.id, false)
        fill(best = 12)
        show()
        waitFor("Start Upper A")
        assertFalse(shows("1 is rough"))
        tap("Start Upper A")
        waitFor("Rough day?")
        assertFalse(shows("How do you feel?"))
    }

    private fun advice(workout: Workout?, estimates: Boolean = true) = runBlocking { store.read { feelingAdvice(today, estimates) { workout } } }

    private fun plannedBench(kilos: Long, reps: Long) = aWorkout(anExercise("now", BENCH, aSet("now", kilos * 1000, reps)), at = now())

    @Test
    fun theClosestRecordIsFound() {
        fill(best = 10)
        runBlocking { store.edit { Question.entries.forEach { setFeeling(today, it, 5) } } }
        fun more(kilos: Long, reps: Long, estimates: Boolean = true) = advice(plannedBench(kilos, reps), estimates).record?.more
        assertEquals("it is in the plan already", 0L, more(60, 11))
        assertEquals(1L, more(60, 10))
        assertNull("too far away", more(60, 8))
        assertNull("estimated maxes are hidden, and the weight is no record", more(60, 11, estimates = false))
        assertEquals("a heavier weight than ever", 0L, more(65, 5, estimates = false))
        assertEquals("Your plan has a record in it: Bench press 60 kg × 11.", advice(plannedBench(60, 11)).text("Upper A", WeightUnit.KG, WayToEase.BUTTON_HERE))
        assertEquals("No record is within reach today. Take an extra rep where a set feels good.", advice(plannedBench(60, 5)).text("Upper A", WeightUnit.KG, WayToEase.BUTTON_HERE))
    }

    @Test
    fun aGreatDayOnHoldIsNoReasonForMore() {
        fill(best = 10)
        runBlocking {
            store.edit {
                Question.entries.forEach { setFeeling(today, it, 5) }
                startLifePause(LifePause.Reason.SICK, today)
            }
        }
        val advice = advice(plannedBench(60, 11))
        assertEquals(Readiness.AS_PLANNED, advice.readiness)
        assertNull(advice.record)
        assertTrue(advice.text("Upper A", WeightUnit.KG, WayToEase.BUTTON_HERE)!!.startsWith("You feel great, but you're on hold while"))
    }

    @Test
    fun claudeHearsHowItFelt() {
        val text = askAbout(plannedBench(60, 11), emptyMap(), WeightUnit.KG, today, Feeling(today, 4, null, 2))!!
        assertTrue(text, "How I felt before it, from 1 (rough) to 5 (great): sleep 4, energy 2." in text)
    }
}
