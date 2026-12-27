package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class WorkoutsTest {
    private val store = LabStore(app)
    private val today = day("2031-04-05") // A Saturday.
    private val press = Exercise("Example press", Muscle.CHEST, listOf(Muscle.TRICEPS), Equipment.BARBELL, Tracking.WEIGHT_REPS)

    private fun set(id: String, done: Boolean = true) =
        WorkoutSet(id, SetType.WORKING, null, AT.takeIf { done }, 82_500, 9, 15, null, null)

    private fun exercise(id: String, exerciseId: String = "example-press", vararg sets: WorkoutSet) =
        WorkoutExercise(id, null, exerciseId, press, null, null, null, sets.toList())

    private fun workout(
        on: LocalDate = today, routine: String? = null, ended: Boolean = true, exerciseId: String = "example-press", done: Boolean = true,
    ) = Workout(
        on, on.atTime(18, 0).atOffset(AT.offset), on.atTime(19, 0).atOffset(AT.offset).takeIf { ended }, "Example", "program-1".takeIf { routine != null },
        routine, null, null, listOf(exercise("exercise-1", exerciseId, set("set-0001", done))),
    )

    private fun routine(id: String, vararg weekdays: DayOfWeek, week: Int? = null) = Routine(id, id, emptyList(), weekdays.toList(), week)

    private fun program(vararg routines: Routine, order: Program.Order = Program.Order.NEXT_IN_LINE, from: LocalDate = today) =
        Program(from, "program-1", "Example program", order, routines.toList())

    private fun follow(program: Program) = runBlocking {
        store.edit {
            addVersion(PROGRAM, program)
            addVersion(ACTIVE_PROGRAM, ActiveProgram(today, program.programId))
        }
    }

    private fun planned(on: LocalDate = today) = runBlocking { store.read { routinesFor(on).map { it.id } } }

    @Test
    fun theNextRoutineFollowsTheLastOneReallyDone() = runBlocking {
        val (a, b, c) = listOf("routine-a", "routine-b", "routine-c").map { routine(it) }
        follow(program(a, b, c))
        assertEquals(listOf("routine-a"), planned())
        store.edit { add(WORKOUT, workout(today.minusDays(9), "routine-a")) }
        assertEquals("a gap of any length changes nothing", listOf("routine-b"), planned())
        store.edit { add(WORKOUT, workout(today.minusDays(3), "routine-c")) }
        assertEquals("out of order goes on from there, and the end leads to the start", listOf("routine-a"), planned())
        store.edit {
            add(WORKOUT, workout(today.minusDays(2), "routine-a", ended = false))
            add(WORKOUT, workout(today.minusDays(1), "routine-a", done = false))
            add(WORKOUT, workout(today))
        }
        assertEquals("unfinished, empty and unplanned workouts don't count", listOf("routine-a"), planned())
        store.edit { addVersion(PROGRAM, program(a, b)) }
        assertEquals("a removed routine is skipped over", listOf("routine-b"), planned())
        store.edit { addVersion(PROGRAM, program(a, b).copy(archived = true)) }
        assertEquals("a program that was put away has nothing planned", emptyList<String>(), planned())
        store.edit { addVersion(PROGRAM, program(a, b)) }
        assertEquals(listOf("routine-b"), planned())
        store.edit { addVersion(ACTIVE_PROGRAM, ActiveProgram(today, null)) }
        assertEquals(emptyList<String>(), planned())
    }

    @Test
    fun weekdaysCanTakeTurnsOverSeveralWeeks() = runBlocking {
        val everyWeek = routine("every-week", DayOfWeek.MONDAY, DayOfWeek.SATURDAY)
        val second = routine("second-week", DayOfWeek.MONDAY, week = 2)
        val both = program(everyWeek, second, order = Program.Order.WEEKDAYS)
        follow(both.copy(cycleWeeks = 2, cycleStart = day("2031-04-02")))
        store.edit { set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY)) }
        assertEquals(listOf("every-week"), planned(day("2031-04-05")))
        assertEquals(emptyList<String>(), planned(day("2031-04-06")))
        assertEquals(listOf("every-week", "second-week"), planned(day("2031-04-07")))
        assertEquals(listOf("every-week"), planned(day("2031-04-14")))
        store.edit { set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.SUNDAY)) }
        assertEquals("Sunday already starts the second week", listOf("every-week", "second-week"), planned(day("2031-04-07")))
    }

    @Test
    fun aMovedRoutineLeavesItsDayAndMakesAnotherOneATrainingDay() = runBlocking {
        val upper = routine("upper-a-00", DayOfWeek.MONDAY).copy(exercises = listOf(PlannedExercise("planned-press", "example-press", press, listOf(PlannedSet(repsMin = 5)))))
        follow(program(upper, order = Program.Order.WEEKDAYS))
        store.edit { set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY)) }
        val (monday, tuesday) = day("2031-04-07") to day("2031-04-08")
        val id = store.edit {
            add(PLANNED_WORKOUT, PlannedWorkout(tuesday, "Upper", "program-1", upper.id, upper.exercises.map { it.copy(id = "moved-press", planId = it.id) }, movedFrom = monday))
        }
        assertEquals(emptyList<String>(), planned(monday))
        assertEquals("the week after is as written", listOf(upper.id), planned(monday.plusWeeks(1)))
        assertEquals(setOf(tuesday, monday.plusWeeks(1)), store.read { plannedDays(monday, monday.plusWeeks(1)) })
        assertEquals(tuesday to listOf(upper), store.read { nextPlannedDay(monday) })
        assertEquals(listOf(id), store.read { oneTimeWorkouts(monday) }.map { it.id })
        store.edit { add(WORKOUT, workout(tuesday, upper.id).copy(plannedId = id)) }
        assertEquals("it was started", emptyList<String>(), store.read { oneTimeWorkouts(tuesday) }.map { it.id })
        assertEquals("and Monday stays free", emptyList<String>(), planned(monday))
    }

    @Test
    fun aRestDayKnowsWhatComesNext() = runBlocking {
        val second = routine("second-week", DayOfWeek.MONDAY, week = 2)
        store.edit { set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY)) }
        follow(program(second, order = Program.Order.WEEKDAYS).copy(cycleWeeks = 2, cycleStart = today))
        assertEquals(day("2031-04-07") to listOf(second), store.read { nextPlannedDay(today) })
        assertEquals("the same day two weeks on", day("2031-04-21") to listOf(second), store.read { nextPlannedDay(day("2031-04-07")) })
        store.edit { addVersion(PROGRAM, program(routine("no-day-yet"), order = Program.Order.WEEKDAYS)) }
        assertNull(store.read { nextPlannedDay(today) })
        store.edit { addVersion(PROGRAM, program(second.copy(week = null))) }
        assertNull("one that is in line has no days", store.read { nextPlannedDay(today) })
    }

    @Test
    fun changingAProgramKeepsWhatItWas() = runBlocking {
        val old = program(routine("routine-a"), from = today.minusDays(30))
        val new = program(routine("routine-b"))
        store.edit {
            addVersion(PROGRAM, old)
            addVersion(PROGRAM, old.copy(programId = "program-2"))
            addVersion(PROGRAM, new)
        }
        assertEquals(setOf(old.copy(programId = "program-2"), new), store.read { programs(today) }.map { it.data }.toSet())
        assertEquals(setOf(old.copy(programId = "program-2"), old), store.read { programs(today.minusDays(1)) }.map { it.data }.toSet())
    }

    @Test
    fun workoutsAreFoundByExerciseNewestFirst() = runBlocking {
        store.edit {
            for (n in 1L..4L) add(WORKOUT, workout(today.minusDays(n)))
            add(WORKOUT, workout(today.minusDays(5), exerciseId = "example-press-2"))
            // A name that looks like the saved text around it.
            add(WORKOUT, workout(today).copy(name = "\"ended_at\":null"))
        }
        assertNull(store.read { workoutInProgress() })
        store.edit { add(WORKOUT, workout(today, ended = false)) }
        val now = store.edit { add(WORKOUT, workout(today, ended = false)) }
        assertEquals(now, store.read { workoutInProgress() }?.id)
        assertEquals(listOf(0L, 1L), store.read { workoutsWith("example-press", 2) }.map { today.toEpochDay() - it.data.day.toEpochDay() })
        assertEquals(5, store.read { workoutsWith("example-press", 100) }.size)
        assertEquals(1, store.read { workoutsWith("example-press-2", 100) }.size)
    }

    @Test
    fun theUsualGymIsTheOneOfTheLastWorkout() = runBlocking {
        assertNull(store.read { usualGym() })
        val gym = Gym("Example", WeightUnit.KG, emptyList(), emptyList(), emptyList(), emptyList())
        val (first, second, third) = store.edit { listOf("A", "B", "C").map { add(GYM, gym.copy(name = it)) } }
        store.edit { change(GYM, first, gym.copy(name = "A", dumbbellsG = listOf(5_000))) }
        assertEquals("the first by name, also after changing it", first, store.read { usualGym() }?.id)
        store.edit {
            add(WORKOUT, workout(today.minusDays(3)).copy(gymId = first))
            add(WORKOUT, workout(today.minusDays(2)).copy(gymId = second))
            add(WORKOUT, workout(today.minusDays(1)).copy(gymId = third))
            add(WORKOUT, workout(today))
        }
        assertEquals(third, store.read { usualGym() }?.id)
        store.edit { delete(GYM, third) }
        assertEquals("a deleted gym is skipped", second, store.read { usualGym() }?.id)
    }

    @Test
    fun onlyDoneSetsCount() {
        val sets = listOf(set("set-0001"), set("set-0002", done = false), set("set-0003"))
        val workout = workout().copy(exercises = listOf(exercise("exercise-1", sets = sets.toTypedArray())))
        assertEquals(listOf("set-0001", "set-0003"), workout.doneSets.map { (_, set) -> set.id })
    }

    @Test
    fun settingsAreOneRecordPerExerciseAndCanComeBack() = runBlocking {
        store.edit { set(EXERCISE_SETTINGS, "example-press", ExerciseSettings(note = "Seat on 4")) }
        store.edit { set(EXERCISE_SETTINGS, "example-press", ExerciseSettings(note = "Seat on 5")) }
        assertEquals(listOf("Seat on 5"), store.read { all(EXERCISE_SETTINGS) }.map { it.data.note })
        store.edit { clear(EXERCISE_SETTINGS, "example-press") }
        assertNull(store.read { get(EXERCISE_SETTINGS, "example-press") })
        store.edit { set(EXERCISE_SETTINGS, "example-press", ExerciseSettings(restS = 90)) }
        assertEquals(90L, store.read { get(EXERCISE_SETTINGS, "example-press") }?.data?.restS)
    }

    @Test
    fun impossibleRecordsAreNeverSaved() = runBlocking {
        val good = workout()
        val one = good.exercises.single()
        fun with(set: WorkoutSet) = good.copy(exercises = listOf(one.copy(sets = listOf(set))))
        val gym = Gym("Example", WeightUnit.KG, emptyList(), emptyList(), emptyList(), emptyList())
        val refused: List<Editor.() -> Unit> = listOf(
            { set(EXERCISE, "example-press", press.copy(name = " ")) },
            { set(EXERCISE, "example-press", press.copy(otherMuscles = listOf(Muscle.CHEST))) },
            { set(EXERCISE, "short", press) },
            { set(EXERCISE_SETTINGS, "example-press", ExerciseSettings(maxG = 0)) },
            { add(WORKOUT, good.copy(name = "")) },
            { add(WORKOUT, good.copy(exercises = listOf(one, one))) },
            { add(WORKOUT, with(set("set-0001").copy(reps = null))) },
            { add(WORKOUT, with(set("set-0001").copy(reps = -1))) },
            { add(WORKOUT, with(set("set-0001").copy(weightG = 1_000_001))) },
            { add(GYM, gym.copy(machines = listOf(Gym.Machine("std-leg-press", null, null)))) },
            { addVersion(PROGRAM, program(routine("routine-a"), routine("routine-a"))) },
            { addVersion(PROGRAM, program(routine("routine-a", week = 2))) },
            { addVersion(PROGRAM, program(routine("routine-a")).copy(cycleWeeks = 2)) },
        )
        refused.forEachIndexed { i, save -> assertTrue("number $i", runCatching { store.edit(save) }.isFailure) }
        assertEquals(emptyList<RawRecord>(), store.read { everything() })
        // Help from a machine is a negative weight, and a set still to do needs no numbers.
        store.edit { add(WORKOUT, with(set("set-0001").copy(weightG = -20_000))) }
        store.edit { add(WORKOUT, with(set("set-0001", done = false).copy(weightG = null, reps = null))) }
        Unit
    }

    @Test
    fun aLoadShowsAsManyDecimalsAsItNeeds() {
        val shown = listOf("61.25", "62.5", "100", "0", "-20").associateWith { WeightUnit.KG.shownLoad(WeightUnit.KG.toGrams(BigDecimal(it))).toPlainString() }
        for ((typed, text) in shown) assertEquals(typed, text)
        for (typed in listOf("135", "2.5", "1.25", "407.75")) assertEquals(typed, WeightUnit.LB.shownLoad(WeightUnit.LB.toGrams(BigDecimal(typed))).toPlainString())
    }

    @Test
    fun cardioIsKnownAlsoInOlderWorkouts() {
        val run = Exercise("Example run", Muscle.QUADS, emptyList(), Equipment.MACHINE, Tracking.DISTANCE_TIME)
        fun logged(id: String, exercise: Exercise) = WorkoutExercise("exercise-1", null, id, exercise, null, null, null, listOf(set("set-0001").copy(weightG = null, reps = null, seconds = 60)))
        assertTrue(logged("std-treadmill-run", run).isCardio)
        assertTrue(logged("made-up-run", run.copy(cardio = true)).isCardio)
        assertEquals("a carry is lifting", false, logged("std-farmers-walk", run).isCardio)
        assertEquals(false, logged("std-farmers-walk", run).countsForMuscles)
        val older = WORKOUT.toJson(workout()).toString().replace(",\"cardio\":false", "").replace(Regex(",\"(incline|level)_tenths\":null"), "")
        assertEquals("one from before reads the same", workout(), WORKOUT.fromJson(older))
    }

    @Test
    fun aDayWithOnlyCardioIsPlannedButNoTrainingDay() {
        val run = Exercise("Example run", Muscle.QUADS, emptyList(), Equipment.BODYWEIGHT, Tracking.TIME, cardio = true)
        val cardio = routine("routine-run", DayOfWeek.SATURDAY).copy(exercises = listOf(PlannedExercise("planned-0001", "example-run", run, listOf(PlannedSet(seconds = 1_800)))))
        val lift = routine("routine-lift", DayOfWeek.FRIDAY).copy(exercises = listOf(PlannedExercise("planned-0002", "example-press", press, listOf(PlannedSet(repsMin = 8)))))
        follow(program(cardio, lift, order = Program.Order.WEEKDAYS, from = today.minusDays(7)))
        runBlocking { store.edit { addVersion(ACTIVE_PROGRAM, ActiveProgram(today.minusDays(7), "program-1")) } }
        assertEquals(listOf("routine-run"), planned())
        assertEquals(setOf(today.minusDays(1)), runBlocking { store.read { plannedDays(today.minusDays(3), today) } })
    }
}
