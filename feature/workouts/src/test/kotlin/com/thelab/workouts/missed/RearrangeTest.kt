package com.thelab.workouts.missed

import com.thelab.workouts.session.RUN
import com.thelab.core.data.ACTIVE_PROGRAM
import com.thelab.core.data.ActiveProgram
import com.thelab.core.data.AutoMode
import com.thelab.core.data.Editor
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.ExtraSets
import com.thelab.core.data.LIGHTER_WEEK
import com.thelab.core.data.LabStore
import com.thelab.core.data.LifePause
import com.thelab.core.data.LighterWeek
import com.thelab.core.data.Muscle
import com.thelab.core.data.PLANNED_WORKOUT
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.PlannedWorkout
import com.thelab.core.data.Preferences
import com.thelab.core.data.Program
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.doWhenAsked
import com.thelab.core.data.endLifePause
import com.thelab.core.data.oneTimeWorkouts
import com.thelab.core.data.plannedDays
import com.thelab.core.data.programs
import com.thelab.core.data.routinesFor
import com.thelab.core.data.saveSetGoals
import com.thelab.core.data.setMode
import com.thelab.core.data.startLifePause
import com.thelab.core.data.undoAutomatic
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.session.BENCH
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.aSet
import com.thelab.workouts.session.aWorkout
import com.thelab.workouts.session.anExercise
import com.thelab.workouts.session.newWorkout
import com.thelab.workouts.session.planned
import com.thelab.workouts.session.programChanges
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.DayOfWeek
import java.time.DayOfWeek.*
import java.time.LocalDate
import java.time.ZoneOffset

/** A made-up week that starts on Monday, 2031-04-07. */
@RunWith(RobolectricTestRunner::class)
class RearrangeTest {
    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val monday = LocalDate.parse("2031-04-07")
    private fun on(day: DayOfWeek) = monday.with(day)

    private val squat = Exercise("Squat", Muscle.QUADS, listOf(Muscle.GLUTES), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    private val pulldown = Exercise("Pulldown", Muscle.LATS, listOf(Muscle.BICEPS), Equipment.CABLE, Tracking.WEIGHT_REPS)
    private val curl = Exercise("Curl", Muscle.BICEPS, emptyList(), Equipment.DUMBBELL, Tracking.WEIGHT_REPS)

    private fun routine(id: String, vararg days: DayOfWeek, exercises: List<Exercise>, sets: Int = 3) = Routine(
        "routine-$id".replace(' ', '-'), id, exercises.map { planned("$id-${it.name.lowercase()}".replace(' ', '-'), it, List(sets) { EIGHT_TO_TWELVE }) }, days.toList(), note = "Made-up note",
    )

    private val upperLower = arrayOf(
        routine("Upper A", MONDAY, exercises = listOf(BENCH, pulldown)), routine("Lower A", TUESDAY, exercises = listOf(squat)),
        routine("Upper B", THURSDAY, exercises = listOf(BENCH, pulldown)), routine("Lower B", FRIDAY, exercises = listOf(squat)),
    )

    private fun edit(block: Editor.() -> Unit) = runBlocking { store.edit(block) }

    private fun follow(vararg routines: Routine, order: Program.Order = Program.Order.WEEKDAYS) = edit {
        set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY))
        addVersion(PROGRAM, Program(monday.minusDays(60), "program-1", "Example", order, routines.toList()))
        addVersion(ACTIVE_PROGRAM, ActiveProgram(monday.minusDays(60), "program-1"))
    }

    private fun did(routine: Routine, day: LocalDate, plannedId: String? = null) = edit {
        val at = day.atTime(18, 0).atOffset(ZoneOffset.UTC)
        val exercises = routine.exercises.mapIndexed { i, e -> anExercise("$i", e.exercise, *Array(e.sets.size) { aSet("$i$it", 50_000, 10, at) }, planId = e.id) }
        add(WORKOUT, aWorkout(*exercises.toTypedArray(), at = at, endedAt = at.plusHours(1), routineId = routine.id).copy(plannedId = plannedId))
    }

    private fun week(day: DayOfWeek, declinedOn: LocalDate? = null) = runBlocking { store.read { rearranged(on(day), declinedOn) } }
    private fun Rearranged?.moves() = this!!.placed.associate { "${it.due.name} ${it.due.day.dayOfWeek}" to it.day.dayOfWeek }
    private fun accept(day: DayOfWeek) = edit {
        val week = rearranged(on(day))!!
        assertTrue(doWhenAsked(MISSED_WORKOUTS, week.title(), week.reason(), on(day).atTime(9, 0).atOffset(ZoneOffset.UTC)) { save(week, on(day)) })
    }

    @Test
    fun theMissedOneTakesAFreeDayThatRestsItsMuscles() {
        follow(*upperLower)
        assertNull("nothing was missed yet", week(MONDAY))
        assertEquals("Wednesday would train the same muscles right before Thursday", mapOf("Upper A MONDAY" to SATURDAY), week(TUESDAY).moves())
        did(upperLower[0], on(MONDAY))
        assertNull(week(TUESDAY))
        did(upperLower[3], on(FRIDAY))
        assertEquals("a second missed day", mapOf("Lower A TUESDAY" to WEDNESDAY), week(WEDNESDAY).moves())
    }

    @Test
    fun theOthersMoveUpWhenThatIsTheOnlyWay() {
        follow(routine("Full", MONDAY, WEDNESDAY, FRIDAY, exercises = listOf(BENCH, squat)))
        assertEquals(mapOf("Full MONDAY" to TUESDAY, "Full WEDNESDAY" to THURSDAY, "Full FRIDAY" to SATURDAY), week(TUESDAY).moves())
        accept(TUESDAY)
        runBlocking {
            store.read {
                assertEquals("Wednesday is free now", emptyList<Routine>(), routinesFor(on(WEDNESDAY)))
                assertEquals("Monday was a training day, and stays one", listOf(MONDAY, TUESDAY, THURSDAY, SATURDAY), plannedDays(on(MONDAY), on(SUNDAY)).map { it.dayOfWeek }.sorted())
                val planned = oneTimeWorkouts(on(TUESDAY)).map { it.data }
                assertEquals(listOf(null, on(WEDNESDAY), on(FRIDAY)), planned.map { it.movedFrom })
                assertEquals(listOf("Made-up note"), planned.map { it.note }.distinct())
                assertEquals("next week is as written", 3, plannedDays(on(MONDAY).plusDays(7), on(SUNDAY).plusDays(7)).size)
            }
        }
        assertEquals("Monday was answered", listOf(on(TUESDAY)), week(WEDNESDAY)!!.missed.map { it.day })
    }

    @Test
    fun aDayThatIsOverStaysATrainingDay() {
        fun trainingDays(until: DayOfWeek) = runBlocking { store.read { plannedDays(on(MONDAY), on(until)).map { it.dayOfWeek }.sorted() } }
        follow(routine("Full", MONDAY, WEDNESDAY, FRIDAY, exercises = listOf(BENCH, squat)))
        accept(TUESDAY)
        accept(WEDNESDAY)
        assertEquals("Tuesday's was missed too, and moved on", listOf(MONDAY, TUESDAY), trainingDays(TUESDAY))
        val before = trainingDays(THURSDAY)
        edit { assertTrue(undoAutomatic(automaticChanges(on(FRIDAY), 1).single().id, on(FRIDAY).atTime(9, 0).atOffset(ZoneOffset.UTC))) }
        assertEquals("an undo changes only what is still to come", before, trainingDays(THURSDAY))
    }

    @Test
    fun daysOnHoldAreNotMissed() {
        follow(*upperLower)
        edit { startLifePause(LifePause.Reason.SICK, on(TUESDAY)) }
        assertNull("nothing is asked while on hold", week(WEDNESDAY))
        edit { endLifePause(on(WEDNESDAY)) }
        assertEquals("Tuesday was on hold, Monday was not", listOf(on(MONDAY)), week(WEDNESDAY)!!.missed.map { it.day })
        did(upperLower[0], on(MONDAY))
        assertNull(week(WEDNESDAY))
    }

    @Test
    fun aLighterWeekIsForResting() {
        follow(*upperLower)
        assertNotNull(week(TUESDAY))
        accept(TUESDAY)
        edit { add(LIGHTER_WEEK, LighterWeek(on(THURSDAY), on(THURSDAY).plusDays(6))) }
        assertNull("nothing is made up for", week(WEDNESDAY))
        runBlocking {
            store.read {
                val moved = oneTimeWorkouts(on(SATURDAY)).single()
                fun setsOn(day: DayOfWeek) = newWorkout(moved.id, moved.data, on(day).atTime(9, 0).atOffset(ZoneOffset.UTC), ExerciseLibrary.of(RuntimeEnvironment.getApplication())).exercises.map { it.sets.size }
                assertEquals("before it, as written", listOf(3, 3), setsOn(WEDNESDAY))
                assertTrue("one that was moved into it is lighter too", setsOn(SATURDAY).all { it < 3 })
            }
        }
    }

    @Test
    fun theDaysOfTheNextProgramAreLeftAlone() {
        follow(*upperLower)
        assertEquals(SATURDAY, week(TUESDAY).moves().getValue("Upper A MONDAY"))
        edit {
            addVersion(PROGRAM, Program(monday.minusDays(60), "program-2", "Next example", Program.Order.WEEKDAYS, listOf(routine("Other", FRIDAY, exercises = listOf(squat)))))
            addVersion(ACTIVE_PROGRAM, ActiveProgram(on(THURSDAY), "program-2"))
        }
        assertTrue(week(TUESDAY)?.placed.orEmpty().all { it.day < on(THURSDAY) })
    }

    @Test
    fun doingItLaterOnYourOwnIsFine() {
        follow(*upperLower)
        did(upperLower[0], on(TUESDAY))
        assertNull(week(TUESDAY))
        assertEquals("but then Tuesday's own workout wasn't done", listOf("Lower A"), week(WEDNESDAY)!!.missed.map { it.name })
    }

    @Test
    fun anotherWorkoutOnThatDayCountsToo() {
        follow(*upperLower)
        val at = on(MONDAY).atTime(18, 0).atOffset(ZoneOffset.UTC)
        edit { add(WORKOUT, aWorkout(anExercise("x", BENCH, aSet("x1", 50_000, 8, at)), at = at, endedAt = at)) }
        assertNull(week(TUESDAY))
    }

    @Test
    fun setsAreAddedWhereNoDayIsFree() {
        // Six days a week. Sunday would leave no day of rest before Monday.
        val push = routine("Push", MONDAY, THURSDAY, exercises = listOf(BENCH), sets = 5)
        val pull = routine("Pull", TUESDAY, FRIDAY, exercises = listOf(pulldown, curl))
        val legs = routine("Legs", WEDNESDAY, SATURDAY, exercises = listOf(squat))
        follow(push, pull, legs)
        val week = week(TUESDAY)!!
        assertEquals("a day before the next chest day", listOf("Pull today, with 3 sets of Bench press"), week.lines(on(TUESDAY)))
        assertEquals(listOf(MuscleWeek(Muscle.CHEST, 8, 10)), week.muscles)
        accept(TUESDAY)
        val planned = runBlocking { store.read { all(PLANNED_WORKOUT) } }.single().data
        assertEquals(listOf("Pulldown" to 3, "Curl" to 3, "Bench press" to 3), planned.exercises.map { it.exercise.name to it.sets.size })
        assertEquals(null, planned.movedFrom)
        runBlocking { store.read { assertEquals(6, plannedDays(on(MONDAY), on(SUNDAY)).size) } }
    }

    @Test
    fun anExerciseThatIsAlreadyThereGetsMoreSets() {
        // Every day has the same muscle, so a second workout on one day is all that is left.
        val days = (listOf(MONDAY, TUESDAY, WEDNESDAY)).map { routine("Chest $it", it, exercises = listOf(BENCH)) }.toTypedArray()
        val rest = listOf(THURSDAY, FRIDAY, SATURDAY, SUNDAY).map { routine("Arms $it", it, exercises = listOf(curl)) }.toTypedArray()
        follow(*days, *rest)
        did(rest[0].copy(id = "routine-gone"), on(THURSDAY).minusDays(7))
        val week = week(WEDNESDAY)!!
        assertEquals(listOf("Chest MONDAY", "Chest TUESDAY"), week.missed.map { it.name })
        assertEquals("Chest WEDNESDAY today, with 3 more sets of Bench press", week.lines(on(WEDNESDAY)).first())
        accept(WEDNESDAY)
        assertEquals(6, runBlocking { store.read { oneTimeWorkouts(on(WEDNESDAY)) } }.first().data.exercises.single().sets.size)
    }

    @Test
    fun aNewExerciseComesWithItsWarmUpsAndPercentages() {
        val heavy = planned("heavy", squat, listOf(PlannedSet(SetType.WARM_UP, repsMin = 10)) + List(3) { PlannedSet(repsMin = 5, percentTenths = 850) })
        val days = DayOfWeek.entries.filter { it != MONDAY }.mapIndexed { i, day -> routine("Day $i", day, exercises = listOf(curl)).copy(id = "routine-$i", exercises = listOf(planned("curl-$i", curl, List(3) { EIGHT_TO_TWELVE }))) }
        follow(Routine("routine-legs", "Legs", listOf(heavy), listOf(MONDAY)), *days.toTypedArray())
        accept(TUESDAY)
        val changed = runBlocking { store.read { all(PLANNED_WORKOUT) } }.single().data
        assertEquals(on(TUESDAY), changed.day)
        val added = changed.exercises.last()
        assertEquals(heavy.id, added.planId)
        assertEquals(heavy.sets, added.sets)
    }

    @Test
    fun undoPutsTheWeekBackAndItIsNotAskedAgain() {
        follow(*upperLower)
        val before = runBlocking { store.read { programs(on(TUESDAY)) } }
        accept(TUESDAY)
        assertEquals("the program stays as it is", before, runBlocking { store.read { programs(on(TUESDAY)) } })
        edit { assertTrue(undoAutomatic(automaticChanges(on(TUESDAY), 1, MISSED_WORKOUTS).single().id, on(TUESDAY).atTime(10, 0).atOffset(ZoneOffset.UTC))) }
        assertEquals(0, runBlocking { store.read { oneTimeWorkouts(on(TUESDAY)) } }.size)
        assertNull(week(TUESDAY))
        assertEquals("what is missed after it is a new question", listOf("Lower A"), week(WEDNESDAY)!!.missed.map { it.name })
    }

    @Test
    fun noMeansNo() {
        follow(*upperLower)
        assertNull(week(TUESDAY, declinedOn = on(TUESDAY)))
        assertNull(week(WEDNESDAY, declinedOn = on(WEDNESDAY)))
        assertEquals(listOf("Lower A"), week(WEDNESDAY, declinedOn = on(TUESDAY))!!.missed.map { it.name })
        assertNotNull("a clock that was wrong", week(TUESDAY, declinedOn = on(TUESDAY).plusYears(1)))
        edit { setMode(MISSED_WORKOUTS, AutoMode.OFF) }
        assertNull(week(TUESDAY))
    }

    @Test
    fun aMovedWorkoutThatIsMissedCanMoveAgain() {
        follow(*upperLower)
        did(upperLower[0], on(MONDAY))
        accept(WEDNESDAY)
        assertEquals(on(WEDNESDAY), runBlocking { store.read { all(PLANNED_WORKOUT) } }.single().data.day)
        val again = week(THURSDAY)!!
        assertEquals(listOf("Lower A"), again.missed.map { it.name })
        accept(THURSDAY)
        val planned = runBlocking { store.read { all(PLANNED_WORKOUT) } }
        assertTrue(planned.size.toString(), planned.all { it.data.day >= on(THURSDAY) })
    }

    @Test
    fun oneThatWasOpenedAndLeftEmptyIsPlannedAnew() {
        follow(*upperLower)
        did(upperLower[0], on(MONDAY))
        accept(WEDNESDAY)
        val first = runBlocking { store.read { all(PLANNED_WORKOUT) } }.single()
        val at = on(WEDNESDAY).atTime(18, 0).atOffset(ZoneOffset.UTC)
        edit { add(WORKOUT, aWorkout(anExercise("empty", squat, aSet("e1")), at = at, endedAt = at, routineId = upperLower[1].id).copy(plannedId = first.id)) }
        accept(THURSDAY)
        val offered = runBlocking { store.read { oneTimeWorkouts(on(THURSDAY)) } }
        assertTrue(offered.any { it.data.name == "Lower A" && it.id != first.id })
        assertEquals(upperLower[1].exercises.map { it.id }, offered.first { it.data.name == "Lower A" }.data.exercises.map { it.planId })
    }

    @Test
    fun aMovedWorkoutKeepsItsPlaceInTheProgram() {
        follow(*upperLower)
        accept(TUESDAY)
        val planned = runBlocking { store.read { all(PLANNED_WORKOUT) } }.single()
        assertEquals(upperLower[0].exercises.map { it.id }, planned.data.exercises.map { it.planId })
        did(upperLower[0], on(SATURDAY), planned.id)
        assertEquals("it was started", 0, runBlocking { store.read { oneTimeWorkouts(on(SATURDAY)) } }.size)
        val done = runBlocking { store.read { all(WORKOUT) } }.single().data
        val fewer = done.copy(exercises = done.exercises.dropLast(1))
        assertEquals("changes can still be kept", listOf("Leave out Pulldown"), runBlocking { store.read { programChanges(fewer, on(SATURDAY), emptyMap()) } }.map { it.text })
    }

    @Test
    fun setsThatTheAppAddedMoveAlongOnce() {
        follow(*upperLower)
        val bench = upperLower[0].exercises.first()
        edit { saveSetGoals(emptyList(), null, monday, listOf(ExtraSets(bench.id, bench.exerciseId, 1, 3))) }
        assertEquals("the chest gets all of its week, with the extra set", listOf(7 to 7), week(TUESDAY)!!.muscles.filter { it.muscle == Muscle.CHEST }.map { it.got to it.planned })
        accept(TUESDAY)
        val planned = runBlocking { store.read { all(PLANNED_WORKOUT) } }.single()
        assertEquals("the copy is like the program", listOf(3, 3), planned.data.exercises.map { it.sets.size })
        val at = on(SATURDAY).atTime(18, 0).atOffset(ZoneOffset.UTC)
        val workout = runBlocking { store.read { newWorkout(planned.id, planned.data, at, ExerciseLibrary.of(RuntimeEnvironment.getApplication())) } }
        assertEquals(listOf(4, 3), workout.exercises.map { it.sets.size })
        assertEquals("not a change to keep", emptyList<Any>(), runBlocking { store.read { programChanges(workout, on(SATURDAY), emptyMap()) } })
    }

    @Test
    fun aDayWithAWorkoutOfItsOwnIsLeftAlone() {
        follow(*upperLower)
        val hotel = PlannedWorkout(on(SATURDAY), "Hotel", null, null, listOf(planned("hotel", curl, List(2) { EIGHT_TO_TWELVE })))
        edit { add(PLANNED_WORKOUT, hotel) }
        assertTrue(week(TUESDAY).moves().values.none { it == SATURDAY })
        assertEquals(hotel, runBlocking { store.read { all(PLANNED_WORKOUT) } }.single().data)
    }

    @Test
    fun aProgramThatIsInLineWaitsByItself() {
        follow(*upperLower, order = Program.Order.NEXT_IN_LINE)
        for (day in DayOfWeek.entries) assertNull(week(day))
    }

    @Test
    fun theEndOfTheWeekIsTheEnd() {
        follow(routine("Full", SUNDAY, exercises = listOf(BENCH)))
        assertNull(runBlocking { store.read { rearranged(monday.plusDays(7)) } })
    }

    @Test
    fun aRoutineThatWasMovedInTheProgramWasNotMissed() {
        follow(*upperLower)
        edit { addVersion(PROGRAM, Program(on(TUESDAY), "program-1", "Example", Program.Order.WEEKDAYS, upperLower.map { if (it.name == "Upper A") it.copy(weekdays = listOf(WEDNESDAY)) else it })) }
        assertNull(week(TUESDAY))
    }

    @Test
    fun aRunMakesUpForNoLifting() {
        follow(*upperLower)
        val at = on(MONDAY).atTime(18, 0).atOffset(ZoneOffset.UTC)
        edit { add(WORKOUT, aWorkout(anExercise("run", RUN, aSet("r1").copy(seconds = 1_800, doneAt = at)), at = at, endedAt = at)) }
        assertEquals(listOf("Upper A"), week(TUESDAY)!!.missed.map { it.name })
    }

    @Test
    fun aMissedRunIsMadeUpForByAnyCardio() {
        follow(routine("Run", MONDAY, exercises = listOf(RUN), sets = 1))
        val at = on(MONDAY).atTime(18, 0).atOffset(ZoneOffset.UTC)
        edit { add(WORKOUT, aWorkout(anExercise("run", RUN, aSet("r1").copy(seconds = 1_800, doneAt = at)), at = at, endedAt = at)) }
        assertNull(week(TUESDAY))
    }
}
