package com.thelab.workouts.session

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.Background
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.AutoMode
import com.thelab.core.data.Exercise
import com.thelab.core.data.GYM
import com.thelab.core.data.LabStore
import com.thelab.core.data.NewRecord
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Preferences
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.bestsIn
import com.thelab.core.data.recordsIn
import com.thelab.core.data.setMode
import com.thelab.core.data.toBeat
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.adjust.SETS_LEFT
import com.thelab.workouts.gym.usualEquipment
import com.thelab.workouts.history.ESTIMATED_MAX_PART
import com.thelab.workouts.timebox.TimeLimit
import com.thelab.workouts.timebox.TimeLimits
import com.thelab.workouts.timer.LocalRestClock
import com.thelab.workouts.timer.REST_TIMER_PART
import java.time.Instant
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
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

private const val LB = 453.59237

/** A made-up record on the bench, seen before and after its set. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class RecordsTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val visibility = FeatureVisibility()
    private var screen by mutableStateOf<NavKey>(PropUp(""))
    private var clock by mutableStateOf(Instant.now())
    private var buzzes = 0
    private val started = now().minusMinutes(5)
    private lateinit var id: String

    @After
    fun stopTimer() = Background.stop(app)

    private fun lb(pounds: Int) = Math.round(pounds * LB)

    private fun bench(vararg sets: Pair<Int, Long>) = anExercise("bench", BENCH, *sets.mapIndexed { i, (weight, reps) -> aSet("b$i", lb(weight), reps) }.toTypedArray())

    /** 185 lb × 8 three weeks ago, and now [sets]. */
    private fun show(vararg sets: Pair<Int, Long>, plan: PlannedSet? = null, from: (String) -> NavKey) {
        runBlocking {
            store.edit {
                set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.MONDAY))
                val gym = add(GYM, usualEquipment("Example gym", WeightUnit.LB))
                val then = now().minusDays(21)
                add(WORKOUT, aWorkout(bench(185 to 8, 185 to 7).let { it.copy(sets = it.sets.map { set -> set.copy(doneAt = then) }) }, at = then, endedAt = then.plusHours(1)))
                id = add(WORKOUT, aWorkout(bench(*sets).let { it.copy(sets = it.sets.map { set -> set.copy(plan = plan) }) }, at = started).copy(gymId = gym))
            }
        }
        screen = from(id)
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                this@RecordsTest.screen = screen
            }

            override fun back() = open(DoWorkout(id))
        }
        val haptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                buzzes++
            }
        }
        val entries = entryProvider<NavKey> { with(WorkoutsFeature) { screens(navigator) } }
        compose.setContent {
            LabTheme {
                CompositionLocalProvider(LocalRestClock provides { clock }, LocalHapticFeedback provides haptics, LocalFeatureVisibility provides visibility) {
                    LabHued(LabHue.ORANGE) { Surface(color = MaterialTheme.colorScheme.background) { entries(screen).Content() } }
                }
            }
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(text: String) {
        compose.waitUntil(10_000) { shows(text) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP + 100)
        compose.waitForIdle()
    }

    private fun tap(text: String) = compose.onNode(hasText(text) and hasClickAction()).performClick()
    private fun tapAnywhere() = compose.onNode(hasClickAction() and hasText("Tap anywhere", substring = true)).performClick()
    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun inTheWorkout(suffix: String) {
        show(190 to 8, 190 to 8, 190 to 6, from = ::DoWorkout)
        waitFor("This set would be a record")
        assertTrue(shows("Your best: 185 lb × 8"))
        assertEquals(0, buzzes)
        picture("record-before-$suffix")
        tap("Log 190 lb × 8")
        waitFor("New record")
        assertTrue(shows("Estimated max 235.9 lb, up 6.2 lb since "))
        assertEquals(2, buzzes)
        // The same again beats nothing.
        assertFalse(shows("would be a record"))
        picture("record-after-$suffix")
    }

    @Test
    fun light() = inTheWorkout("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = inTheWorkout("dark")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        inTheWorkout("large-text")
    }

    /** The most there can be at the bottom of the screen: the question about reps in reserve comes with it. */
    @Test
    fun theStampLeavesRoomForTheRest() {
        show(190 to 8, 190 to 8, plan = EIGHT_TO_TWELVE, from = ::DoWorkout)
        waitFor("This set would be a record")
        tap("Log 190 lb × 8")
        waitFor("New record")
        assertTrue(shows("How many more could you have done?"))
        picture("record-with-reps-in-reserve")
        // Two left make the estimate higher, but it is still the same record.
        tap("2")
        waitFor("Estimated max 253.3 lb")
        assertEquals(2, buzzes)
    }

    /** Everything the app can have to say after one set, on the room that is left between the clock and the tabs. */
    private fun everythingAtOnce(suffix: String, room: Int) {
        runBlocking { store.edit { setMode(SETS_LEFT, AutoMode.ASK) } }
        show(190 to 15, 190 to 8, 190 to 8, 190 to 8, 190 to 8, 190 to 8, plan = EIGHT_TO_TWELVE, from = ::DoWorkout)
        TimeLimits.of(app).set(TimeLimit(id, clock.plusSeconds(300), emptySet(), emptySet()))
        waitFor("Log 190 lb × 15")
        tap("Log 190 lb × 15")
        waitFor("New record")
        waitFor("Go on with")
        waitFor("min behind")
        // What decides about the next set is in sight, and the rest is a swipe away.
        listOf("New record", "Rest 2:0", "Go on with", "This set would be a record").forEach {
            compose.onNode(hasText(it, substring = true), useUnmergedTree = true).assertIsDisplayed()
        }
        picture("record-with-everything-$suffix")
        val screen = compose.onNode(isRoot()).fetchSemanticsNode().boundsInRoot
        val button = compose.onNode(hasText("Log 190 lb × 8") and hasClickAction()).assertIsDisplayed().fetchSemanticsNode()
        assertTrue("the button is cut off", button.boundsInRoot.bottom <= screen.bottom && button.boundsInRoot.height >= 48 * 3)
        // The sets above have to stay in sight, to correct one or to look at the next.
        val top = compose.onNode(hasText("Logged 190 lb × 15")).fetchSemanticsNode().boundsInRoot.top
        assertTrue("only ${top / 3} dp left for the sets", top / 3 >= room)
    }

    @Test
    @Config(qualifiers = "w427dp-h796dp-port-xxhdpi")
    fun everythingAtOnceLeavesRoomForTheSets() = everythingAtOnce("light", room = 200)

    @Test
    @Config(qualifiers = "w427dp-h796dp-port-xxhdpi")
    fun everythingAtOnceWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        everythingAtOnce("large-text", room = 100)
    }

    @Test
    fun theStampGoesWithTheNextSetAndWithUndo() {
        show(190 to 8, 190 to 8, 190 to 8, from = ::DoWorkout)
        waitFor("This set would be a record")
        tap("Log 190 lb × 8")
        waitFor("New record")
        tap("Undo")
        waitFor("This set would be a record")
        assertFalse(shows("New record"))
        tap("Log 190 lb × 8")
        waitFor("New record")
        tap("Log 190 lb × 8")
        waitFor("set 3")
        assertFalse(shows("New record"))
    }

    private fun proppedUp(suffix: String) {
        show(190 to 8, 195 to 8, from = ::PropUp)
        waitFor("This set would be a record")
        picture("record-propped-up-before-$suffix")
        tapAnywhere()
        waitFor("New record")
        waitFor("Resting".takeIf { "side" !in suffix } ?: "Next: 195")
        // What to beat now is the set from a minute ago.
        if ("side" !in suffix) assertTrue(shows("Your best: 190 lb × 8"))
        picture("record-propped-up-after-$suffix")
        assertEquals(2, buzzes)
        clock = clock.plusSeconds(600)
        waitFor("Tap anywhere when it's done")
        assertTrue(shows("Your best: 190 lb × 8"))
        picture("record-propped-up-next-$suffix")
        // Going back to the workout isn't another record.
        screen = DoWorkout(id)
        waitFor("New record")
        assertEquals(2, buzzes)
    }

    @Test
    @Config(qualifiers = "+night")
    fun proppedUpDark() = proppedUp("dark")

    @Test
    fun proppedUpWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        proppedUp("large-text")
    }

    @Test
    @Config(qualifiers = "w952dp-h427dp-land-night-xxhdpi")
    fun proppedUpOnItsSide() = proppedUp("on-its-side")

    @Test
    fun theLastSetGetsItsStampToo() {
        visibility.setShown(REST_TIMER_PART, false)
        show(190 to 8, from = ::PropUp)
        waitFor("This set would be a record")
        tapAnywhere()
        waitFor("New record")
        waitFor("All sets are done")
        picture("record-propped-up-done")
    }

    @Test
    fun turnedOffItSaysNothing() {
        visibility.setShown(RECORDS_LIVE_PART, false)
        show(190 to 8, 190 to 8, from = ::DoWorkout)
        waitFor("Log 190 lb × 8")
        assertFalse(shows("record"))
        tap("Log 190 lb × 8")
        waitFor("set 2")
        assertFalse(shows("New record"))
        assertEquals(0, buzzes)
    }

    @Test
    fun withoutEstimatesOnlyMoreWeightCounts() {
        visibility.setShown(ESTIMATED_MAX_PART, false)
        show(185 to 9, 190 to 5, from = ::DoWorkout)
        waitFor("Log 185 lb × 9")
        assertFalse(shows("would be a record"))
        tap("Log 185 lb × 9")
        waitFor("This set would be a record")
        assertFalse(shows("New record"))
        tap("Log 190 lb × 5")
        waitFor("Heaviest 190 lb, up 5 lb since ")
    }

    @Test
    fun theSoundIsOffUntilTurnedOn() {
        assertFalse(visibility.isShown(RECORD_SOUND_PART))
        assertTrue(visibility.isShown(RECORDS_LIVE_PART))
        val saved = FeatureVisibility.load(app)
        saved.setShown(RECORD_SOUND_PART, true)
        assertTrue(FeatureVisibility.load(app).isShown(RECORD_SOUND_PART))
        saved.setShown(RECORD_SOUND_PART, false)
        assertFalse(FeatureVisibility.load(app).isShown(RECORD_SOUND_PART))
    }

    @Test
    fun everyKindOfRecordReadsWell() {
        fun said(exercise: Exercise, before: WorkoutSet, now: WorkoutSet, unit: WeightUnit = WeightUnit.KG): String? = runBlocking {
            store.edit {
                all(WORKOUT).forEach { delete(WORKOUT, it.id) }
                add(WORKOUT, aWorkout(anExercise("x", exercise, before.copy(doneAt = AT.minusDays(9))), at = AT.minusDays(9), endedAt = AT.minusDays(9).plusHours(1)))
            }
            val workout: Workout = aWorkout(anExercise("x", exercise, now.copy(doneAt = AT)))
            val record: NewRecord? = store.read { workout.exercises[0].exerciseId.let { workout.recordsIn(it, toBeat("", workout, it)) } }.firstOrNull()
            record?.text(unit, AT.toLocalDate())
        }
        val set = aSet("x")
        val sameDay = aWorkout(anExercise("x", BENCH, set.copy(weightG = 60_000, reps = 5, doneAt = AT)))
        val earlier = sameDay.copy(at = AT.minusHours(3), exercises = listOf(anExercise("x", BENCH, set.copy(weightG = 50_000, reps = 5, doneAt = AT.minusHours(3)))))
        val name = sameDay.exercises[0].exerciseId
        assertTrue(sameDay.recordsIn(name, earlier.bestsIn(name)).first().text(WeightUnit.KG, AT.toLocalDate()).endsWith("since earlier today"))
        assertEquals("Estimated max 100.0 kg, up 2.5 kg since Mar 27", said(BENCH, set.copy(weightG = 97_500, reps = 1), set.copy(weightG = 100_000, reps = 1)))
        assertEquals("Heaviest 60 kg, up 2.5 kg since Mar 27", said(BENCH, set.copy(weightG = 57_500, reps = 15), set.copy(weightG = 60_000, reps = 15)))
        assertEquals("Most added +5 kg, was bodyweight on Mar 27", said(PULL_UP, set.copy(reps = 5), set.copy(weightG = 5_000, reps = 5)))
        assertEquals("Least help −15 kg, was −20 kg on Mar 27", said(PULL_UP, set.copy(weightG = -20_000, reps = 5), set.copy(weightG = -15_000, reps = 5)))
        assertEquals("Most reps 12, was 11 on Mar 27", said(PULL_UP, set.copy(reps = 11), set.copy(reps = 12)))
        assertEquals("Longest 1:15, was 1:00 on Mar 27", said(PLANK, set.copy(seconds = 60), set.copy(seconds = 75)))
        assertEquals("Farthest 5 km, was 4 km on Mar 27", said(RUN, set.copy(distanceCm = 400_000), set.copy(distanceCm = 500_000)))
        assertEquals("Heaviest 60 kg, just above the one from Mar 27", said(BENCH, set.copy(weightG = 59_999, reps = 15), set.copy(weightG = 60_000, reps = 15)))
        assertNull(said(BENCH, set.copy(weightG = 60_000, reps = 5), set.copy(weightG = 60_000, reps = 5)))
        assertNull(said(BENCH, set.copy(weightG = 60_000, reps = 5), set.copy(weightG = 60_000, reps = 0)))
    }

    @Test
    fun aRecordIsCelebratedOnceAndNotHoursLater() {
        val moments = Moments()
        assertTrue(moments.isNew("a", AT, AT.plusSeconds(2)))
        assertFalse(moments.isNew("a", AT, AT.plusSeconds(3)))
        assertTrue(moments.isNew("b", AT.plusMinutes(3), AT.plusMinutes(3)))
        assertFalse(moments.isNew("c", AT, AT.plusHours(2)))
    }

    @Test
    fun theClunkIsShortAndDoesNotDistort() {
        val sound = clunk()
        val loudest = sound.maxOf { abs(it.toInt()) }
        assertTrue("$loudest", loudest in 12_000..30_000)
        assertEquals(0, sound.first().toInt())
        assertTrue(sound.takeLast(1_000).all { abs(it.toInt()) < 100 })
    }
}
