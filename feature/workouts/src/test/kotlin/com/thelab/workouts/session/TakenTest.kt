package com.thelab.workouts.session

import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.GYM
import com.thelab.core.data.Gym
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.workouts.gym.usualEquipment
import com.thelab.workouts.library.ExerciseLibrary
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** What happens when a machine is taken, with the app's own exercise list. */
@RunWith(RobolectricTestRunner::class)
class TakenTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val library = ExerciseLibrary.of(app)
    private val today = AT.toLocalDate()

    private fun std(name: String, vararg sets: WorkoutSet, superset: Int? = null): WorkoutExercise =
        WorkoutExercise("exercise-$name", "plan-$name-00", "std-$name", library.original("std-$name")!!, superset, null, null, sets.toList())

    private fun open(name: String) = std(name, aSet("$name-1", plan = EIGHT_TO_TWELVE), aSet("$name-2", plan = EIGHT_TO_TWELVE))

    private fun around(workout: Workout, name: String, vararg taken: String) = runBlocking {
        store.read { wayAround(workout, "exercise-$name", taken.toSet(), library, today) }
    }

    private fun swaps(workout: Workout, name: String) = runBlocking {
        store.read { swapsFor(workout.exercises.first { it.id == "exercise-$name" }, workout, library.all(this, today), today) }
    }.map { it.id.removePrefix("std-") }

    /** Did these exercises [daysAgo], one set each. */
    private fun did(vararg names: String, daysAgo: Long = 3, gymId: String? = null, weightG: Long = 50_000) = runBlocking {
        val at = AT.minusDays(daysAgo)
        store.edit {
            set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY))
            add(WORKOUT, aWorkout(*names.map { std(it, aSet("$it-$daysAgo", weightG, 10, at)) }.toTypedArray(), at = at, endedAt = at.plusHours(1)).copy(gymId = gymId))
        }
    }

    private fun gym(change: (Gym) -> Gym = { it }) = runBlocking { store.edit { add(GYM, change(usualEquipment("Example gym", WeightUnit.KG))) } }

    private fun Workout.names() = exercises.map { it.exerciseId.removePrefix("std-") }

    @Test
    fun somethingElseGoesFirstWhenItLeavesTheMusclesFresh() {
        // Triceps would be tired for the bench press.
        val workout = aWorkout(open("barbell-bench-press"), open("triceps-pushdown"), open("leg-extension"))
        val way = around(workout, "barbell-bench-press")!!
        assertEquals(listOf("leg-extension", "barbell-bench-press", "triceps-pushdown"), way.workout.names())
        assertEquals("only the order changes", workout.exercises.toSet(), way.workout.exercises.toSet())
        assertEquals("Leg extension first. Barbell bench press comes after.", way.text)
    }

    @Test
    fun theSecondTimeItIsSwapped() {
        did("dumbbell-bench-press")
        val workout = aWorkout(open("barbell-bench-press"), open("leg-extension"))
        val way = around(workout, "barbell-bench-press", "std-barbell-bench-press")!!
        assertEquals(listOf("dumbbell-bench-press", "leg-extension"), way.workout.names())
        assertEquals("plan-barbell-bench-press-00", way.workout.exercises[0].planId)
        assertEquals(listOf(50_000L, 50_000L), way.workout.exercises[0].sets.map { it.weightG })
    }

    @Test
    fun setsThatWereDoneStayAndTheRestIsSwapped() {
        did("dumbbell-bench-press")
        val started = std("barbell-bench-press", aSet("one", 80_000, 10, AT), aSet("two", 80_000, 10))
        val way = around(aWorkout(started, open("leg-extension")), "barbell-bench-press")!!
        assertEquals(listOf("barbell-bench-press", "dumbbell-bench-press", "leg-extension"), way.workout.names())
        assertEquals(listOf(started.sets[0]), way.workout.exercises[0].sets)
        assertEquals(1, way.workout.exercises[1].sets.size)
    }

    @Test
    fun anExerciseOfASupersetIsSwappedInPlace() {
        val row = open("seated-cable-row").copy(superset = 1)
        val raise = open("dumbbell-lateral-raise").copy(superset = 1)
        val way = around(aWorkout(row, raise, open("leg-extension")), "seated-cable-row")!!
        assertEquals(listOf("dumbbell-lateral-raise", "leg-extension"), way.workout.names().drop(1))
        assertEquals(listOf(1, 1, null), way.workout.exercises.map { it.superset })
    }

    @Test
    fun whatWasTakenBeforeIsNotSuggestedAgain() {
        did("dumbbell-bench-press")
        val workout = aWorkout(open("dumbbell-bench-press"))
        val way = around(workout, "dumbbell-bench-press", "std-barbell-bench-press")!!
        assertFalse(way.workout.exercises[0].exercise.equipment in setOf(Equipment.BARBELL, Equipment.DUMBBELL))
    }

    @Test
    fun theMostDoneComesFirstAndMovesTheSameWay() {
        did("seal-row", "machine-row")
        did("machine-row", daysAgo = 5)
        val found = swaps(aWorkout(open("seated-cable-row")), "seated-cable-row")
        assertEquals(listOf("machine-row", "seal-row"), found.take(2))
        // The most common one after that, on other equipment than the cable that is taken.
        assertEquals("dumbbell-row", found[2])
        assertTrue(found.indexOf("wide-grip-seated-cable-row") > found.indexOf("kettlebell-row"))
        val press = swaps(aWorkout(open("machine-chest-press")), "machine-chest-press")
        assertFalse("a fly is no press", "dumbbell-fly" in press)
        assertFalse("already in this workout", "machine-chest-press" in press)
    }

    @Test
    fun theOwnersOwnExerciseNeedsNoHelpingMuscles() {
        did("seal-row")
        val workout = aWorkout(anExercise("own", ROW, aSet("1")))
        assertEquals("seal-row", swaps(workout, "own").first())
    }

    @Test
    fun theGymDecidesWhatIsPossible() {
        val id = gym { it.copy(dumbbellsG = emptyList(), bars = it.bars.filter { bar -> bar.equipment == Equipment.BARBELL }) }
        val here = aWorkout(open("machine-chest-press")).copy(gymId = id)
        val found = swaps(here, "machine-chest-press")
        assertTrue(found.none { "dumbbell" in it || "smith" in it })
        assertEquals("barbell-bench-press", found.first())
        // Done elsewhere says nothing about the machines here.
        did("plate-loaded-chest-press", gymId = "another-gym")
        assertEquals("barbell-bench-press", swaps(here, "machine-chest-press").first())
        did("plate-loaded-chest-press", gymId = id, daysAgo = 4)
        assertEquals("plate-loaded-chest-press", swaps(here, "machine-chest-press").first())
    }

    @Test
    fun aTimedExerciseIsSwappedForAnotherTimedOne() {
        val plank = open("plank")
        val all = runBlocking { store.read { swapsFor(plank, aWorkout(plank), library.all(this, today), today) } }
        assertTrue(all.isNotEmpty() && all.all { it.exercise.tracking == Tracking.TIME && it.exercise.mainMuscle == Muscle.ABS })
    }

    @Test
    fun warmUpsAreWorkedOutForTheNewWeight() {
        did("barbell-row", weightG = 100_000)
        val id = gym()
        val warm = aSet("warm", 20_000, 5, type = SetType.WARM_UP)
        val workout = aWorkout(std("seated-cable-row", warm, aSet("work", 60_000, 10, plan = EIGHT_TO_TWELVE))).copy(gymId = id)
        val sets = around(workout, "seated-cable-row")!!.workout.exercises[0].sets
        assertEquals(1, sets.count { it.type == SetType.WORKING })
        assertTrue(sets.count { it.type == SetType.WARM_UP } > 1)
        assertTrue(sets.all { it.weightG != null })
    }

    @Test
    fun nothingIsMadeUpWhenNothingFits() {
        val odd = Exercise("Example hold", Muscle.NECK, emptyList(), Equipment.OTHER, Tracking.DISTANCE_TIME)
        assertNull(around(aWorkout(anExercise("odd", odd, aSet("1"))), "odd"))
    }

    @Test
    fun whatWasTakenBelongsToOneWorkout() {
        val taken = TakenToday(app)
        taken.add("workout-1", "std-pull-up")
        taken.add("workout-1", "std-chin-up")
        assertEquals(setOf("std-pull-up", "std-chin-up"), TakenToday(app).of("workout-1"))
        assertEquals(emptySet<String>(), taken.of("workout-2"))
        taken.add("workout-2", "std-dip")
        assertEquals(setOf("std-dip"), taken.of("workout-2"))
    }

    @Test
    fun anotherCardioMachineTakesOverTheTimeButNothingElse() {
        val plan = PlannedSet(seconds = 1_200, distanceCm = 322_000, inclineTenths = 30)
        val workout = aWorkout(std("treadmill-run", aSet("1", plan = plan)))
        val options = swaps(workout, "treadmill-run")
        assertTrue(options.toString(), "exercise-bike" in options && "rowing-machine" in options)
        assertTrue("only cardio", options.all { library.original("std-$it")!!.cardio })
        val set = around(workout, "treadmill-run")!!.workout.exercises.single().sets.single()
        assertEquals(PlannedSet(seconds = 1_200), set.plan)
        assertTrue("a leg exercise is never swapped for a bike", swaps(aWorkout(open("leg-extension")), "leg-extension").none { library.original("std-$it")!!.cardio })
    }
}
