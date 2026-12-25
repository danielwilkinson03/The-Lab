package com.thelab.workouts.adjust

import com.thelab.core.data.AutoMode
import com.thelab.core.data.EASE_BACK
import com.thelab.core.data.EaseBack
import com.thelab.core.data.Editor
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.ExtraSets
import com.thelab.core.data.LIGHTER_WEEK
import com.thelab.core.data.LabStore
import com.thelab.core.data.LifePause
import com.thelab.core.data.LighterWeek
import com.thelab.core.data.Muscle
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.SetGoal
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.endLifePause
import com.thelab.core.data.liftTrends
import com.thelab.core.data.programs
import com.thelab.core.data.saveProgram
import com.thelab.core.data.saveSetGoals
import com.thelab.core.data.setGoals
import com.thelab.core.data.setMode
import com.thelab.core.data.startLifePause
import com.thelab.core.data.undoAutomatic
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.ROW
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.anExercise
import com.thelab.workouts.session.followProgram
import com.thelab.workouts.session.newWorkout
import com.thelab.workouts.session.planned
import com.thelab.workouts.session.programChanges
import com.thelab.workouts.setgoals.canChangeSets
import com.thelab.workouts.setgoals.shareOf
import com.thelab.workouts.setgoals.withMoreSets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class AdjustSetsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val library = ExerciseLibrary.of(app)
    private val monday = LocalDate.parse("2031-04-07")
    private val squat = Exercise("Squat", Muscle.QUADS, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    private val curl = Exercise("Curl", Muscle.BICEPS, emptyList(), Equipment.DUMBBELL, Tracking.WEIGHT_REPS)
    private val chest = SetGoal(listOf(Muscle.CHEST), 5)
    private val quads = SetGoal(listOf(Muscle.QUADS), 5)

    private fun <T> read(block: Reader.() -> T): T = runBlocking { store.read(block) }
    private fun <T> edit(block: Editor.() -> T): T = runBlocking { store.edit(block) }
    private fun LocalDate.evening(): OffsetDateTime = atTime(18, 0).atOffset(ZoneOffset.UTC)

    private fun routine(vararg exercises: PlannedExercise, days: List<DayOfWeek> = emptyList()) = Routine("routine-full", "Full body", exercises.toList(), days)
    private val fullBody = routine(planned("bench", BENCH, List(5) { EIGHT_TO_TWELVE }), planned("squat", squat, List(5) { EIGHT_TO_TWELVE }))

    /** A lift over the last weeks: the reps of every set in each week, oldest first. */
    private class Lift(val id: String, val exercise: Exercise, val reps: List<Long>, val sets: Int = 5, val rir: Long? = null)

    private fun train(vararg lifts: Lift, routine: Routine = fullBody, lastDay: LocalDate = monday.minusDays(1), goals: List<SetGoal> = listOf(chest, quads)) = edit {
        followProgram(monday.minusDays(80), routine)
        saveSetGoals(goals, null, monday.minusDays(80))
        lifts.first().reps.indices.forEach { week ->
            val at = lastDay.minusWeeks(lifts.first().reps.size - 1L - week).evening()
            add(WORKOUT, aWorkout(*lifts.map { lift ->
                anExercise(lift.id, lift.exercise, *Array(lift.sets) { aSet("${lift.id}$it", 80_000, lift.reps[week], at, plan = EIGHT_TO_TWELVE).copy(rirTenths = lift.rir) }, planId = "plan-${lift.id}-00")
            }.toTypedArray(), at = at, endedAt = at.plusHours(1), routineId = routine.id))
        }
    }

    private val rising = listOf(8L, 9, 10)
    private val falling = listOf(11L, 10, 9)
    private val steady = listOf(9L, 9, 9)

    private fun check(day: LocalDate = monday) = read { checkSets(day, library) }!!
    private fun changes(day: LocalDate = monday) = check(day).also { assertNull(it.blocked) }.goals.map { it.change }
    private fun adjust(day: LocalDate = monday, byItself: Boolean = false) = edit { adjustSets(library, day.evening(), byItself) }
    private fun start(day: LocalDate, routine: Routine = fullBody): Workout = read { newWorkout("program-1", routine, day.evening(), library) }
    private fun Workout.counts() = exercises.map { exercise -> exercise.sets.count { it.type == SetType.WORKING } }

    @Test
    fun aRisingMuscleGetsASetAndAStuckOneLosesOne() {
        train(Lift("bench", BENCH, rising), Lift("squat", squat, falling))
        val (up, down) = check().goals
        assertEquals(listOf(5, 6, 6), listOf(up.before, up.after, up.goalAfter))
        assertEquals("Bench press is going up.", up.why)
        assertEquals("Bench press in Full body", up.where)
        assertEquals(listOf(5, 4, 4), listOf(down.before, down.after, down.goalAfter))
        assertTrue(down.why, down.why.startsWith("Squat is stuck: down over 3 workouts."))
        assertEquals("the same all week", check(), check(monday.plusDays(6)))
        assertEquals("nothing was saved yet", listOf(5, 5), start(monday).counts())

        assertTrue(adjust())
        val program = read { programs(monday) }.single().data
        assertEquals("the program stays as it was", listOf(5, 5), program.routines.single().exercises.map { it.sets.size })
        val workout = start(monday)
        assertEquals(listOf(6, 4), workout.counts())
        assertEquals("the new set is like the others", EIGHT_TO_TWELVE, workout.exercises.first().sets.last().plan)
        assertEquals("it isn't offered as a change of the program", emptyList<String>(), read { programChanges(workout, monday, emptyMap()) }.map { it.text })
        assertEquals(listOf(6, 4), read { setGoals(monday) }!!.goals.map { it.sets })
        assertEquals("last week keeps its goals", listOf(5, 5), read { setGoals(monday.minusDays(1)) }!!.goals.map { it.sets })
        val change = read { automaticChanges(monday, 5) }.single()
        assertEquals("Chest from 5 to 6 sets a week, Quads from 5 to 4 sets a week", change.data.title)
        assertFalse("once a week", adjust(monday.plusDays(3)))
        assertEquals("and then it waits", listOf(0, 0), changes(monday.plusDays(7)).also { assertEquals(2, it.size) })
    }

    @Test
    fun undoBringsBackTheSetsAndIsNotAskedAgainForTwoWeeks() {
        train(Lift("bench", BENCH, rising), Lift("squat", squat, rising))
        assertTrue(adjust())
        assertTrue(edit { undoAutomatic(automaticChanges(monday, 1).single().id, monday.evening()) })
        assertEquals(listOf(5, 5), start(monday).counts())
        assertEquals(listOf(5, 5), read { setGoals(monday) }!!.goals.map { it.sets })
        assertFalse(adjust(monday.plusDays(1)))
        assertTrue(check(monday.plusDays(1)).goals.all { it.why.startsWith("It changed less than 2 weeks ago") })
    }

    @Test
    fun itFollowsTheOwnersChoice() {
        train(Lift("bench", BENCH, rising), Lift("squat", squat, steady))
        assertFalse("it starts on Ask me first", adjust(byItself = true))
        edit { setMode(ADJUST_SETS, AutoMode.DO_IT) }
        assertTrue(adjust(byItself = true))
        assertEquals(listOf(6, 5), start(monday).counts())
        assertTrue(read { automaticChanges(monday, 1) }.single().data.byItself)
    }

    @Test
    fun hardSetsHoldBackMoreAndEasySetsHoldBackFewer() {
        // The plan asks for 2 in reserve.
        train(Lift("bench", BENCH, rising, rir = 5), Lift("squat", squat, falling, rir = 40))
        assertEquals(listOf(0, 0), changes())
        assertTrue(check().goals[0].why, "very hard" in check().goals[0].why)
        assertTrue(check().goals[1].why, "were easy, with about 4 reps left" in check().goals[1].why)
    }

    @Test
    fun repsInReserveAsPlannedAreNamedInTheReason() {
        train(Lift("bench", BENCH, rising, rir = 20), Lift("squat", squat, falling, rir = 10))
        assertEquals(listOf(1, -1), changes())
        assertEquals("Bench press is going up, with about 2 reps left.", check().goals[0].why)
    }

    @Test
    fun anEasierDayIsNoSetback() {
        train(Lift("bench", BENCH, listOf(8L, 9, 10, 4)), Lift("squat", squat, steady + 10L))
        assertFalse("a drop", read { liftTrends(monday) }.single { it.exercise == BENCH }.goesUp)
        edit { all(WORKOUT).last().let { change(WORKOUT, it.id, it.data.copy(easier = true)) } }
        assertTrue("it goes by the days before", read { liftTrends(monday) }.single { it.exercise == BENCH }.goesUp)
    }

    @Test
    fun missedRepsAreHardSets() {
        train(Lift("bench", BENCH, listOf(4L, 5, 6)), Lift("squat", squat, steady))
        assertEquals(listOf(0, 0), changes())
        assertTrue("very hard" in check().goals[0].why)
        assertEquals("About the same as before, so nothing points to a change.", check().goals[1].why)
    }

    @Test
    fun aWeekThatWasNotDoneSaysTooLittle() {
        train(Lift("bench", BENCH, rising, sets = 4), Lift("squat", squat, rising))
        assertEquals(listOf(0, 1), changes())
        assertEquals("You did 4 of 5 sets last week, so it says too little.", check().goals[0].why)
        assertEquals("no workout in the week before", "You did 0 of 1 workouts last week, so it says too little.", check(monday.plusDays(7)).goals[0].why)
    }

    @Test
    fun nothingChangesOnTheWayBackAfterTimeOff() {
        train(Lift("bench", BENCH, rising), Lift("squat", squat, rising))
        edit { add(EASE_BACK, EaseBack(monday.minusDays(5), monday.plusDays(8), monday.minusDays(30), 2)) }
        assertEquals("Nothing changes while you ease back in after time off.", check().blocked)
        assertFalse(adjust())
    }

    @Test
    fun nothingChangesAroundDaysOnHold() {
        train(Lift("bench", BENCH, rising), Lift("squat", squat, rising))
        edit { startLifePause(LifePause.Reason.TRAVELING, monday.minusDays(3)) }
        assertEquals("Nothing changes around days on hold.", check().blocked)
        edit { endLifePause(monday) }
        assertEquals("last week had them", "Nothing changes around days on hold.", check().blocked)
        assertFalse(adjust())
        assertNull("two weeks later they are too long ago", check(monday.plusDays(7)).blocked)
    }

    @Test
    fun nothingChangesAroundALighterWeekOrInAProgramWithItsOwnWeeks() {
        train(Lift("bench", BENCH, rising), Lift("squat", squat, rising))
        edit { add(LIGHTER_WEEK, LighterWeek(monday.minusDays(5), monday.minusDays(2))) }
        assertEquals("Nothing changes around a lighter week.", check().blocked)
        assertFalse(adjust())
        edit {
            all(LIGHTER_WEEK).forEach { delete(LIGHTER_WEEK, it.id) }
            saveProgram(programs(monday).single().data.copy(routines = listOf(fullBody.copy(name = "Full · week 1"), fullBody.copy(id = "routine-two", name = "Full · week 2", exercises = emptyList()))), monday)
        }
        assertTrue(check().blocked!!.startsWith("Your program has several weeks"))
    }

    @Test
    fun severalStuckLiftsLeaveItToTheLighterWeek() {
        val routine = routine(planned("bench", BENCH, List(5) { EIGHT_TO_TWELVE }), planned("squat", squat, List(5) { EIGHT_TO_TWELVE }), planned("row", ROW, List(5) { EIGHT_TO_TWELVE }))
        train(Lift("bench", BENCH, falling), Lift("squat", squat, falling), Lift("row", ROW, falling), routine = routine)
        assertTrue(check().blocked!!.startsWith("Several lifts are stuck"))
    }

    @Test
    fun withoutGoalsItDoesNothing() {
        train(Lift("bench", BENCH, rising), goals = emptyList())
        assertNull(read { checkSets(monday, library) })
        assertFalse(adjust())
    }

    @Test
    fun theGoalSaysHowFarItGoes() {
        val low = listOf(chest.copy(sets = 4), quads.copy(sets = 9))
        train(Lift("bench", BENCH, rising), Lift("squat", squat, rising), goals = low)
        val (above, below) = check().goals
        assertEquals("already more than the goal", 0, above.change)
        assertEquals("towards the goal, which stays", listOf(5, 6, 9), listOf(below.before, below.after, below.goalAfter))
    }

    @Test
    fun onlyThreeMusclesGoUpInOneWeek() {
        val calves = Exercise("Calf raise", Muscle.CALVES, emptyList(), Equipment.MACHINE, Tracking.WEIGHT_REPS)
        val lifts = listOf("bench" to BENCH, "squat" to squat, "curl" to curl, "calf" to calves)
        val goals = lifts.map { (_, exercise) -> SetGoal(listOf(exercise.mainMuscle), if (exercise == calves) 8 else 5) }
        train(*lifts.map { (id, exercise) -> Lift(id, exercise, rising) }.toTypedArray(), routine = routine(*lifts.map { (id, exercise) -> planned(id, exercise, List(5) { EIGHT_TO_TWELVE }) }.toTypedArray()), goals = goals)
        assertEquals("the one furthest from its goal goes first", listOf(1, 1, 0, 1), changes())
        assertTrue("It waits a week" in check().goals[2].why)
    }

    @Test
    fun aLargerAreaGoesAlongWithItsParts() {
        val back = listOf(Muscle.LATS, Muscle.UPPER_BACK, Muscle.TRAPS, Muscle.LOWER_BACK)
        val rows = routine(planned("row", ROW, List(5) { EIGHT_TO_TWELVE }))
        train(Lift("row", ROW, rising), routine = rows, goals = listOf(SetGoal(back, 5), SetGoal(listOf(Muscle.UPPER_BACK), 5)))
        assertEquals(listOf(6, 6), check().goals.map { it.goalAfter })
        assertEquals("one set in all", 1, check().changes.size)
        assertTrue(adjust())
        assertEquals(listOf(6), start(monday, rows).counts())
    }

    @Test
    fun aSetMoreAWeekIsOneSetAlsoWhenTheRoutineComesUpTwice() {
        val twice = fullBody.copy(weekdays = listOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY))
        edit { followProgram(monday.minusDays(80), twice) }
        edit {
            saveProgram(programs(monday).single().data.copy(order = Program.Order.WEEKDAYS), monday.minusDays(80))
            saveSetGoals(listOf(chest), null, monday, listOf(ExtraSets("plan-bench-00", "made-up-bench-press", 1, 5), ExtraSets("plan-squat-00", "made-up-squat", -3, 5)))
        }
        val first = start(monday, twice)
        assertEquals(listOf(6, 3), first.counts())
        val at = monday.evening()
        edit { add(WORKOUT, first.copy(endedAt = at.plusHours(1), exercises = first.exercises.map { e -> e.copy(sets = e.sets.map { it.copy(doneAt = at, reps = 8, weightG = 50_000) }) })) }
        assertEquals(listOf(5, 4), start(monday.plusDays(3), twice).counts())
        assertEquals("a new week starts over", listOf(6, 3), start(monday.plusDays(7), twice).counts())
    }

    @Test
    fun whatTheOwnerWritesInTheProgramGoesFirst() {
        train(Lift("bench", BENCH, rising), Lift("squat", squat, steady))
        assertTrue(adjust())
        val program = read { programs(monday) }.single().data
        val changed = fullBody.copy(exercises = fullBody.exercises.map { it.copy(sets = it.sets.take(3)) })
        edit { saveProgram(program.copy(routines = listOf(changed)), monday) }
        assertEquals("3 sets means 3 sets", listOf(3, 3), start(monday, changed).counts())
        edit { addVersion(PROGRAM, program.copy(effectiveFrom = monday)) }
        edit { removeExtraSets(monday) }
        assertEquals(listOf(5, 5), start(monday).counts())
        assertEquals("the goals stay", listOf(6, 5), read { setGoals(monday) }!!.goals.map { it.sets })
    }

    @Test
    fun changingTheGoalsByHandKeepsTheExtraSets() {
        train(Lift("bench", BENCH, rising), Lift("squat", squat, steady))
        adjust()
        edit { saveSetGoals(listOf(chest.copy(sets = 12)), 3, monday) }
        assertEquals(1, read { setGoals(monday) }!!.extraSets.size)
    }

    @Test
    fun setsAreSharedOverTheWeek() {
        assertEquals(listOf(1, 0, 0, 0), (0..3).map { shareOf(1, it, 3) })
        assertEquals(listOf(2, 1, 1), (0..2).map { shareOf(4, it, 3) })
        assertEquals(listOf(-1, -1, 0), (0..2).map { shareOf(-2, it, 3) })
    }

    @Test
    fun onlyOneOfSeveralEqualSetsIsAddedOrTakenAway() {
        val drop = PlannedSet(SetType.DROP)
        val warmUp = PlannedSet(SetType.WARM_UP)
        fun lift(vararg sets: PlannedSet) = planned("bench", BENCH, sets.toList())
        val normal = lift(warmUp, EIGHT_TO_TWELVE, EIGHT_TO_TWELVE, drop)
        assertEquals(listOf(warmUp, EIGHT_TO_TWELVE, EIGHT_TO_TWELVE, EIGHT_TO_TWELVE, drop), normal.withMoreSets(1).sets)
        assertEquals("the drop set stays at the end", listOf(warmUp, EIGHT_TO_TWELVE, drop), normal.withMoreSets(-1).sets)
        assertEquals("never none", normal.withMoreSets(-1), normal.withMoreSets(-5))
        val topSet = PlannedSet(percentTenths = 850, repsMin = 5)
        assertFalse(lift(PlannedSet(percentTenths = 750, repsMin = 5), topSet).canChangeSets)
        assertFalse(lift(topSet).canChangeSets)
        assertTrue(lift(topSet, EIGHT_TO_TWELVE, EIGHT_TO_TWELVE).canChangeSets)
    }
}
