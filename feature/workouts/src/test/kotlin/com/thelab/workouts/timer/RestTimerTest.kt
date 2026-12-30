package com.thelab.workouts.timer

import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.thelab.core.Background
import com.thelab.core.FeatureVisibility
import com.thelab.core.Voice
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.Record
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.doneSets
import com.thelab.core.ui.LabTheme
import com.thelab.core.ui.rememberSaved
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.DoWorkout
import com.thelab.workouts.WorkoutsFeature
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The timer on real saved data with made-up workouts: its length, the notification, the alarm and the countdown in the app. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class RestTimerTest {
    @get:Rule
    val compose = createComposeRule()

    private val app: Application = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val timer = RestTimer.of(app)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val start = OffsetDateTime.now().withNano(0)

    private fun at(seconds: Long): Instant = start.plusSeconds(seconds).toInstant()

    private val bench = Exercise("Made-up press", Muscle.CHEST, listOf(Muscle.TRICEPS), Equipment.BARBELL, Tracking.WEIGHT_REPS)

    private fun set(id: String, done: Long? = null, type: SetType = SetType.WORKING, reps: Long? = 8) =
        WorkoutSet("set-$id-0000", type, null, done?.let(start::plusSeconds), 80_000, reps, null, null, null)

    private fun exercise(id: String, vararg sets: WorkoutSet, rest: Long? = null, superset: Int? = null) =
        WorkoutExercise("exercise-$id", null, "made-up-$id", bench.copy(name = "Made-up press $id"), superset, rest, null, sets.toList())

    private fun workout(vararg exercises: WorkoutExercise) =
        Workout(start.toLocalDate(), start.minusMinutes(9), null, "Made-up push", null, null, null, null, exercises.toList())

    private fun save(workout: Workout) = runBlocking { store.edit { add(WORKOUT, workout) } }

    private fun rest(vararg exercises: WorkoutExercise) = runBlocking { store.read { rest("workout-1", workout(*exercises), null) } }

    /** In seconds. Zero when the next set follows right away. */
    private fun length(vararg exercises: WorkoutExercise) = rest(*exercises)!!.run { (endsAt ?: startedAt).epochSecond - startedAt.epochSecond }

    private fun update(seconds: Long) = runBlocking { timer.update(at(seconds)) }

    private fun shown(): Notification? = notifications.activeNotifications.let {
        assertTrue("only one at a time", it.size <= 1)
        it.firstOrNull()?.notification
    }

    private val Notification.title get() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private val Notification.text get() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    private val Notification.buttons get() = actions.orEmpty().map { it.title.toString() }

    private fun Notification.press(button: String, seconds: Long) =
        send(shadowOf(actions.single { it.title == button }.actionIntent).savedIntent, seconds)

    /** Not on this thread, because logging a set needs it. */
    private fun send(intent: Intent, seconds: Long) {
        val handled = CoroutineScope(Dispatchers.Default).async { RestReceiver().handle(app, intent, at(seconds)) }
        compose.waitUntil(10_000) {
            shadowOf(app.mainLooper).idle()
            handled.isCompleted
        }
        runBlocking { handled.await() }
    }

    private fun alarm() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.singleOrNull()

    private fun soundAlarm(seconds: Long) = send(shadowOf(alarm()!!.operation).savedIntent, seconds)

    /** A timer that goes on after its test would fail the next one, because its app is gone by then. */
    @After
    fun stopTimer() = Background.stop(app)

    @Test
    fun theProgramThenTheExerciseThenTheAppDecidesHowLong() {
        assertEquals(USUAL_REST_S, length(exercise("a", set("1", 0), set("2"))))
        runBlocking { store.edit { set(EXERCISE_SETTINGS, "made-up-a", ExerciseSettings(restS = 200)) } }
        assertEquals(200, length(exercise("a", set("1", 0), set("2"))))
        assertEquals(45, length(exercise("a", set("1", 0), set("2"), rest = 45)))
        assertEquals(0, length(exercise("a", set("1", 0), set("2"), rest = 0)))
        // The rest belongs to the exercise that was just done, not to the next one.
        assertEquals(45, length(exercise("b", set("1", 0), rest = 45), exercise("a", set("2"))))
    }

    @Test
    fun aRestFitsTheKindOfSet() {
        assertEquals(60, length(exercise("a", set("1", 0, SetType.WARM_UP), set("2"), rest = 180)))
        assertEquals(0, length(exercise("a", set("1", 0), set("2", type = SetType.DROP), rest = 180)))
        assertEquals(15, length(exercise("a", set("1", 0), set("2", type = SetType.REST_PAUSE), rest = 180)))
    }

    @Test
    fun aSupersetRestsOnlyAfterEachRound() {
        val afterFirst = arrayOf(exercise("a", set("1", 0), set("2"), superset = 1), exercise("b", set("3"), set("4"), superset = 1))
        assertEquals(0, length(*afterFirst))
        val afterRound = arrayOf(exercise("a", set("1", 0), set("2"), superset = 1), exercise("b", set("3", 30), set("4"), superset = 1))
        assertEquals(USUAL_REST_S, length(*afterRound))
        assertEquals("exercise-a", rest(*afterRound)!!.next.id)
    }

    @Test
    fun nothingToTimeBeforeTheFirstSetAndAfterTheLast() {
        assertNull(rest(exercise("a", set("1"))))
        assertNull(rest(exercise("a", set("1", 0))))
    }

    @Test
    fun countsDownAndSoundsOnceWhenTheRestIsOver() {
        save(workout(exercise("a", set("1", 0), set("2"), set("3"))))
        update(1)
        val countdown = shown()!!
        assertEquals("Next: Made-up press a", countdown.title)
        assertTrue(countdown.text, countdown.text.startsWith("Set 2 · "))
        assertEquals(QUIET, countdown.channelId)
        assertEquals(at(USUAL_REST_S).toEpochMilli(), countdown.`when`)
        assertTrue(countdown.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        // Android's own rules for a Live Update, which stays on top of the lock screen.
        assertTrue(countdown.hasPromotableCharacteristics())
        assertTrue(countdown.extras.getBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING))
        // Android counts by itself and wakes up for the alarm, so nothing has to run in between.
        assertEquals(at(USUAL_REST_S).toEpochMilli(), alarm()!!.triggerAtMs)
        assertEquals(AlarmManager.RTC_WAKEUP, alarm()!!.type)
        assertTrue(alarm()!!.isAllowWhileIdle)

        soundAlarm(USUAL_REST_S)
        assertEquals("Rest over: Made-up press a", shown()!!.title)
        assertEquals(LOUD, shown()!!.channelId)
        assertEquals(0, shown()!!.flags and Notification.FLAG_ONLY_ALERT_ONCE)
        // Any later save must not make a second sound, nor cut off this one, which a change to the quiet channel does.
        update(USUAL_REST_S + 5)
        assertEquals("Rest over: Made-up press a", shown()!!.title)
        assertEquals(LOUD, shown()!!.channelId)
        assertEquals(Notification.FLAG_ONLY_ALERT_ONCE, shown()!!.flags and Notification.FLAG_ONLY_ALERT_ONCE)
        Voice.choose(app, Voice.HYPE)
        update(USUAL_REST_S + 6)
        assertEquals("GO TIME: Made-up press a", shown()!!.title)
        // Once swiped away, it stays away.
        notifications.cancelAll()
        update(USUAL_REST_S + 6)
        assertNull(shown())
    }

    @Test
    fun aWholeExerciseCanBeDoneFromTheLockScreen() {
        val id = save(workout(exercise("a", set("1", 0), set("2"), set("3"))))
        update(1)
        assertEquals(listOf("+30 s", "Skip rest"), shown()!!.buttons)
        soundAlarm(USUAL_REST_S)
        val ready = shown()!!
        assertEquals(listOf("Log set"), ready.buttons)
        ready.press("Log set", 2)
        fun done() = runBlocking { store.read { get(WORKOUT, id)!!.data.doneSets.size } }
        assertEquals(2, done())
        assertTrue(shown()!!.text.startsWith("Set 3"))
        // A second tap on the old button is for a rest that is gone.
        ready.press("Log set", 3)
        assertEquals(2, done())
    }

    @Test
    fun aSetWithoutNumbersCannotBeTickedFromTheLockScreen() {
        save(workout(exercise("a", set("1", 0), set("2", reps = null))))
        update(1)
        soundAlarm(USUAL_REST_S)
        assertEquals(emptyList<String>(), shown()!!.buttons)
    }

    @Test
    fun timeCanBeAddedAndTheRestSkipped() {
        save(workout(exercise("a", set("1", 0), set("2"))))
        update(1)
        val first = alarm()!!
        shown()!!.press("+30 s", 10)
        assertEquals(at(USUAL_REST_S + 30).toEpochMilli(), alarm()!!.triggerAtMs)
        // An alarm that was already on its way is too early now.
        send(shadowOf(first.operation).savedIntent, USUAL_REST_S)
        assertEquals(QUIET, shown()!!.channelId)
        assertEquals(at(USUAL_REST_S + 30).toEpochMilli(), shown()!!.`when`)
        shown()!!.press("Skip rest", 20)
        assertNull(alarm())
        assertEquals(QUIET, shown()!!.channelId)
        assertEquals(listOf("Log set"), shown()!!.buttons)
    }

    @Test
    fun endingTheWorkoutOrHidingTheTimerStopsIt() {
        val id = save(workout(exercise("a", set("1", 0), set("2"))))
        update(1)
        FeatureVisibility.load(app).setShown(REST_TIMER_PART.id, false)
        update(2)
        assertNull(shown())
        assertNull(alarm())
        FeatureVisibility.load(app).setShown(REST_TIMER_PART.id, true)
        update(3)
        assertFalse(shown() == null)
        runBlocking { store.edit { change(WORKOUT, id, get(WORKOUT, id)!!.data.copy(endedAt = start.plusSeconds(4))) } }
        update(5)
        assertNull(shown())
        assertNull(alarm())
    }

    /** What a locked phone shows when the owner hides private content there. */
    @Test
    fun theHiddenVersionNamesNoExercise() {
        save(workout(exercise("a", set("1", 0), set("2"))))
        update(1)
        assertEquals(Notification.VISIBILITY_PRIVATE, shown()!!.visibility)
        val hidden = shown()!!.publicVersion
        assertEquals("Rest", hidden.title)
        assertNull(hidden.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(shown()!!.`when`, hidden.`when`)
    }

    @Test
    fun aSetTickedAnywhereStartsTheTimer() {
        timer.keepUpToDate()
        save(workout(exercise("a", set("1", 0), set("2"))))
        compose.waitUntil(10_000) { shown() != null }
    }

    private var now = 48L

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalRestClock provides { at(now) }) {
            LabTheme { Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.padding(16.dp)) { content() } }
        }
    }

    @Composable
    private fun Line(id: String) {
        val workout: Record<Workout>? = rememberSaved(id) { get(WORKOUT, id)!! }.value
        if (workout != null) RestLine(workout)
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun line(name: String) {
        shadowOf(notifications).setNotificationsEnabled(false)
        val id = save(workout(exercise("a", set("1", 0), set("2"))))
        show { Line(id) }
        waitFor("Rest 1:12")
        waitFor("lock screen")
        compose.onNode(isRoot()).saveScreenshot(name)
    }

    @Test
    fun light() = line("rest-line-light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = line("rest-line-dark")

    @Test
    fun theCountdownInTheWorkoutFollowsEveryTap() {
        val id = save(workout(exercise("a", set("1", 0), set("2"))))
        show { Line(id) }
        waitFor("Rest 1:12")
        assertEquals(DoWorkout("workout-1"), WorkoutsFeature.screenAt(WORKOUT_LINK + "workout-1"))
        compose.onNodeWithText("+30 s").performClick()
        waitFor("Rest 1:42")
        compose.onNodeWithText("Skip").performClick()
        waitFor("No rest")
        waitFor("Last set 0:48 ago")
        compose.onNodeWithText("No rest").performClick()
        waitFor("Used for this exercise from now on.")
        compose.onNode(isDialog()).saveScreenshot("rest-length")
        compose.onNodeWithText("3:00").performClick()
        waitFor("Rest 2:12")
        assertEquals(180L, runBlocking { store.read { get(EXERCISE_SETTINGS, "made-up-a")!!.data.restS } })
        now = 185
        waitFor("Rest over")
    }

    @Test
    fun aRestFromTheProgramChangesOnlyInThisWorkout() {
        val id = save(workout(exercise("a", set("1", 0), set("2"), rest = 90)))
        show { Line(id) }
        waitFor("Rest 0:42")
        compose.onNodeWithText("Rest 0:42").performClick()
        waitFor("only for this workout")
        compose.onNodeWithText("2:00").performClick()
        waitFor("Rest 1:12")
        runBlocking {
            store.read {
                assertEquals(120L, get(WORKOUT, id)!!.data.exercises.single().restS)
                assertNull(get(EXERCISE_SETTINGS, "made-up-a"))
            }
        }
    }
}
