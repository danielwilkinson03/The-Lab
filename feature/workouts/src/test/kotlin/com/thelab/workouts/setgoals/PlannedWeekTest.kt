package com.thelab.workouts.setgoals

import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Muscle
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Program
import com.thelab.core.data.Routine
import com.thelab.core.data.SetGoal
import com.thelab.core.data.SetProgress
import com.thelab.core.data.SetType
import com.thelab.core.data.Standstill
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeekStart
import com.thelab.workouts.program.withWeekAdded
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class PlannedWeekTest {
    private val today = LocalDate.parse("2031-04-05")
    private var ids = 0

    private fun sets(count: Int, muscle: Muscle, tracking: Tracking = Tracking.WEIGHT_REPS, vararg more: SetType) = PlannedExercise(
        "planned-${ids++}", "example-lift", Exercise("Example", muscle, listOf(Muscle.FOREARMS), Equipment.CABLE, tracking),
        List(count) { PlannedSet() } + more.map { PlannedSet(it) },
    )

    private fun routine(name: String, vararg exercises: PlannedExercise, days: List<DayOfWeek> = emptyList(), week: Int? = null) =
        Routine("routine-${ids++}", name, exercises.toList(), days, week)

    private fun program(order: Program.Order, vararg routines: Routine, weeks: Int = 1) =
        Program(today, "program-1", "Example", order, routines.toList(), weeks, today.takeIf { weeks > 1 })

    private fun PlannedWeek.all() = muscles.associateWith { of(listOf(it)) }

    @Test
    fun onlyWorkingSetsForTheMainMuscleCount() {
        val push = routine("Push", sets(3, Muscle.CHEST, more = arrayOf(SetType.WARM_UP, SetType.DROP, SetType.REST_PAUSE)), sets(2, Muscle.QUADS, Tracking.DISTANCE_TIME), sets(2, Muscle.ABS, Tracking.TIME))
        assertEquals(mapOf(Muscle.CHEST to 3, Muscle.ABS to 2), program(Program.Order.NEXT_IN_LINE, push).plannedWeek(1, null).all())
    }

    @Test
    fun fixedDaysCountEachDayOfTheirWeek() {
        val program = program(
            Program.Order.WEEKDAYS,
            routine("Every week", sets(4, Muscle.CHEST), days = listOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)),
            routine("Week A", sets(3, Muscle.LATS), days = listOf(DayOfWeek.FRIDAY), week = 1),
            routine("Week B", sets(5, Muscle.LATS), days = listOf(DayOfWeek.FRIDAY), week = 2),
            routine("No day yet", sets(9, Muscle.ABS)),
            weeks = 2,
        )
        assertEquals(mapOf(Muscle.CHEST to 8, Muscle.LATS to 3), program.plannedWeek(1, 6).all())
        assertEquals(mapOf(Muscle.CHEST to 8, Muscle.LATS to 5), program.plannedWeek(2, null).all())
    }

    @Test
    fun aProgramInLineGoesAsFastAsTheOwnerTrains() {
        val program = program(
            Program.Order.NEXT_IN_LINE,
            routine("Push", sets(5, Muscle.CHEST)), routine("Pull", sets(4, Muscle.LATS), sets(4, Muscle.UPPER_BACK)), routine("Legs", sets(6, Muscle.QUADS)),
        )
        assertEquals("each once", listOf(5, 4, 6), program.plannedWeek(1, null).run { listOf(Muscle.CHEST, Muscle.LATS, Muscle.QUADS).map { of(listOf(it)) } })
        assertEquals("twice around", 10, program.plannedWeek(1, 6).of(listOf(Muscle.CHEST)))
        val four = program.plannedWeek(1, 4)
        assertEquals("6.7 sets", 7, four.of(listOf(Muscle.CHEST)))
        assertEquals("5.3 sets", 5, four.of(listOf(Muscle.LATS)))
        assertEquals("10.7 sets, added up before rounding", 11, four.of(listOf(Muscle.LATS, Muscle.UPPER_BACK)))
        assertEquals(emptyMap<Muscle, Int>(), program(Program.Order.NEXT_IN_LINE).plannedWeek(1, 4).all())
    }

    @Test
    fun aWrittenBlockCountsWeekByWeek() {
        val block = program(Program.Order.NEXT_IN_LINE, routine("Upper", sets(4, Muscle.CHEST)), routine("Lower", sets(4, Muscle.QUADS))).withWeekAdded(1, today, WeekStart.MONDAY, Standstill.NONE)
        assertEquals(4, block.routines.size)
        for (week in 1..2) assertEquals(mapOf(Muscle.CHEST to 4, Muscle.QUADS to 4), block.plannedWeek(week, 6).all())
    }

    @Test
    fun everyMuscleCanHaveAGoalOnce() {
        assertEquals(Muscle.entries.toSet(), AREAS.filter { it.size == 1 }.flatten().toSet())
        assertEquals(AREAS.size, AREAS.map { it.toSet() }.distinct().size)
        assertEquals(AREAS.size, AREAS.map { SetGoal(it, 1).label }.distinct().size)
    }

    @Test
    fun theReviewNamesWhatWasShortOrOver() {
        val back = SetGoal(Section.BACK.areas.first(), 16)
        val delts = SetGoal(listOf(Muscle.SIDE_DELTS), 12)
        val chest = SetGoal(listOf(Muscle.CHEST), 10)
        val week = listOf(SetProgress(back, 14), SetProgress(delts, 6), SetProgress(chest, 13))
        assertEquals("Short of your goal: Back 14 of 16, Side delts 6 of 12\nOver your goal: Chest 13 of 10", week.summary(going = false))
        assertEquals("Still to go: Back 14 of 16, Side delts 6 of 12\nOver your goal: Chest 13 of 10", week.summary(going = true))
        assertEquals("You reached every goal for weekly sets.", listOf(SetProgress(chest, 10)).summary(going = false))
        assertNull(emptyList<SetProgress>().summary(going = false))
        assertEquals(listOf("2 short", "6 short", "3 over"), week.map { it.verdict() })
        assertEquals("2 to go", week.first().verdict(going = true))
        assertEquals("Goal reached", SetProgress(chest, 10).verdict())
    }
}
