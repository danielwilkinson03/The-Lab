package com.thelab.core.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime

/** What Claude suggests around the program: one workout, another program, settings of exercises and a phase. */
@RunWith(RobolectricTestRunner::class)
class TrainingProposalsTest {
    private val store = LabStore(app)
    private val now = OffsetDateTime.parse("2031-04-06T08:00:00+02:00")
    private val today = now.toLocalDate()

    /** The relay's tests check that it sends exactly this file. */
    private val fromRelay = fixture("proposals.json").jsonObject
    private val sent = fromRelay.getValue("proposals").jsonArray.map { it.jsonObject }.associateBy { it.text("id").removePrefix("made-up-proposal-") }

    @Before
    fun fill() {
        runBlocking { store.restoreBackup(madeUpData(withWorkouts = true)) }
    }

    private fun <T> read(block: Reader.() -> T): T = runBlocking { store.read(block) }

    private fun history() = read { everything() }.filter { it.kind != "proposal" }

    private fun receive(vararg proposals: JsonObject) =
        runBlocking { store.receiveProposals(Json.parseToJsonElement("""{"proposals":[${proposals.joinToString()}]}""").jsonObject, now) }

    /** One of the relay's, with some of its text changed. */
    private fun changed(which: String, id: String, vararg texts: Pair<String, String>): JsonObject {
        val text = texts.fold(sent.getValue(which).toString()) { text, (old, new) ->
            assertTrue("$old is in there", old in text)
            text.replace(old, new)
        }
        return JsonObject(Json.parseToJsonElement(text).jsonObject + ("id" to Json.parseToJsonElement("\"$id\"")))
    }

    private fun approve(id: String, at: OffsetDateTime = now) = runBlocking { store.approve(id, at) }

    private fun change(id: String, at: OffsetDateTime = now) = read { waitingProposals(at) }.single { it.id == id }.change

    private fun ProposedChange.isOutOfDate() = this is ProposedChange.OutOfDate

    @Test
    fun whatTheRelaySendsCanBeApproved() = runBlocking {
        val before = history()
        assertNull(store.receiveProposals(fromRelay, now))
        val waiting = read { waitingProposals(now) }
        assertEquals("the app can read every one", sent.values.map { it.text("reason") }.toSet(), waiting.map { it.reason }.toSet())
        assertFalse(waiting.any { it.change.isOutOfDate() })
        assertEquals("nothing changes before yes", before, history())
        // In the relay's order, so the targets come before the phase that brings its own. The new program is last,
        // because it is also followed, which would leave nothing to switch from.
        val inOrder = sent.values.map { it.text("id") }.sortedBy { it.endsWith("program") }
        inOrder.forEach { assertTrue(it, store.approve(it, now)) }
        val answers = store.receiveProposals(fromRelay, now)!!.getValue("answers").jsonArray.map { it.jsonObject.text("status") }
        assertEquals(List(sent.size) { "approved" }, answers)
        val program = read { activeProgram(today) }!!.data
        assertEquals("Two days", program.name)
        assertEquals(listOf(1, 1), program.routines.single().exercises.map { it.superset })
        val kept = history().map { it.copy(rev = 0) }
        assertTrue("everything from before is still there", kept.containsAll(before.filter { it.kind !in ESTIMATES }.filter { it.kind != EXERCISE_SETTINGS.name }.map { it.copy(rev = 0) }))
    }

    @Test
    fun aWorkoutForOneDayIsPlannedOnceAndLeavesTheProgramAlone() = runBlocking {
        val before = history()
        receive(sent.getValue("workout"))
        val id = "made-up-proposal-workout"
        val change = change(id) as ProposedChange.PlanWorkout
        assertNull(change.now)
        assertEquals("made-up-lower", change.insteadOf?.id)
        val (newId, made) = change.newExercises.entries.single()
        assertEquals("Suitcase squat", made.name)
        assertEquals(listOf("std-pull-up", newId), change.workout.exercises.map { it.exerciseId })

        assertEquals(1, List(5) { async { store.approve(id, now) } }.awaitAll().count { it })
        assertEquals(made, read { get(EXERCISE, newId) }!!.data)
        assertEquals(change.workout, read { get(PLANNED_WORKOUT, "proposal-$id") }!!.data)
        assertTrue(history().containsAll(before))
        assertEquals("the workout and its new exercise", before.size + 2, history().size)
        assertEquals("Hotel gym", read { earlierProposals(now, 20) }.single().name)
        // Everything the relay needs to find it again.
        assertEquals(listOf("made-up-once-trip", "proposal-$id"), read { oneTimeWorkouts(today) }.map { it.id }.sorted())
    }

    private fun start(planned: PlannedWorkout) = runBlocking {
        store.edit {
            add(WORKOUT, Workout(today, now, null, planned.name, planned.programId, planned.routineId, null, null, planned.exercises.takeLast(1).map {
                WorkoutExercise("made-up-doing", it.id, it.exerciseId, it.exercise, null, null, null, emptyList())
            }))
        }
    }

    @Test
    fun aWaitingWorkoutCanBeReplacedUntilItIsStarted() = runBlocking {
        val trip = read { get(PLANNED_WORKOUT, "made-up-once-trip") }!!
        val replaces = arrayOf("\"planned_workout_id\":null" to "\"planned_workout_id\":\"${trip.id}\"", "\"base_rev\":null" to "\"base_rev\":${trip.rev}")
        receive(changed("workout", "once-0001", *replaces), changed("workout", "once-0002", *replaces), changed("workout", "once-0003", "2031-04-08" to "2031-04-07"))
        assertEquals(trip.data, (change("once-0001") as ProposedChange.PlanWorkout).now)
        assertTrue(approve("once-0001"))
        assertEquals(1, read { oneTimeWorkouts(today) }.size)
        assertEquals("Hotel gym", read { get(PLANNED_WORKOUT, trip.id) }!!.data.name)
        assertFalse("it was replaced meanwhile", approve("once-0002"))

        val now = read { get(PLANNED_WORKOUT, trip.id) }!!
        receive(changed("workout", "once-0004", replaces[0], "\"base_rev\":null" to "\"base_rev\":${now.rev}"))
        assertFalse(change("once-0004").isOutOfDate())
        start(now.data)
        assertEquals(emptyList<Any>(), read { oneTimeWorkouts(today) })
        assertTrue("it was started", change("once-0004").isOutOfDate())
        assertFalse(approve("once-0004"))
        assertTrue("its day is over", change("once-0003", this@TrainingProposalsTest.now.plusDays(2)).isOutOfDate())
        assertFalse(change("once-0003", this@TrainingProposalsTest.now.plusDays(1)).isOutOfDate())
    }

    @Test
    fun aMovedWorkoutThatClaudeReplacesKeepsItsOldDayFree() = runBlocking {
        val trip = read { get(PLANNED_WORKOUT, "made-up-once-trip") }!!
        val moved = trip.data.copy(movedFrom = today, note = "Made-up note")
        store.edit { change(PLANNED_WORKOUT, trip.id, moved) }
        val rev = read { get(PLANNED_WORKOUT, trip.id) }!!.rev
        receive(changed("workout", "once-0001", "\"planned_workout_id\":null" to "\"planned_workout_id\":\"${trip.id}\"", "\"base_rev\":null" to "\"base_rev\":$rev"))
        assertTrue(approve("once-0001"))
        val now = read { get(PLANNED_WORKOUT, trip.id) }!!.data
        assertEquals(today to "Made-up note", now.movedFrom to now.note)
        assertEquals(2, now.exercises.size)
    }

    @Test
    fun aWorkoutWhoseRoutineIsGoneIsStillAWorkout() {
        receive(changed("workout", "once-0001", "\"made-up-lower\"" to "\"made-up-gone\""))
        val change = change("once-0001") as ProposedChange.PlanWorkout
        assertNull(change.insteadOf)
        assertNull(change.workout.programId)
        assertTrue(approve("once-0001"))
    }

    @Test
    fun aNewExerciseIsNeverMadeTwice() = runBlocking {
        receive(sent.getValue("workout"), changed("workout", "once-0002", "Suitcase squat" to "suitcase SQUAT"), changed("workout", "once-0003", "Suitcase squat" to "suitcase SQUAT", "\"weight_reps\"" to "\"time\""))
        assertTrue(approve("made-up-proposal-workout"))
        val own = read { all(EXERCISE) }
        val second = change("once-0002") as ProposedChange.PlanWorkout
        assertEquals("the owner's own is used", emptyMap<String, Exercise>(), second.newExercises)
        assertEquals("Suitcase squat", second.workout.exercises.last().exercise.name)
        assertTrue(approve("once-0002"))
        assertEquals(own, read { all(EXERCISE) })
        // Seconds can't go in the history of something that counts reps.
        assertEquals(1, (change("once-0003") as ProposedChange.PlanWorkout).newExercises.size)

        // One that is in a program twice is one exercise.
        val twice = """{"exercise_id":null,"exercise":{"name":"Wall walk","main_muscle":"abs","other_muscles":[],"equipment":"bodyweight","tracking":"bodyweight_reps"},"sets":[],"superset":null,"rest_s":null,"id":null,"progression":null}"""
        val routine = """{"id":null,"name":"Day","weekdays":[],"week":null,"exercises":[$twice,$twice]}"""
        val program = """{"program_id":null,"name":"Walls","order":"next_in_line","cycle_weeks":1,"week_now":null,"follow":false,"routines":[$routine,$routine]}"""
        receive(Json.parseToJsonElement("""{"id":"prog-0001","type":"program","change":$program,"reason":"Made-up","base_rev":null,"at":"2031-04-06T00:30:00+02:00"}""").jsonObject)
        val change = change("prog-0001") as ProposedChange.SetProgram
        assertEquals(listOf("Wall walk"), change.newExercises.values.map { it.name })
        assertEquals(1, change.program.routines.flatMap { it.exercises }.map { it.exerciseId }.distinct().size)
        assertTrue(approve("prog-0001"))
        assertEquals(own.size + 1, read { all(EXERCISE) }.size)
    }

    @Test
    fun switchingProgramsKeepsBothAndFitsOnce() = runBlocking {
        val before = history()
        receive(sent.getValue("follow"), changed("follow", "foll-0002", "\"made-up-program-fixed\"" to "null"), changed("follow", "foll-0003", "made-up-program-fixed" to "never-existed"))
        val change = change("made-up-proposal-follow") as ProposedChange.Follow
        assertEquals("made-up-program-fixed" to "made-up-program", change.program?.programId to change.following?.programId)
        assertNull((change("foll-0002") as ProposedChange.Follow).program)
        assertTrue(change("foll-0003").isOutOfDate())
        assertTrue(approve("made-up-proposal-follow"))
        assertEquals("made-up-program-fixed", read { activeProgram(today) }!!.data.programId)
        assertTrue(history().containsAll(before))
        assertEquals(before.size + 1, history().size)
        assertTrue("another one is followed now", change("foll-0002").isOutOfDate())
        assertFalse(approve("foll-0002"))
    }

    @Test
    fun aNewStrengthGoalCountsFromTheDayOfTheYes() = runBlocking {
        val same = "\"goal\":{\"weight_g\":163293,\"since\":\"2031-03-01\"}}},"
        receive(changed("settings", "sett-0001", same to same.replace("163293", "170000").replace("2031-03-01", "2031-04-06")))
        val threeDaysOn = now.plusDays(3)
        val goal = (change("sett-0001", threeDaysOn) as ProposedChange.SetExercises).exercises.first().new.goal!!
        assertEquals(170_000L to today.plusDays(3), goal.weightG to goal.since)
        // The one from the relay keeps its goal, so what was lifted since still counts.
        receive(sent.getValue("settings"))
        val kept = (change("made-up-proposal-settings", threeDaysOn) as ProposedChange.SetExercises).exercises.first()
        assertEquals(kept.now.goal, kept.new.goal)
        assertTrue(approve("sett-0001", threeDaysOn))
        assertEquals(goal, read { get(EXERCISE_SETTINGS, "std-barbell-squat") }!!.data.goal)
    }

    @Test
    fun settingsKeepTheOwnersNoteAndOnlyFitWhatTheyWereBasedOn() = runBlocking {
        val squat = "std-barbell-squat"
        val old = read { get(EXERCISE_SETTINGS, squat) }!!.data
        store.edit { set(EXERCISE_SETTINGS, squat, old.copy(note = "Belt from 140")) }
        receive(sent.getValue("settings"), changed("settings", "sett-0002"), changed("settings", "sett-0003", "\"max_g\":147418" to "\"max_g\":147418,\"note\":\"x\""))
        assertNull("Claude can't write a note", read { get(PROPOSAL, "sett-0003") })
        val (first, second) = (change("made-up-proposal-settings") as ProposedChange.SetExercises).exercises
        assertEquals("Belt from 140", first.now.note)
        assertEquals(ExerciseSettings(), second.now)
        assertTrue(approve("made-up-proposal-settings"))
        assertEquals(old.copy(note = "Belt from 140", maxG = 147_418), read { get(EXERCISE_SETTINGS, squat) }!!.data)
        assertEquals(90L, read { get(EXERCISE_SETTINGS, "std-pull-up") }!!.data.restS)
        assertTrue("they are different now", change("sett-0002").isOutOfDate())
        assertFalse(approve("sett-0002"))
    }

    @Test
    fun aPhaseStartsTodayWithItsTargets() = runBlocking {
        val before = history().filter { it.kind !in ESTIMATES }
        receive(sent.getValue("goal"), changed("goal", "goal-0002"))
        val change = change("made-up-proposal-goal") as ProposedChange.StartPhase
        assertNotNull(change.now)
        assertEquals(Goal(today, Goal.Phase.CUT, -454, 77_111), change.goal)
        assertTrue(approve("made-up-proposal-goal"))
        assertEquals(change.goal, read { inForce(GOAL, today) }!!.data)
        assertEquals(change.targets.targets, read { inForce(TARGETS, today) }!!.data)
        assertEquals("yesterday keeps its phase", change.now, read { inForce(GOAL, today.minusDays(1)) }!!.data)
        assertTrue(history().containsAll(before))
        assertTrue(change("goal-0002").isOutOfDate())
        assertFalse(approve("goal-0002"))
        assertEquals("Expired, not rejected", Proposal.Status.EXPIRED, store.reject("goal-0002", now).let { read { get(PROPOSAL, "goal-0002") }!!.data.status })
    }

    @Test
    fun whatIsMalformedIsLeftOnTheRelay() {
        receive(
            changed("workout", "once-0001", "2031-04-08" to "2031-02-30"),
            changed("workout", "once-0002", "\"program_id\":\"made-up-program\"" to "\"program_id\":null"),
            changed("workout", "once-0003", "\"planned_workout_id\":null" to "\"planned_workout_id\":\"made-up-once-trip\""),
            changed("workout", "once-0004", "\"rest_s\":60" to "\"rest_s\":60,\"note\":\"x\""),
            changed("workout", "once-0005", "Suitcase squat" to " "),
            changed("settings", "sett-0001", "std-pull-up" to "std-barbell-squat"),
            changed("settings", "sett-0002", "\"rest_s\":90" to "\"rest_s\":-1"),
            changed("goal", "goal-0001", "\"goal_weight_g\":77111" to "\"goal_weight_g\":0"),
            changed("goal", "goal-0002", "\"cut\"" to "\"starve\""),
            changed("follow", "foll-0001", "made-up-program-fixed" to "x y"),
        )
        assertEquals(emptyList<Any>(), read { all(PROPOSAL) }.map { it.id })
    }

    @Test
    fun aRestoreKeepsWaitingSuggestionsUsable() = runBlocking {
        receive(sent.getValue("follow"), sent.getValue("goal"))
        val backup = ByteArrayOutputStream()
        store.saveBackup(now, { backup }, { backup.toByteArray().inputStream() })
        app.deleteDatabase("the-lab.db")
        val other = LabStore(app)
        other.edit { add(WEIGH_IN, WeighIn(today, now, 80_000)) }
        other.restoreBackup(openBackup { backup.toByteArray().inputStream() })
        val waiting = other.read { waitingProposals(now) }
        assertEquals(2, waiting.size)
        assertFalse(waiting.any { it.change.isOutOfDate() })
    }
}
