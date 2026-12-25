package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.DayOfWeek
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class LighterWeeksTest {
    private val store = LabStore(app)
    private val monday = day("2031-04-07")
    private val goal = PlannedSet(repsMin = 8, repsMax = 12)

    private fun <T> read(block: Reader.() -> T): T = runBlocking { store.read(block) }
    private fun edit(block: Editor.() -> Unit) = runBlocking { store.edit(block) }

    /** One exercise with sets of [reps] at [kg]. */
    private fun lift(name: String, kg: Double, vararg reps: Long, plan: PlannedSet? = goal, place: String = "planned-$name", tracking: Tracking = Tracking.WEIGHT_REPS) = WorkoutExercise(
        "exercise-$place", place, "example-$name", Exercise(name, Muscle.CHEST, emptyList(), Equipment.BARBELL, tracking), null, null, null,
        reps.mapIndexed { i, n -> WorkoutSet("set-$place-$i", SetType.WORKING, plan, AT, (kg * 1000).toLong(), n, null, null, null) },
    )

    private fun workout(on: LocalDate, vararg lifts: WorkoutExercise, routine: String? = null, ended: Boolean = true, gym: String? = null) = Workout(
        on, on.atTime(18, 0).atOffset(AT.offset), on.atTime(19, 0).atOffset(AT.offset).takeIf { ended }, "Example", "program-1".takeIf { routine != null },
        routine, gym, null, lifts.toList(),
    )

    /** One workout a week with these lifts, the last one yesterday. */
    private fun weekly(vararg weeks: List<WorkoutExercise>, gyms: List<String?> = weeks.map { null }) = edit {
        weeks.forEachIndexed { i, lifts -> add(WORKOUT, workout(monday.minusDays(1 + 7L * (weeks.size - 1 - i)), *lifts.toTypedArray(), gym = gyms[i])) }
    }

    /** The same weeks for one lift, on an empty phone. */
    private fun oneLift(vararg weeks: WorkoutExercise): LiftCheck {
        edit { all(WORKOUT).forEach { delete(WORKOUT, it.id) } }
        weekly(*weeks.map { listOf(it) }.toTypedArray())
        return read { checkLifts(monday) }
    }

    @Test
    fun severalLiftsGoingDownTogetherSuggestALighterWeek() {
        weekly(
            listOf(lift("Bench", 80.0, 10, 9, 9), lift("Squat", 100.0, 9, 9), lift("Row", 60.0, 11, 10), lift("Curl", 15.0, 9, 9)),
            listOf(lift("Bench", 80.0, 9, 9, 9), lift("Squat", 100.0, 9, 9), lift("Row", 60.0, 10, 10), lift("Curl", 15.0, 10, 9)),
            listOf(lift("Bench", 80.0, 9, 8, 8), lift("Squat", 97.5, 9, 9), lift("Row", 60.0, 10, 9), lift("Curl", 15.0, 10, 10)),
        )
        val check = read { checkLifts(monday) }
        assertEquals(setOf("Bench", "Squat", "Row"), check.stuck.map { it.name }.toSet())
        assertEquals(4, check.compared)
        assertTrue(check.suggestsLighterWeek)
        val bench = check.stuck.single { it.name == "Bench" }
        assertEquals(3, bench.workouts)
        assertTrue(bench.dropped)
        assertEquals(listOf(9L, 8L, 8L), bench.now.map { it.reps })
        assertEquals(listOf(10L, 9L, 9L) to monday.minusDays(15), bench.before.map { it.reps } to bench.beforeOn)
        assertFalse("too long ago to say anything about now", read { checkLifts(monday.plusDays(20)) }.suggestsLighterWeek)
    }

    @Test
    fun daysMadeEasierAreNotDrops() {
        fun day(reps: Long) = listOf("Bench", "Squat", "Row").map { lift(it, 80.0, reps, reps) }.toTypedArray()
        fun check(easier: Boolean): LiftCheck {
            edit {
                all(WORKOUT).forEach { delete(WORKOUT, it.id) }
                add(WORKOUT, workout(monday.minusDays(13), *day(9)))
                add(WORKOUT, workout(monday.minusDays(10), *day(10)))
                add(WORKOUT, workout(monday.minusDays(7), *day(11)))
                add(WORKOUT, workout(monday.minusDays(4), *day(9)).copy(easier = easier))
                add(WORKOUT, workout(monday.minusDays(1), *day(8)).copy(easier = easier))
            }
            return read { checkLifts(monday) }
        }
        assertTrue(check(easier = false).suggestsLighterWeek)
        assertEquals(0 to 3, check(easier = true).let { it.stuck.size to it.compared })
    }

    @Test
    fun oneOrTwoStuckLiftsAreNotEnough() {
        val stuck = listOf(lift("Bench", 80.0, 9, 9), lift("Squat", 100.0, 9, 9))
        fun fine(reps: Long) = (1..5).map { lift("Lift $it".replace(' ', '-'), 20.0, reps, reps) }
        weekly(stuck + fine(8), stuck + fine(9), stuck + fine(10), stuck + fine(11))
        val check = read { checkLifts(monday) }
        assertEquals(2 to 7, check.stuck.size to check.compared)
        assertFalse(check.suggestsLighterWeek)
        assertFalse("3 of 7 is not most of them", check.copy(stuck = check.stuck + check.stuck.first()).suggestsLighterWeek)
    }

    @Test
    fun standingStillTakesLongerToTellThanGoingDown() {
        val same = lift("Bench", 80.0, 9, 9, 9)
        assertEquals(0, oneLift(same, same, same).stuck.size)
        val stuck = oneLift(same, same, same, same).stuck.single()
        assertEquals(false to 4, stuck.dropped to stuck.workouts)
    }

    @Test
    fun theUsualWaysToProgressAreNotBeingStuck() {
        assertEquals("fewer reps right after more weight", 0, oneLift(lift("A", 80.0, 12, 12), lift("A", 82.5, 9, 8), lift("A", 82.5, 9, 9), lift("A", 85.0, 8, 7)).stuck.size)
        assertEquals("holding on to all the reps", 0, oneLift(*Array(4) { lift("A", 80.0, 12, 12) }).stuck.size)
        assertEquals("a skipped last set", 0, oneLift(lift("A", 80.0, 9, 9, 9), lift("A", 80.0, 10, 9, 9), lift("A", 80.0, 11, 9)).stuck.size)
        assertEquals("one bad day", 0, oneLift(lift("A", 80.0, 10, 9), lift("A", 80.0, 11, 10), lift("A", 80.0, 8, 8)).stuck.size)
        assertEquals("coming back up", 0, oneLift(lift("A", 80.0, 10, 9), lift("A", 80.0, 9, 9), lift("A", 72.5, 9, 9), lift("A", 72.5, 10, 9)).stuck.size)
        assertEquals("much lighter on purpose", 0, oneLift(lift("A", 80.0, 10, 9), lift("A", 80.0, 10, 9), lift("A", 60.0, 8, 8)).compared)
        val fixed = PlannedSet(repsMin = 5, repsMax = 5, percentTenths = 750)
        assertEquals("the program names a lower weight", 0, oneLift(lift("A", 90.0, 5, 5, plan = fixed), lift("A", 85.0, 5, 5, plan = fixed), lift("A", 80.0, 5, 5, plan = fixed)).stuck.size)
        val other = PlannedSet(repsMin = 4, repsMax = 6)
        assertEquals("another goal starts over", 0, oneLift(lift("A", 80.0, 9, 9), lift("A", 80.0, 9, 8), lift("A", 80.0, 5, 5, plan = other)).compared)
    }

    @Test
    fun differentPlacesAndGymsAreNotCompared() {
        val heavy = { reps: Long -> lift("Bench", 90.0, reps, reps, place = "plan-heavy") }
        val light = { reps: Long -> lift("Bench", 60.0, reps, reps, place = "plan-light") }
        weekly(listOf(heavy(10), light(8)), listOf(heavy(9), light(9)), listOf(heavy(8), light(10)))
        val check = read { checkLifts(monday) }
        assertEquals("going up in one place is enough", 0 to 1, check.stuck.size to check.compared)
        edit { all(WORKOUT).forEach { delete(WORKOUT, it.id) } }
        weekly(listOf(heavy(10)), listOf(heavy(9)), listOf(heavy(8)), gyms = listOf("gym-home", "gym-away", "gym-home"))
        assertEquals(0, read { checkLifts(monday) }.compared)
        assertEquals("a plank has no reps", 0, oneLift(*Array(4) { lift("Plank", 0.0, 9, tracking = Tracking.TIME) }).compared)
    }

    @Test
    fun aLighterWeekStartsTheCheckOver() {
        val lifts = { reps: Long -> listOf("A", "B", "C").map { lift(it, 80.0, reps, reps) } }
        weekly(lifts(11), lifts(10), lifts(9), lifts(9))
        assertTrue(read { checkLifts(monday) }.suggestsLighterWeek)
        edit { add(LIGHTER_WEEK, LighterWeek(monday.minusDays(12), monday.minusDays(6))) }
        assertEquals(0, read { checkLifts(monday) }.compared)
        assertEquals(0, read { checkLifts(monday.minusDays(8)) }.compared)
    }

    private fun stalled(vararg weeks: WorkoutExercise): List<StuckLift> {
        oneLift(*weeks)
        return read { stalledLifts(monday) }
    }

    @Test
    fun aLiftIsStalledWhenItHasNotBeatenItsBestForWeeks() {
        fun at(kg: Double, vararg reps: Long) = lift("A", kg, *reps)
        val upAndDown = stalled(at(80.0, 9, 9), at(80.0, 10, 9), at(80.0, 9, 8), at(80.0, 9, 9), at(80.0, 10, 9)).single()
        assertEquals("as good as the best, but no better", listOf(10L, 9L) to false, upAndDown.before.map { it.reps } to upAndDown.dropped)
        assertEquals(monday.minusDays(22) to 4, upAndDown.beforeOn to upAndDown.workouts)
        assertEquals("planned-A", upAndDown.planId)
        assertTrue("worse than the best", stalled(at(80.0, 10, 9), at(80.0, 9, 9), at(80.0, 9, 8), at(80.0, 9, 9)).single().dropped)
        assertEquals("back at the weight it failed at", 1, stalled(at(80.0, 9, 8), at(80.0, 8, 8), at(75.0, 9, 9), at(77.5, 9, 9), at(80.0, 8, 8)).size)

        assertEquals("too soon to tell", 0, stalled(at(80.0, 10, 9), at(80.0, 9, 9), at(80.0, 9, 8)).size)
        assertEquals("better last time", 0, stalled(at(80.0, 9, 9), at(80.0, 9, 9), at(80.0, 9, 8), at(80.0, 9, 9), at(80.0, 10, 9)).size)
        assertEquals("just backed off", 0, stalled(at(80.0, 9, 8), at(80.0, 9, 8), at(80.0, 8, 8), at(75.0, 9, 9)).size)
        assertEquals("building up again", 0, stalled(at(80.0, 9, 8), at(80.0, 8, 8), at(75.0, 8, 8), at(75.0, 9, 9)).size)
        assertEquals(1, stalled(*Array(5) { at(80.0, 9, 9) }).size)
        edit { all(WORKOUT).forEach { change(WORKOUT, it.id, it.data.copy(easier = it.data.day < monday.minusDays(8))) } }
        assertEquals("easier days say nothing", 0, read { stalledLifts(monday) }.size)
        assertEquals("holding on to all the reps", 0, stalled(*Array(5) { at(80.0, 12, 12) }).size)
    }

    @Test
    fun aLiftThatMovesInOnePlaceIsNotStalled() {
        val same = lift("Bench", 90.0, 9, 9, place = "plan-heavy")
        val light = { reps: Long -> lift("Bench", 60.0, reps, reps, place = "plan-light") }
        weekly(listOf(same, light(8)), listOf(same, light(9)), listOf(same, light(10)), listOf(same, light(11)))
        assertEquals(0, read { stalledLifts(monday) }.size)
        edit { all(WORKOUT).forEach { delete(WORKOUT, it.id) } }
        weekly(*Array(4) { listOf(same, light(9)) })
        assertEquals(setOf("plan-heavy", "plan-light"), read { stalledLifts(monday) }.map { it.planId }.toSet())
        edit { add(LIGHTER_WEEK, LighterWeek(monday.minusDays(12), monday.minusDays(6))) }
        assertEquals("a lighter week starts it over", 0, read { stalledLifts(monday) }.size)
    }

    @Test
    fun onlyOneIsPlannedAtATimeAndUsedDaysAreKept() {
        edit { planLighterWeek(monday.minusDays(1), monday) }
        assertNull("never in the past", read { lighterWeek(monday) })
        edit {
            planLighterWeek(monday.plusDays(7), monday)
            planLighterWeek(monday, monday)
        }
        assertEquals(LighterWeek(monday.plusDays(7), monday.plusDays(13)), read { lighterWeeks() }.single())
        assertFalse(read { isLighter(monday) })
        edit { endLighterWeek(monday) }
        assertEquals("called off before it started", 0, read { lighterWeeks() }.size)

        edit {
            planLighterWeek(monday, monday)
            add(WORKOUT, workout(monday.plusDays(1), lift("A", 80.0, 8)))
        }
        assertEquals(listOf(true, true, false), read { listOf(monday, monday.plusDays(6), monday.plusDays(7)).map { isLighter(it) } })
        edit { endLighterWeek(monday.plusDays(3)) }
        assertEquals("up to the last day it was used", LighterWeek(monday, monday.plusDays(1)), read { lighterWeeks() }.single())
        assertNull(read { lighterWeek(monday.plusDays(3)) })
        edit { planLighterWeek(monday.plusDays(3), monday.plusDays(3)) }
        assertEquals(2, read { lighterWeeks() }.size)
    }

    @Test
    fun theNextInLineGoesOnFromBeforeIt() {
        val routines = listOf("routine-a", "routine-b", "routine-c").map { Routine(it, it, emptyList()) }
        val done = { on: LocalDate, routine: String -> workout(on, lift("A", 80.0, 8), routine = routine) }
        edit {
            addVersion(PROGRAM, Program(monday.minusDays(30), "program-1", "Example", Program.Order.NEXT_IN_LINE, routines))
            addVersion(ACTIVE_PROGRAM, ActiveProgram(monday.minusDays(30), "program-1"))
            add(WORKOUT, done(monday.minusDays(2), "routine-a"))
            planLighterWeek(monday, monday)
            add(WORKOUT, done(monday, "routine-b"))
        }
        fun next(on: LocalDate) = read { routinesFor(on) }.single().id
        assertEquals("it goes round as usual during the week", "routine-c", next(monday.plusDays(2)))
        edit { add(WORKOUT, done(monday.plusDays(2), "routine-c")) }
        assertEquals("routine-a", next(monday.plusDays(6)))
        assertEquals("and then picks up where it was", "routine-b", next(monday.plusDays(7)))
        edit { add(WORKOUT, done(monday.plusDays(7), "routine-b")) }
        assertEquals("routine-c", next(monday.plusDays(8)))
    }

    @Test
    fun aCycleOfWeeksStandsStill() {
        val weeks = (1..3).map { Routine("routine-$it", "Week $it", emptyList(), listOf(DayOfWeek.MONDAY), it) }
        val program = Program(monday, "program-1", "Example", Program.Order.WEEKDAYS, weeks, cycleWeeks = 3, cycleStart = monday)
        edit {
            set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.MONDAY))
            addVersion(PROGRAM, program)
            addVersion(ACTIVE_PROGRAM, ActiveProgram(monday, "program-1"))
            planLighterWeek(monday.plusWeeks(1), monday)
        }
        val planned = (0L..5L).map { week -> read { routinesFor(monday.plusWeeks(week)) }.single().id.last() }.joinToString("")
        assertEquals("the second week comes back in full", "122312", planned)
        val lighter = read { lighterWeeks() }
        for (week in 1..3) for (later in 0L..5L) {
            val on = monday.plusWeeks(later).plusDays(2)
            assertEquals(week, program.withWeekNow(week, on, WeekStart.MONDAY, Standstill(lighter, emptyList())).weekOn(on, WeekStart.MONDAY, Standstill(lighter, emptyList())))
        }
        val early = lighter.map { it.copy(lastDay = it.day.plusDays(3)) }
        assertEquals("one that was ended early moves nothing", 3, program.weekOn(monday.plusWeeks(2), WeekStart.MONDAY, Standstill(early, emptyList())))
        assertEquals("one from before the cycle doesn't count", 2, program.copy(cycleStart = monday.plusWeeks(2)).weekOn(monday.plusWeeks(3), WeekStart.MONDAY, Standstill(lighter, emptyList())))
    }
}
