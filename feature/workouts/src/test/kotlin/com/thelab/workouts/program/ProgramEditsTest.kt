package com.thelab.workouts.program

import com.thelab.core.data.ACTIVE_PROGRAM
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Program
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.Standstill
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.follow
import com.thelab.core.data.programs
import com.thelab.core.data.saveProgram
import com.thelab.core.data.tidy
import com.thelab.core.data.toGrams
import com.thelab.core.data.weekOn
import com.thelab.core.data.withWeekNow
import com.thelab.workouts.library.LibraryExercise
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class ProgramEditsTest {
    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val today = LocalDate.parse("2031-04-05")
    private val press = Exercise("Example press", Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    private val plank = Exercise("Example hold", Muscle.ABS, emptyList(), Equipment.BODYWEIGHT, Tracking.TIME)

    private fun planned(id: String, superset: Int? = null, sets: List<PlannedSet> = emptyList()) = PlannedExercise("planned-$id", "example-$id", press, sets, superset)

    private fun routine(vararg exercises: PlannedExercise, name: String = "Push A") = Routine("routine-$name".replace(" ", "-"), name, exercises.toList())

    private fun program(vararg routines: Routine) = Program(today, "program-1", "Example", Program.Order.NEXT_IN_LINE, routines.toList())

    private fun Routine.layout() = exercises.joinToString(" ") { it.id.removePrefix("planned-") + (it.superset ?: "") }

    @Test
    fun aChangeAddsAVersionAndKeepsTheOldOne() = runBlocking {
        val old = program(routine(planned("press")))
        store.edit { saveProgram(old, today) }
        store.edit { saveProgram(old, today.plusDays(9)) }
        assertEquals("saving without a change adds nothing", 1, store.read { all(PROGRAM) }.size)
        val new = old.copy(name = "Renamed")
        store.edit { saveProgram(new, today.plusDays(9)) }
        assertEquals("Example", store.read { programs(today.plusDays(8)) }.single().data.name)
        assertEquals("Renamed", store.read { programs(today.plusDays(9)) }.single().data.name)
        // The owner flew west, where it is still the day before.
        store.edit { saveProgram(new.copy(name = "Later"), today.plusDays(8)) }
        assertEquals("the last change always wins", "Later", store.read { programs(today.plusDays(9)) }.single().data.name)
    }

    @Test
    fun onePlannedExerciseCanBeChangedFromAWorkout() = runBlocking {
        store.edit { saveProgram(program(routine(planned("press"), planned("fly"))), today) }
        assertTrue(store.edit { changePlanned("program-1", "planned-fly", today) { it.copy(restS = 90) } })
        assertEquals(listOf(null, 90L), store.read { programs(today) }.single().data.routines.single().exercises.map { it.restS })
        assertTrue(store.edit { changePlanned("program-1", "planned-press", today) { null } })
        assertEquals("fly", store.read { programs(today) }.single().data.routines.single().layout())
        assertFalse(store.edit { changePlanned("program-1", "planned-press", today) { it } })
        assertFalse(store.edit { changePlanned("program-2", "planned-fly", today) { it } })
    }

    @Test
    fun followingTheSameProgramAgainAddsNothing() = runBlocking {
        for (id in listOf("program-1", "program-1", null, null, "program-2")) store.edit { follow(id, today) }
        assertEquals(listOf("program-1", null, "program-2"), store.read { all(ACTIVE_PROGRAM) }.map { it.data.programId })
    }

    @Test
    fun setsThatAreTheSameShareALine() {
        val top = PlannedSet(repsMin = 5, repsMax = 5, rirTenths = 10)
        val back = PlannedSet(repsMin = 8, repsMax = 12)
        val drop = PlannedSet(SetType.DROP, repsMin = 10, repsMax = 10)
        val sets = listOf(top, back, back, back, drop, back, drop)
        val blocks = sets.blocks()
        assertEquals(sets, blocks.flatMap { it.all })
        assertEquals(listOf(0, 1, 3), blocks.map { it.place })
        assertEquals(listOf("1 × 5 · 1 in reserve", "2 × 8–12", "2 × 8–12 + drop set 10"), blocks.map { it.text(WeightUnit.KG) })
        // A list can start with a drop set when the set before it was taken out.
        assertEquals(listOf(drop, back), listOf(drop, back).blocks().flatMap { it.all })
    }

    @Test
    fun everyWayOfWritingASetCanBeRead() {
        fun text(set: PlannedSet, unit: WeightUnit = WeightUnit.KG) = set.targetText(unit)
        assertEquals("5 or more reps · 85%", text(PlannedSet(repsMin = 5, percentTenths = 850)))
        assertEquals("up to 10 reps", text(PlannedSet(repsMax = 10)))
        assertEquals("1 rep · 61.25 kg", text(PlannedSet(repsMin = 1, repsMax = 1, weightG = 61_250)))
        assertEquals("8–12 reps · 1.5 in reserve", text(PlannedSet(repsMin = 12, repsMax = 8, rirTenths = 15)))
        assertEquals("40 m · 1:05", text(PlannedSet(distanceCm = 4_000, seconds = 65)))
        assertEquals("45 s", text(PlannedSet(seconds = 45)))
        assertEquals("", text(PlannedSet()))
        assertEquals("3 sets", SetBlock(3, listOf(PlannedSet()), 0).text(WeightUnit.KG))
        assertEquals("Warm-up 2 × 5 · 135 lb", SetBlock(2, listOf(PlannedSet(SetType.WARM_UP, 5, 5, weightG = WeightUnit.LB.toGrams(BigDecimal(135)))), 0).text(WeightUnit.LB))
    }

    @Test
    fun supersetsStayTogetherWhileTheOrderChanges() {
        val plain = routine(planned("a"), planned("b"), planned("c"), planned("d"))
        val linked = plain.withLink(1, true)
        assertEquals("a b1 c1 d", linked.layout())
        assertEquals("a b1 c1 d1", linked.withLink(2, true).layout())
        assertEquals("a b c1 d1", linked.withLink(2, true).withLink(1, false).layout())
        assertEquals("a1 b1 c2 d2", plain.withLink(0, true).withLink(2, true).layout())
        assertEquals("past a whole superset", "b1 c1 a d", linked.withExerciseMoved(0, down = true).layout())
        assertEquals("a d b1 c1", linked.withExerciseMoved(3, down = false).layout())
        assertEquals("inside it", "a c1 b1 d", linked.withExerciseMoved(1, down = true).layout())
        assertEquals("out of it, which ends it", "a b c d", linked.withExerciseMoved(1, down = false).layout())
        assertEquals("a c d", linked.without("planned-b").layout())
        assertEquals("a b c d", plain.withExerciseMoved(0, down = false).layout())
        assertEquals("the last one has no next", "a b c d", plain.withLink(3, true).layout())
    }

    @Test
    fun aCopyGetsTheNextLetterAndItsOwnIds() {
        val old = program(routine(planned("press")), routine(name = "Push B"), routine(name = "Legs"))
        val new = old.withCopyOf("routine-Push-A").withCopyOf("routine-Legs")
        assertEquals(listOf("Push A", "Push C", "Push B", "Legs", "Legs copy"), new.routines.map { it.name })
        assertEquals("example-press", new.routines[1].exercises.single().exerciseId)
        val ids = new.routines.map { it.id } + new.routines.flatMap { it.exercises }.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
        assertEquals("Workout A", program().withNewRoutine().routines.single().name)
        val copied = old.copied()
        assertTrue(copied.programId != old.programId && copied.routines.none { routine -> old.routines.any { it.id == routine.id } })
    }

    @Test
    fun weeksOfABlockInLineAreWrittenOut() {
        val one = program(routine(name = "Upper"), routine(name = "Lower"))
        val two = one.withWeekAdded(1, today, WeekStart.MONDAY, Standstill.NONE)
        assertEquals(listOf("Upper · week 1", "Lower · week 1", "Upper · week 2", "Lower · week 2"), two.routines.map { it.name })
        val three = two.withWeekAdded(1, today, WeekStart.MONDAY, Standstill.NONE)
        assertEquals(3, three.weeks)
        assertEquals(6, three.routines.size)
        assertEquals(two, three.withLastWeekRemoved(1, today, WeekStart.MONDAY, Standstill.NONE))
        assertEquals(one, two.withLastWeekRemoved(1, today, WeekStart.MONDAY, Standstill.NONE))
    }

    @Test
    fun weeksOnFixedDaysTakeTurnsAndKeepTheirPlace() {
        val monday = routine(name = "Upper").copy(weekdays = listOf(DayOfWeek.MONDAY))
        val one = program(monday).copy(order = Program.Order.WEEKDAYS)
        val two = one.withWeekAdded(1, today, WeekStart.MONDAY, Standstill.NONE)
        assertEquals(listOf(1, 2), two.routines.map { it.week })
        assertEquals(listOf(DayOfWeek.MONDAY), two.routines.last().weekdays)
        val later = today.plusWeeks(1)
        assertEquals(2, two.weekOn(later, WeekStart.MONDAY, Standstill.NONE))
        val three = two.withWeekAdded(2, later, WeekStart.MONDAY, Standstill.NONE)
        assertEquals("it is still the second week", 2, three.weekOn(later, WeekStart.MONDAY, Standstill.NONE))
        assertEquals(1, three.weekOn(later.plusWeeks(2), WeekStart.MONDAY, Standstill.NONE))
        assertEquals(1, three.withWeekNow(1, later, WeekStart.MONDAY, Standstill.NONE).weekOn(later, WeekStart.MONDAY, Standstill.NONE))
        assertEquals(one, three.withLastWeekRemoved(2, later, WeekStart.MONDAY, Standstill.NONE).withLastWeekRemoved(2, later, WeekStart.MONDAY, Standstill.NONE))
    }

    @Test
    fun onlyWhatFitsTheOrderIsSaved() = runBlocking {
        val fixed = program(routine().copy(name = " ", weekdays = listOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY), note = " "))
            .copy(order = Program.Order.WEEKDAYS).withWeekAdded(1, today, WeekStart.MONDAY, Standstill.NONE)
        val inLine = fixed.copy(order = Program.Order.NEXT_IN_LINE)
        store.edit { saveProgram(inLine, today) }
        val saved = store.read { all(PROGRAM) }.single().data
        assertEquals(1, saved.cycleWeeks)
        assertNull(saved.cycleStart)
        assertTrue(saved.routines.all { it.week == null && it.weekdays.isEmpty() && it.note == null })
        assertEquals(listOf("Workout 1", "Workout 2"), saved.routines.map { it.name })
        assertEquals(listOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), fixed.tidy().routines.first().weekdays)
    }

    @Test
    fun anExerciseStartsWithTheSetsItHasElsewhere() {
        val sets = List(5) { PlannedSet(repsMin = 5, repsMax = 5) }
        val old = program(routine(planned("press", sets = sets)), routine(name = "Push B"))
        fun added(id: String, exercise: Exercise) = old.withExerciseAdded("routine-Push-B", LibraryExercise(id, exercise, LibraryExercise.Origin.APP)).routines.last().exercises.single()
        assertEquals(sets, added("example-press", press).sets)
        assertEquals(List(3) { PlannedSet(repsMin = 8, repsMax = 12) }, added("example-new", press).sets)
        assertEquals("nothing is made up for a hold", List(3) { PlannedSet() }, added("example-hold", plank).sets)
        val swapped = old.routines.first().exercises.single().swapped(LibraryExercise("example-hold", plank, LibraryExercise.Origin.APP))
        assertEquals("planned-press", swapped.id)
        assertEquals(List(3) { PlannedSet() }, swapped.sets)
    }
}
