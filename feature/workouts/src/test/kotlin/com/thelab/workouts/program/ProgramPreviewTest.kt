package com.thelab.workouts.program

import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Muscle
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Program
import com.thelab.core.data.Progression
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** The owner approves by this, so nothing that changes may be missing. */
class ProgramPreviewTest {
    private fun planned(name: String) = PlannedExercise(
        "plan-$name", "made-up-$name", Exercise(name, Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS),
        List(3) { PlannedSet(SetType.WORKING, repsMin = 8, repsMax = 12) },
    )

    private val bench = planned("Bench")
    private val row = planned("Row")
    private val squat = planned("Squat")
    private val old = program(listOf(bench, row), listOf(squat))

    private fun program(vararg routines: List<PlannedExercise>) = Program(
        LocalDate.parse("2031-04-05"), "made-up-program", "Mine", Program.Order.NEXT_IN_LINE,
        routines.mapIndexed { i, exercises -> Routine("made-up-day-$i", "Day ${i + 1}", exercises) },
    )

    private fun changes(new: Program) = differences(new, old, WeightUnit.LB)

    private fun RoutineDifference.order() = lines.singleOrNull { it.label == "Order" }?.let { it.before to it.after }

    @Test
    fun theSameProgramShowsNoChange() {
        assertTrue(changes(old).all { routine -> routine.lines.isEmpty() && routine.exercises.none { it.isChange } })
    }

    @Test
    fun aNewOrderIsShown() {
        assertEquals("Bench, Row" to "Row, Bench", changes(program(listOf(row, bench), listOf(squat)))[0].order())
        assertEquals("one put first", "Bench, Row" to "Dip, Bench, Row", changes(program(listOf(planned("Dip"), bench, row), listOf(squat)))[0].order())
        assertEquals("one added at the end speaks for itself", null, changes(program(listOf(bench, row, planned("Dip")), listOf(squat)))[0].order())
        assertEquals("one taken out too", null, changes(program(listOf(row), listOf(squat)))[0].order())
    }

    @Test
    fun movingToAnotherRoutineIsNotRemovingAndAdding() {
        val (first, second) = changes(program(listOf(bench), listOf(squat, row)))
        assertEquals(listOf(bench), first.exercises.map { it.new })
        assertEquals("Day 1", second.exercises.single { it.new == row }.movedFrom)
        assertTrue(second.exercises.single { it.new == row }.isChange)
    }

    @Test
    fun everyFieldOfAnExerciseIsCompared() {
        fun changed(new: PlannedExercise) = changes(program(listOf(new, row), listOf(squat)))[0].exercises[0].lines.filter { it.isChange }.map { it.label }
        assertEquals(listOf("Exercise"), changed(bench.copy(exerciseId = "made-up-Dip", exercise = planned("Dip").exercise)))
        assertEquals(listOf("Sets"), changed(bench.copy(sets = bench.sets.map { it.copy(type = SetType.WARM_UP) })))
        assertEquals(listOf("Rest"), changed(bench.copy(restS = 90)))
        assertEquals(listOf("Next weights"), changed(bench.copy(progression = Progression())))
        val paired = changes(program(listOf(bench.copy(superset = 1), row.copy(superset = 1)), listOf(squat)))[0].exercises
        assertEquals(listOf("with Row", "with Bench"), paired.map { e -> e.lines.single { it.isChange }.after })
    }
}
