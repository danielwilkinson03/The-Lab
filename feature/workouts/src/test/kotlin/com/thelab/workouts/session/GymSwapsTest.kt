package com.thelab.workouts.session

import com.thelab.core.data.AutoMode
import com.thelab.core.data.Equipment
import com.thelab.core.data.GYM
import com.thelab.core.data.Gym
import com.thelab.core.data.LabStore
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.PLANNED_WORKOUT
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.PlannedWorkout
import com.thelab.core.data.Preferences
import com.thelab.core.data.SetType
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.programs
import com.thelab.core.data.setMode
import com.thelab.core.data.undoAutomatic
import com.thelab.core.data.workoutInProgress
import com.thelab.workouts.gym.GymSize
import com.thelab.workouts.gym.NEED_A_STAND
import com.thelab.workouts.gym.equipmentAt
import com.thelab.workouts.gym.movedTo
import com.thelab.workouts.gym.usualEquipment
import com.thelab.workouts.gym.without
import com.thelab.workouts.library.ExerciseLibrary
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** A workout at a gym that can't do all of it, with the app's own exercise list. */
@RunWith(RobolectricTestRunner::class)
class GymSwapsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val library = ExerciseLibrary.of(app)
    private val today = now().toLocalDate()
    private val log get() = WorkoutLog.of(app)
    private val memory get() = GymSwapMemory.of(app).now.value

    private fun std(name: String, vararg sets: WorkoutSet, superset: Int? = null) =
        WorkoutExercise("exercise-$name", "plan-$name-00", "std-$name", library.original("std-$name")!!, superset, null, null, sets.toList())

    private fun open(name: String) = std(name, aSet("$name-1", plan = EIGHT_TO_TWELVE), aSet("$name-2", plan = EIGHT_TO_TWELVE))

    private fun gym(name: String, size: GymSize = GymSize.FULL, change: (Gym) -> Gym = { it }) =
        runBlocking { store.edit { add(GYM, change(usualEquipment(name, WeightUnit.KG, size))) } }

    /** Did these exercises [daysAgo], one set each. */
    private fun did(vararg names: String, daysAgo: Long = 3, gymId: String? = null, weightG: Long = 20_000) = runBlocking {
        val at = now().minusDays(daysAgo)
        store.edit {
            set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY))
            add(WORKOUT, aWorkout(*names.map { std(it, aSet("$it-$daysAgo", weightG, 10, at, plan = EIGHT_TO_TWELVE)) }.toTypedArray(), at = at, endedAt = at.plusHours(1)).copy(gymId = gymId))
        }
    }

    private fun fit(workout: Workout, before: Map<String, GymSwap> = emptyMap(), leave: Set<String> = emptySet()) =
        runBlocking { store.read { fitToGym(workout, before, library, today, leave) } }!!

    private fun moved(workout: Workout, gymId: String) = runBlocking { store.read { movedTo(workout, gymId) } }

    private fun Workout.names() = exercises.map { it.exerciseId.removePrefix("std-") }

    @Test
    fun everythingAHotelLacksIsSwappedAtOnce() {
        did("dumbbell-bench-press", "dumbbell-row")
        val hotel = gym("Hotel", GymSize.DUMBBELLS)
        val workout = aWorkout(open("barbell-bench-press"), open("seated-cable-row"), open("dumbbell-lateral-raise"), open("leg-press")).copy(gymId = hotel)
        val fit = fit(workout)
        assertEquals(listOf("dumbbell-bench-press", "dumbbell-row", "dumbbell-lateral-raise"), fit.workout.names().take(3))
        val here = runBlocking { store.read { equipmentAt(hotel, today).let { here -> fit.workout.exercises.map { here.has(it.exerciseId, it.exercise) } } } }
        assertEquals("only what is surely there", listOf(true, true, true, true), here)
        assertEquals(listOf(2, 2, 2, 2), fit.workout.exercises.map { it.sets.size })
        assertTrue(fit.workout.exercises.take(2).flatMap { it.sets }.all { it.weightG == 20_000L && it.reps != null })
        assertEquals(workout.exercises.map { it.planId }, fit.workout.exercises.map { it.planId })
        assertEquals("3 exercises swapped for Hotel", fit.title)
        assertEquals(workout.exercises[2], fit.workout.exercises[2])
    }

    @Test
    fun whatTheGymDoesNotSayStays() {
        val workout = aWorkout(open("leg-press"), open("seated-cable-row"))
        assertEquals(emptyList<String>(), fit(workout.copy(gymId = gym("Gym"))).texts)
        assertNull(runBlocking { store.read { fitToGym(workout, emptyMap(), library, today) } })
    }

    @Test
    fun theOwnersWordGoesFirstThenWhatWasDoneThere() {
        val row = open("seated-cable-row")
        val other = gym("Other") { it.copy(lacks = listOf(Equipment.CABLE)) }
        did("seated-cable-row", gymId = other)
        fun has(id: String, exercise: WorkoutExercise = row) = runBlocking { store.read { equipmentAt(id, today).has(exercise.exerciseId, exercise.exercise) } }
        assertEquals(false, has(other))
        assertEquals("one machine that is there after all", true, has(gym("Third") { it.copy(lacks = listOf(Equipment.CABLE), machines = listOf(Gym.Machine("std-seated-cable-row", listOf(5_000), null))) }))
        assertEquals(false, has(gym("Fourth") { it.without("std-seated-cable-row") }))
        val curl = open("ez-bar-curl")
        val noBar = gym("Fifth") { it.copy(bars = emptyList()) }
        assertEquals(false, has(noBar, curl))
        did("ez-bar-curl", gymId = noBar)
        assertEquals(true, has(noBar, curl))
    }

    @Test
    fun workoutsWithoutAGymWereAtTheUsualOne() {
        val home = gym("Home") { it.copy(bars = emptyList()) }
        val hotel = gym("Hotel", GymSize.DUMBBELLS)
        did("barbell-bench-press")
        did("dumbbell-row", daysAgo = 5, gymId = home)
        val bench = open("barbell-bench-press")
        fun has(id: String) = runBlocking { store.read { equipmentAt(id, today).has(bench.exerciseId, bench.exercise) } }
        assertEquals(true, has(home))
        assertEquals(false, has(hotel))
    }

    @Test
    fun theSameExerciseComesBackWithItsOwnPlan() {
        val home = gym("Home")
        val hotel = gym("Hotel", GymSize.DUMBBELLS)
        val fixed = PlannedSet(repsMin = 5, repsMax = 5, weightG = 80_000)
        val workout = aWorkout(std("barbell-bench-press", aSet("warm", 20_000, 5, type = SetType.WARM_UP), aSet("1", 80_000, 5, plan = fixed), aSet("2", 80_000, 5, plan = fixed))).copy(gymId = home)
        val away = fit(moved(workout, hotel))
        assertEquals(listOf("dumbbell-bench-press"), away.workout.names())
        val back = fit(moved(away.workout, home), away.swaps)
        assertEquals(listOf("barbell-bench-press"), back.workout.names())
        val sets = back.workout.exercises[0].sets.filter { it.type == SetType.WORKING }
        assertEquals(listOf(fixed, fixed), sets.map { it.plan })
        assertEquals(listOf(80_000L, 80_000L), sets.map { it.weightG })
        assertEquals(listOf("Barbell bench press is back, instead of Dumbbell bench press"), back.texts)
    }

    @Test
    fun aThirdGymStartsFromTheOriginal() {
        val hotel = gym("Hotel", GymSize.DUMBBELLS)
        val nothing = gym("Park", GymSize.NOTHING)
        val full = gym("Full")
        val workout = aWorkout(open("barbell-bench-press"))
        val one = fit(workout.copy(gymId = hotel))
        val two = fit(one.workout.copy(gymId = nothing), one.swaps)
        assertEquals(Equipment.BODYWEIGHT, two.workout.exercises[0].exercise.equipment)
        assertEquals(listOf("barbell-bench-press"), fit(two.workout.copy(gymId = full), two.swaps).workout.names())
    }

    @Test
    fun setsThatWereDoneStayWithTheirExercise() {
        val hotel = gym("Hotel", GymSize.DUMBBELLS)
        val done = aSet("one", 80_000, 10, AT, plan = EIGHT_TO_TWELVE)
        val workout = aWorkout(std("barbell-bench-press", done, aSet("two", 80_000, 10, plan = EIGHT_TO_TWELVE))).copy(gymId = hotel)
        val fit = fit(workout)
        assertEquals(listOf("barbell-bench-press", "dumbbell-bench-press"), fit.workout.names())
        assertEquals(listOf(done), fit.workout.exercises[0].sets)
        // Together again for the finish page, which then has nothing to ask.
        val whole = fit.workout.withoutGymSwaps(fit.swaps)
        assertEquals(listOf("barbell-bench-press"), whole.names())
        assertEquals(listOf(EIGHT_TO_TWELVE, EIGHT_TO_TWELVE), whole.exercises[0].sets.map { it.plan })
        assertEquals(fit.workout, fit(fit.workout, fit.swaps).workout)
    }

    @Test
    fun aSupersetStaysTogetherAndNothingIsUsedTwice() {
        val hotel = gym("Hotel", GymSize.DUMBBELLS)
        val workout = aWorkout(open("barbell-bench-press").copy(superset = 1), open("machine-chest-press").copy(superset = 1), open("cable-fly")).copy(gymId = hotel)
        val fit = fit(workout)
        assertEquals(listOf(1, 1, null), fit.workout.exercises.map { it.superset })
        assertEquals(3, fit.workout.names().distinct().size)
    }

    @Test
    fun whatTheOwnerKeepsStays() {
        val workout = aWorkout(open("barbell-bench-press"), open("leg-press")).copy(gymId = gym("Hotel", GymSize.DUMBBELLS))
        val fit = fit(workout, leave = setOf("exercise-barbell-bench-press"))
        assertEquals("barbell-bench-press", fit.workout.names()[0])
        assertTrue(fit.workout.names()[1] != "leg-press")
    }

    @Test
    fun withoutAnyEquipmentItSaysWhatItHasNothingFor() {
        val fit = fit(aWorkout(open("barbell-bench-press"), open("cable-lateral-raise")).copy(gymId = gym("Park", GymSize.NOTHING)))
        // A dip needs bars to lean on, which a park may not have.
        assertTrue(fit.workout.names()[0].endsWith("push-up"))
        assertEquals("cable-lateral-raise", fit.workout.names()[1])
        assertEquals(listOf("Cable lateral raise"), fit.stuck)
    }

    @Test
    fun theOnesThatNeedAStandAreInTheList() = assertEquals(emptyList<String>(), NEED_A_STAND.filter { library.original(it)?.equipment != Equipment.BODYWEIGHT })

    @Test
    fun aFinishedWorkoutNeverChanges() {
        val workout = aWorkout(open("barbell-bench-press"), endedAt = AT.plusHours(1)).copy(gymId = gym("Hotel", GymSize.DUMBBELLS))
        assertNull(runBlocking { store.read { fitToGym(workout, emptyMap(), library, today) } })
    }

    // What is saved.

    private fun current() = runBlocking { store.read { workoutInProgress() } }!!

    private fun until(what: () -> Boolean) {
        repeat(200) {
            shadowOf(app.mainLooper).idle()
            if (what()) return
            Thread.sleep(20)
        }
        throw AssertionError("it never happened: ${current().data.names()}, ${log.failure}")
    }

    /** Does something to the workout, and waits until it is saved. */
    private fun act(what: () -> Unit) {
        val before = log.lastChange
        what()
        until { log.lastChange !== before }
    }

    private fun toKeep() = current().data.let { workout -> runBlocking { store.read { programChanges(workout, today, memory.swaps) } } }.map { it.text }

    private val push = PUSH.copy(exercises = listOf("barbell-bench-press", "seated-cable-row").map { PlannedExercise("plan-$it-00", "std-$it", library.original("std-$it")!!, List(2) { EIGHT_TO_TWELVE }) })

    private fun start(mode: AutoMode? = null) {
        runBlocking {
            store.edit {
                followProgram(today.minusDays(9), push)
                mode?.let { setMode(GYM_SWAPS, it) }
            }
        }
        var id: String? = null
        log.start("program-1", push) { id = it }
        until { id != null }
    }

    private fun changes() = runBlocking { store.read { automaticChanges(today, 10, GYM_SWAPS) } }

    @Test
    fun aWorkoutPlannedForOneDayFitsTheGymTooWhenItStarts() {
        gym("Hotel", GymSize.DUMBBELLS)
        val planned = runBlocking { store.edit { add(PLANNED_WORKOUT, PlannedWorkout(today, "Once", null, null, push.exercises)) } }
        var id: String? = null
        log.startPlanned(planned) { id = it }
        until { id != null }
        assertTrue(current().data.names().none { "barbell" in it || "cable" in it })
        assertEquals(push.exercises.map { it.id }, current().data.exercises.map { it.planId })
        assertTrue(changes().single().canUndo)
    }

    @Test
    fun pickingAGymSwapsAndUndoGoesBackToTheOldOne() {
        val home = gym("A home")
        val hotel = gym("Hotel", GymSize.DUMBBELLS)
        start()
        val before = current()
        assertEquals(home, before.data.gymId)
        act { log.moveTo(before.id, hotel) }
        assertEquals("2 exercises swapped for Hotel", log.lastChange?.text)
        assertEquals(hotel, current().data.gymId)
        assertTrue(current().data.names().none { it in before.data.names() })
        assertTrue(changes().single().canUndo)
        val planned = runBlocking { store.read { programs(today) } }.single().data.routines
        assertEquals("the program stays", listOf(push), planned)
        assertEquals("nothing to keep", emptyList<String>(), toKeep())
        act { log.undo() }
        assertTrue(current().data == before.data)
        assertNotNull(changes().single().data.undoneAt)
        assertEquals(emptyMap<String, GymSwap>(), memory.swaps)
    }

    @Test
    fun aWorkoutThatStartsAtTheHotelFitsRightAwayAndTheUsualGymBringsAllBack() {
        val hotel = gym("Hotel", GymSize.DUMBBELLS)
        start()
        assertEquals("2 exercises swapped for Hotel", log.lastChange?.text)
        assertTrue(current().data.names().none { it.startsWith("barbell") || "cable" in it })
        val home = gym("Home")
        act { log.moveTo(current().id, home) }
        assertTrue(current().data.names() == listOf("barbell-bench-press", "seated-cable-row"))
        act { log.undo() }
        assertTrue(current().data.gymId == hotel)
        act { log.moveTo(current().id, home) }
        assertTrue(current().data.names() == listOf("barbell-bench-press", "seated-cable-row"))
    }

    @Test
    fun askingFirstChangesNothingUntilTheYes() {
        gym("Hotel", GymSize.DUMBBELLS)
        start(AutoMode.ASK)
        assertEquals(listOf("barbell-bench-press", "seated-cable-row"), current().data.names())
        assertEquals(0, changes().size)
        act { log.swapForGym(current().id) }
        assertTrue(changes().size == 1)
        assertEquals(false, changes().single().data.byItself)
        assertTrue(current().data.names().none { it.startsWith("barbell") })
        // Undone from the list, the workout is as it was.
        val change = changes().single().id
        runBlocking { store.edit { undoAutomatic(change, now()) } }
        assertEquals(listOf("barbell-bench-press", "seated-cable-row"), current().data.names())
    }

    @Test
    fun offOnlyMoves() {
        gym("A home")
        val hotel = gym("Hotel", GymSize.DUMBBELLS)
        start(AutoMode.OFF)
        act { log.moveTo(current().id, hotel) }
        assertTrue(current().data.gymId == hotel)
        assertEquals(listOf("barbell-bench-press", "seated-cable-row"), current().data.names())
        assertEquals("Moved to Hotel", log.lastChange?.text)
    }

    @Test
    fun oneMachineThatIsNotThereIsRememberedForNextTime() {
        val gym = gym("Example gym")
        start()
        val before = current()
        fun saved() = runBlocking { store.read { get(GYM, gym) } }!!.data
        act { log.notAtThisGym(before.id, before.data.exercises[1].id) { throw AssertionError("there is a swap") } }
        assertTrue(current().data.names()[1] != "seated-cable-row")
        assertEquals(listOf("std-seated-cable-row"), saved().missingExercises)
        assertEquals(emptyList<String>(), toKeep())
        act { log.undo() }
        assertTrue(current().data == before.data)
        assertEquals(emptyList<String>(), saved().missingExercises)
    }
}
