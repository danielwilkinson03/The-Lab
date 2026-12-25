package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class LiftGoalsTest {
    private val today = day("2031-04-05")
    private val press = Exercise("Example press", Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    private val goal = LiftGoal(120_000, today.minusDays(30))
    private var ids = 0

    /** One rep, so that the estimated max is the weight itself. */
    private fun session(daysAgo: Long, kg: Double, reps: Long = 1): LiftSession {
        val on = today.minusDays(daysAgo)
        val set = WorkoutSet("made-up-${ids++}", SetType.WORKING, null, AT, (kg * 1000).toLong(), reps, null, null, null)
        val exercise = WorkoutExercise("made-up-${ids++}", null, "example-press", press, null, null, null, listOf(set))
        val workout = Workout(on, AT, AT, "Example", null, null, null, null, listOf(exercise))
        return LiftSession("made-up-${ids++}", workout, listOf(exercise to set))
    }

    /** Newest first, like the app reads them. */
    private fun outlook(vararg sessions: Pair<Int, Double>, goal: LiftGoal = this.goal) =
        sessions.sortedBy { it.first }.map { (daysAgo, kg) -> session(daysAgo.toLong(), kg) }.progress(goal, today).outlook

    private fun weekly(vararg kg: Double, daysAgo: Int = 0) = kg.reversed().mapIndexed { week, weight -> week * 7 + daysAgo to weight }.toTypedArray()

    private fun daysUntil(outlook: Outlook) = (outlook as Outlook.Expected).day.toEpochDay() - today.toEpochDay()

    @Test
    fun aSteadyPaceGivesItsDate() {
        val outlook = outlook(*weekly(104.0, 106.0, 108.0, 110.0))
        assertEquals("10 kg to go at 2 kg a week", Outlook.Expected(today.plusDays(35), today, 110_000.0), (outlook as Outlook.Expected).copy(paceG = Math.round(outlook.paceG).toDouble()))
        assertEquals("days since the last workout count too", 32L, daysUntil(outlook(*weekly(104.0, 106.0, 108.0, 110.0, daysAgo = 3))))
    }

    @Test
    fun lighterDaysInAWeekDontMatter() {
        val heavy = weekly(104.0, 106.0, 108.0, 110.0, daysAgo = 2)
        val light = weekly(80.0, 80.0, 80.0, 80.0)
        assertEquals(daysUntil(outlook(*heavy)), daysUntil(outlook(*heavy, *light)))
    }

    @Test
    fun aLighterWeekDoesntSlowThePace() {
        fun ahead(kgLastWeek: Double, lighter: List<LighterWeek>) =
            daysUntil(weekly(102.0, 104.0, 106.0, kgLastWeek, 110.0).map { (daysAgo, kg) -> session(daysAgo.toLong(), kg) }.progress(goal, today, lighter).outlook)
        val lighter = LighterWeek(today.minusDays(10), today.minusDays(4))
        assertEquals("as if it was a week like the others", ahead(108.0, emptyList()), ahead(90.0, listOf(lighter)))
        assertEquals("nothing but a lighter week", Outlook.TooEarly(1), listOf(session(7, 90.0)).progress(goal, today, listOf(lighter)).outlook)
    }

    @Test
    fun aDayMadeEasierDoesntSlowThePace() {
        fun ahead(kgLastWeek: Double, easier: Boolean) = daysUntil(
            weekly(102.0, 104.0, 106.0, kgLastWeek, 110.0).map { (daysAgo, kg) ->
                session(daysAgo.toLong(), kg).let { if (daysAgo == 7) it.copy(workout = it.workout.copy(easier = easier)) else it }
            }.progress(goal, today).outlook,
        )
        assertEquals("as if it was a week like the others", ahead(108.0, easier = false), ahead(90.0, easier = true))
    }

    @Test
    fun itSaysSoWhenThereIsNoForecast() {
        assertEquals(Outlook.TooEarly(0), outlook())
        assertEquals(Outlook.TooEarly(3), outlook(*weekly(106.0, 108.0, 110.0)))
        assertEquals("many workouts in two weeks are still two weeks", Outlook.TooEarly(2), outlook(0 to 110.0, 2 to 109.0, 4 to 108.0, 6 to 107.0, 8 to 106.0, 10 to 105.0))
        assertEquals(Outlook.NotRising(4), outlook(*weekly(110.0, 109.0, 108.0, 107.0)))
        assertEquals(Outlook.NotRising(5), outlook(*weekly(110.0, 110.0, 110.0, 110.0, 110.0)))
        assertEquals(Outlook.Uneven, outlook(*weekly(100.0, 110.0, 99.0, 108.0, 101.0, 107.0)))
        assertEquals("a tenth of a kilo a week", Outlook.OverAYear, outlook(*weekly(104.7, 104.8, 104.9, 105.0)))
        assertEquals(Outlook.Away(today.minusDays(28)), outlook(*weekly(104.0, 106.0, 108.0, 110.0, daysAgo = 28)))
        assertEquals("27 days ago is still recent", 32L - 24, daysUntil(outlook(*weekly(104.0, 106.0, 108.0, 110.0, daysAgo = 27))))
    }

    @Test
    fun theFarthestDateIsAYearAway() {
        // 15 kg to go.
        assertEquals(350L, daysUntil(outlook(*weekly(104.1, 104.4, 104.7, 105.0))))
        assertEquals(Outlook.OverAYear, outlook(*weekly(104.16, 104.44, 104.72, 105.0)))
    }

    @Test
    fun thePaceStartsOverAfterABreak() {
        assertEquals("4 weeks off", Outlook.TooEarly(2), outlook(0 to 100.0, 7 to 95.0, 36 to 110.0, 43 to 109.0, 50 to 108.0))
        assertEquals("not quite", Outlook.Uneven, outlook(0 to 112.0, 7 to 100.0, 35 to 110.0, 42 to 99.0, 49 to 105.0))
    }

    @Test
    fun onlyTheLastTwelveWeeksCount() {
        val lately = weekly(*DoubleArray(12) { 99.0 + it })
        assertEquals(daysUntil(outlook(*lately)), daysUntil(outlook(*lately, 84 to 150.0, 91 to 150.0, goal = goal)))
    }

    @Test
    fun aGoalIsReachedByLiftingIt() {
        assertEquals(Outlook.WithinReach, listOf(session(0, 100.0, 8)).progress(goal, today).outlook)
        val sessions = listOf(session(1, 125.0), session(5, 120.0, 2), session(40, 130.0))
        val lifted = sessions.progress(goal, today).outlook as Outlook.Lifted
        assertEquals("the first time since it was set", today.minusDays(5), lifted.set.day)
        assertEquals("a goal can be to get back to a weight", Outlook.Away(today.minusDays(40)), sessions.drop(2).progress(goal, today).outlook)
        assertEquals("the day it was set counts", today, (listOf(session(0, 120.0)).progress(goal.copy(since = today), today).outlook as Outlook.Lifted).set.day)
        assertEquals("a failed lift doesn't", Outlook.TooEarly(0), listOf(session(0, 120.0, 0)).progress(goal, today).outlook)
        assertEquals("one more than 12 reps has no estimate, but was lifted", Outlook.Lifted::class, listOf(session(0, 120.0, 15)).progress(goal, today).outlook::class)
    }

    @Test
    fun whatShowsAsNowIsARealSetOfTheLastFourWeeks() {
        val sessions = listOf(session(2, 100.0), session(20, 105.0), session(28, 110.0))
        assertEquals(105_000L, sessions.progress(goal, today).recent!!.value)
        assertNull(sessions.drop(2).progress(goal, today).recent)
        assertEquals("a workout dated ahead waits", 105_000L, (listOf(session(-1, 118.0)) + sessions).progress(goal, today).recent!!.value)
    }

    @Test
    fun aGoalIsSavedWithTheOtherSettings() = runBlocking {
        val store = LabStore(app)
        store.edit {
            set(EXERCISE_SETTINGS, "example-press", ExerciseSettings(note = "Made-up note", goal = goal))
            set(EXERCISE_SETTINGS, "example-row", ExerciseSettings(restS = 90))
        }
        assertEquals(mapOf("example-press" to goal), store.read { liftGoals() })
        for (weight in listOf(0L, -1L, 1_000_001L)) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { store.edit { set(EXERCISE_SETTINGS, "example-press", ExerciseSettings(goal = goal.copy(weightG = weight))) } } }
        }
    }
}
