package com.thelab.workouts.session

import com.thelab.core.data.SetType
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.nextSet
import com.thelab.core.data.setsInOrder
import com.thelab.workouts.gym.loadsFor
import com.thelab.workouts.gym.usualEquipment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangesTest {
    private val bench = anExercise("bench", BENCH, aSet("b1", 80_000, 8), aSet("b2", 80_000, 8), aSet("b3", 90_000, 5))
    private val row = anExercise("row", ROW, aSet("r1", 60_000, 10), aSet("r2", 60_000, 10), superset = 1)
    private val pull = anExercise("pull", PULL_UP, aSet("w1", type = SetType.WARM_UP), aSet("p1", null, 5), aSet("d1", null, 3, type = SetType.DROP), aSet("p2", null, 5), superset = 1)
    private val workout = aWorkout(bench, row, pull)

    private fun Workout.order() = setsInOrder.map { (_, set) -> set.id.substringAfter('-').substringBefore('-') }
    private fun Workout.next() = nextSet?.second?.id?.substringAfter('-')?.substringBefore('-')
    private fun Workout.set(id: String) = exercises.flatMap { it.sets }.first { it.id == "set-$id-00" }
    private fun Workout.names() = exercises.map { it.id.removePrefix("exercise-") }

    @Test
    fun supersetsAreDoneInTurns() {
        assertEquals(listOf("b1", "b2", "b3", "w1", "r1", "p1", "d1", "r2", "p2"), workout.order())
    }

    @Test
    fun theNextSetGoesOnFromTheLastOneDone() {
        assertEquals("b1", workout.next())
        // The bench was taken, so the row came first.
        val rowFirst = workout.tick("set-r1-00", AT)
        assertEquals("the pull-up still has its warm-up to do", "w1", rowFirst.next())
        assertEquals("p1", rowFirst.removeSet("set-w1-00").next())
        val all = listOf("p1", "d1", "r2", "p2").foldIndexed(rowFirst) { i, now, id -> now.tick("set-$id-00", AT.plusMinutes(i + 1L)) }
        assertEquals("then what was skipped", "b1", all.next())
        assertNull(aWorkout().nextSet)
    }

    @Test
    fun warmUpsAddedDuringASupersetComeFirst() {
        val warmUp = aSet("w2", 20_000, 10, type = SetType.WARM_UP)
        val going = aWorkout(pull, row).tick("set-p1-00", AT)
        assertEquals("d1", going.next())
        val ready = going.tick("set-d1-00", AT.plusMinutes(1)).changeExercise("exercise-row") { it.copy(sets = listOf(warmUp) + it.sets) }
        assertEquals("w2", ready.next())
        assertEquals("r1", ready.tick("set-w2-00", AT.plusMinutes(2)).next())
    }

    @Test
    fun aDropSetIsAlwaysLighter() {
        val gym = usualEquipment("Example", WeightUnit.KG)
        fun drop(weightG: Long) = aWorkout(anExercise("bench", BENCH, aSet("b1", weightG, 8)))
            .addDrop("exercise-bench", loadsFor(gym, "made-up-bench-press", BENCH, WeightUnit.KG)).exercises[0].sets.last().weightG
        assertEquals(80_000L, drop(100_000))
        assertEquals(20_000L, drop(22_500))
        assertNull("nothing is lighter than the bar", drop(20_000))
    }

    @Test
    fun aSetWithoutNumbersIsNotTicked() {
        assertNull(workout.tick("set-w1-00", AT).set("w1").doneAt)
        assertEquals(AT, workout.tick("set-b1-00", AT).set("b1").doneAt)
        assertEquals("a second tap changes nothing", AT, workout.tick("set-b1-00", AT).tick("set-b1-00", AT.plusMinutes(1)).set("b1").doneAt)
        assertEquals("one that is gone is left alone", workout, workout.tick("set-zz-00", AT))
    }

    @Test
    fun aCorrectionLaterIsDatedWithTheWorkout() {
        assertEquals(AT, workout.copy(endedAt = AT).tick("set-b1-00", AT.plusDays(3)).set("b1").doneAt)
    }

    @Test
    fun aNewWeightCarriesOverToTheSetsThatHadTheSame() {
        val changed = workout.withNumbers("set-b1-00", SetNumbers(weightG = 82_500, reps = 7))
        assertEquals(listOf(82_500L, 82_500L, 90_000L), changed.exercises[0].sets.map { it.weightG })
        assertEquals("reps are for that set only", listOf(7L, 8L, 5L), changed.exercises[0].sets.map { it.reps })
        val later = workout.tick("set-b1-00", AT).withNumbers("set-b2-00", SetNumbers(weightG = 70_000, reps = 8))
        assertEquals("a set that was done never changes by itself", 80_000L, later.set("b1").weightG)
    }

    @Test
    fun swappingKeepsTheSetsThatWereDone() {
        val swapped = workout.tick("set-b1-00", AT).swap("exercise-bench", "made-up-new", ROW) { it }
        assertEquals(listOf("Bench press", "Cable row", "Cable row", "Pull-up"), swapped.exercises.map { it.exercise.name })
        assertEquals(1, swapped.exercises[0].sets.size)
        assertEquals("the other exercise's weights are gone", listOf(null, null), swapped.exercises[1].sets.map { it.weightG })
        val fresh = workout.swap("exercise-bench", "made-up-new", ROW) { it }
        assertEquals(listOf("bench", "row", "pull"), fresh.names())
        assertEquals("made-up-new", fresh.exercises[0].exerciseId)
    }

    @Test
    fun supersetsStayTogetherWhenMoved() {
        assertEquals(listOf("row", "pull", "bench"), workout.move("exercise-bench", down = true).names())
        assertEquals("within it first", listOf("bench", "pull", "row"), workout.move("exercise-row", down = true).names())
        assertEquals(listOf("row", "pull", "bench"), workout.move("exercise-row", down = false).names())
        assertTrue(!workout.canMove("exercise-bench", down = false))
        assertTrue(!workout.canMove("exercise-pull", down = true))
    }

    @Test
    fun supersetsCanBeMadeAndLeft() {
        val three = workout.joinNext("exercise-bench")
        assertEquals(1, three.exercises.map { it.superset }.distinct().size)
        val two = three.leaveSuperset("exercise-row")
        assertEquals(listOf("bench", "pull", "row"), two.names())
        assertEquals(listOf(false, false, true), two.exercises.map { it.superset == null })
        assertEquals("one alone is no superset", listOf(null, null), workout.removeExercise("exercise-row").exercises.map { it.superset })
    }

    @Test
    fun setsCanBeAddedAndRemoved() {
        val added = workout.addSet("exercise-bench")
        assertEquals(SetNumbers(90_000, 5), added.exercises[0].sets.last().numbers)
        val drop = workout.tick("set-b1-00", AT).addDrop("exercise-bench", loadsFor(null, "made-up-bench-press", BENCH, WeightUnit.KG)).exercises[0].sets
        assertEquals("right after the set that was done", SetType.DROP to 65_000L, drop[1].type to drop[1].weightG)
        assertEquals(SetType.WARM_UP, workout.addWarmUp("exercise-bench").exercises[0].sets.first().type)
        assertEquals(2, workout.removeSet("set-b1-00").exercises[0].sets.size)
    }
}
