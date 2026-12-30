package com.thelab.workouts.share

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.Background
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.Best
import com.thelab.core.data.LabStore
import com.thelab.core.data.NewRecord
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.SetType
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.bestsIn
import com.thelab.core.ui.LabHue
import com.thelab.core.ui.LabHued
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.SEND_TO_FRIENDS
import com.thelab.core.ui.SHARE_CARDS_PART
import com.thelab.core.ui.ShareCard
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.PastWorkout
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.session.AT
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.DOUBLE_TAP
import com.thelab.workouts.session.FinishWorkout
import com.thelab.workouts.session.PULL_UP
import com.thelab.workouts.session.RUN
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.anExercise
import com.thelab.workouts.session.now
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

/** What a made-up workout says to friends, and the ways to get there. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class ShareWorkoutTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val visibility = FeatureVisibility()
    private var screen by mutableStateOf<NavKey>(DoWorkout(""))

    @After
    fun stopTimer() = Background.stop(app)

    private fun lb(pounds: Int) = Math.round(pounds * 453.59237)
    private val ShareCard.words get() = listOfNotNull(title, big, unit).plus(extras.flatMap { extra -> extra.lines + extra.rows.map { "${it.first} ${it.second}" } }).joinToString("\n")

    private val bench = anExercise("bench", BENCH, aSet("b1", lb(190), 8, AT), aSet("b2", lb(185), 7, AT), aSet("b3", lb(190), 8))
    private val pullUp = anExercise("pull", PULL_UP, aSet("p1", lb(10), 6, AT))

    @Test
    fun aWorkoutAndItsRecordInWords() {
        val before = aWorkout(anExercise("bench", BENCH, aSet("old", lb(185), 8, AT)), at = AT.minusDays(21), endedAt = AT.minusDays(20))
        val workout = aWorkout(bench, pullUp, endedAt = AT.plusMinutes(52)).copy(note = "Private")
        val id = bench.exerciseId
        val record = NewRecord(workout.bestsIn(id).first(), before.bestsIn(id).first())
        assertEquals(Best.ESTIMATED_MAX, record.now.best)
        val (whole, one) = workout.toShare(mapOf(id to listOf(record)), WeightUnit.LB, AT.toLocalDate())
        assertEquals("Example\n3\nsets done\nNew record: Bench press\nBench press 190 lb × 8\nPull-up +10 lb × 6\nDone in 52 min", whole.card.words)
        assertEquals("Example\n3\nsets done\nNew record: Bench press\nBench press 2 sets\nPull-up 6 reps\nDone in 52 min", whole.withoutWeights!!.words)
        assertEquals("New record\n190 lb × 8\nBench press\nEstimated max 235.9 lb, up 6.2 lb since Mar 15", one.card.words)
        assertEquals("New record\n+2.7%\nBench press\nEstimated max, compared with Mar 15", one.withoutWeights!!.words)
    }

    /** As on the finish page, which knows that nobody trains on for five hours. */
    @Test
    fun aForgottenWorkoutEndsAtItsLastSet() {
        val started = now().minusHours(6)
        val forgotten = aWorkout(anExercise("bench", BENCH, aSet("b1", lb(190), 8, started.plusMinutes(50))), at = started)
        assertTrue(forgotten.toShare(emptyMap(), WeightUnit.LB, AT.toLocalDate()).single().card.words.endsWith("Done in 50 min"))
    }

    /** On a bodyweight exercise a percentage of what was added would say nothing. */
    @Test
    fun aRecordInAddedWeightNamesNoWeightWhenHidden() {
        val before = aWorkout(anExercise("pull", PULL_UP, aSet("old", lb(5), 6, AT)), at = AT.minusDays(21), endedAt = AT.minusDays(20))
        val workout = aWorkout(pullUp, endedAt = AT.plusMinutes(5))
        val id = pullUp.exerciseId
        val record = NewRecord(workout.bestsIn(id).first { it.best == Best.WEIGHT }, before.bestsIn(id).first { it.best == Best.WEIGHT })
        val subjects = workout.toShare(mapOf(id to listOf(record)), WeightUnit.LB, AT.toLocalDate())
        assertEquals("New record\nPull-up", subjects.last().withoutWeights!!.words)
        assertEquals("Example\n6 reps\nPull-up\nDone in 5 min", subjects.first().withoutWeights!!.words)
    }

    @Test
    fun aRunHasNoWeightToHide() {
        val run = anExercise("run", RUN, WorkoutSet("run-1", SetType.WORKING, null, AT, null, null, null, 1_800, 482_803))
        val subject = aWorkout(run, endedAt = AT).toShare(emptyMap(), WeightUnit.LB, AT.toLocalDate()).single()
        assertEquals("Example\n3 mi in 30:00\nExample run", subject.card.words)
        assertNull(subject.withoutWeights)
        assertEquals(emptyList<Any>(), aWorkout(anExercise("bench", BENCH, aSet("b", lb(100), 5))).toShare(emptyMap(), WeightUnit.LB, AT.toLocalDate()))
    }

    /** @param heavy a last set with fewer reps, which is a record in another way than the one before. */
    private fun show(heavy: Boolean = false, from: (String) -> NavKey) {
        val started = now().minusMinutes(5)
        val id = runBlocking {
            store.edit {
                set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.MONDAY))
                val then = now().minusDays(21)
                add(WORKOUT, aWorkout(anExercise("bench", BENCH, aSet("old", lb(185), 8, then)), at = then, endedAt = then.plusHours(1)))
                add(WORKOUT, aWorkout(anExercise("bench", BENCH, aSet("b1", lb(190), 8, started), if (heavy) aSet("b2", lb(205), 1, started.plusMinutes(1)) else aSet("b2", lb(190), 8)), anExercise("pull", PULL_UP, aSet("p1", 0, 6, started.minusMinutes(1))), at = started))
            }
        }
        screen = from(id)
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                this@ShareWorkoutTest.screen = screen
            }

            override fun back() = Unit
        }
        val entries = entryProvider<NavKey> { with(WorkoutsFeature) { screens(navigator) } }
        compose.setContent {
            LabTheme {
                CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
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

    @Test
    fun theStampLeadsToTheRecord() {
        show(from = ::DoWorkout)
        waitFor("New record")
        compose.onNode(isRoot()).saveScreenshot("share-from-stamp")
        compose.onNodeWithContentDescription(SEND_TO_FRIENDS).performClick()
        waitFor("up 6.2 lb")
        assertTrue(shows("190 lb × 8"))
        compose.onNode(isRoot()).saveScreenshot("share-a-record")
        compose.onNode(hasText("Whole workout") and hasClickAction()).performClick()
        waitFor("sets done")
        assertTrue(shows("New record: Bench press"))
        compose.onNode(isRoot()).saveScreenshot("share-a-workout")
    }

    @Test
    fun twoRecordsInOneExerciseAreToldApart() {
        show(heavy = true, from = ::DoWorkout)
        waitFor("New record")
        compose.onNodeWithContentDescription(SEND_TO_FRIENDS).performClick()
        waitFor("Heaviest 205 lb, up 20 lb")
        assertFalse(shows("235.9"))
        compose.onNode(isRoot()).saveScreenshot("share-two-records")
        compose.onNode(hasText("Bench press 190 lb × 8") and hasClickAction()).performClick()
        waitFor("Estimated max 235.9 lb")
    }

    @Test
    fun whatWasTypedOnTheFinishPageGoesAlong() {
        show(from = ::FinishWorkout)
        waitFor("New records")
        compose.onNode(hasText("Example") and hasSetTextAction()).performScrollTo().performTextReplacement("Leg day")
        compose.onNode(hasText("Note (optional)") and hasSetTextAction()).performScrollTo().performTextInput("Private")
        compose.onNode(hasText(SEND_TO_FRIENDS) and hasClickAction()).performScrollTo().performClick()
        waitFor("Leg day")
        assertFalse(shows("Private"))
        val id = (screen as ShareWorkout).workoutId
        assertEquals("Private", runBlocking { store.read { get(WORKOUT, id)!!.data.note } })
    }

    @Test
    fun theFinishPageLeadsToTheWorkout() {
        show(from = ::FinishWorkout)
        waitFor("New records")
        compose.onNode(isRoot()).saveScreenshot("share-from-finish")
        compose.onNode(hasText(SEND_TO_FRIENDS) and hasClickAction()).performScrollTo().performClick()
        waitFor("sets done")
    }

    @Test
    fun aPastWorkoutLeadsThere() {
        show(from = ::PastWorkout)
        waitFor("190 lb × 8")
        compose.onNode(isRoot()).saveScreenshot("share-from-past")
        compose.onNodeWithContentDescription(SEND_TO_FRIENDS).performClick()
        waitFor("sets done")
    }

    @Test
    fun hiddenInSettingsItIsNowhere() {
        visibility.setShown(SHARE_CARDS_PART, false)
        show(from = ::DoWorkout)
        val id = (screen as DoWorkout).workoutId
        for ((page, words) in listOf(DoWorkout(id) to "New record", FinishWorkout(id) to "New records", PastWorkout(id) to "190 lb × 8")) {
            screen = page
            waitFor(words)
            assertFalse(shows(SEND_TO_FRIENDS))
            assertTrue(compose.onAllNodesWithContentDescription(SEND_TO_FRIENDS).fetchSemanticsNodes().isEmpty())
        }
    }
}
