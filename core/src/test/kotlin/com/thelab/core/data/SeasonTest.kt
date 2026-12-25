package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class SeasonTest {
    private val store = LabStore(app)
    private val today = day("2031-04-06")
    private val nutrients = nutrientsFor(2_700_000, 160, 80)

    private fun <T> read(block: Reader.() -> T): T = runBlocking { store.read(block) }

    private fun <T> edit(block: Editor.() -> T): T = runBlocking { store.edit(block) }

    private fun Editor.plan(from: String, phase: Goal.Phase, pace: Long, goalWeight: Long? = null, program: String? = null, replaces: LocalDate? = null, on: LocalDate = today) =
        startPhase(Goal(day(from), phase, pace, goalWeight), Targets(day(from), nutrients, null, null), on, program, replaces)

    private fun Editor.weigh(on: String, grams: Long) = add(WEIGH_IN, WeighIn(day(on), day(on).atTime(7, 0).atOffset(ZoneOffset.UTC), grams))

    private fun followed(on: String) = read { inForce(ACTIVE_PROGRAM, day(on))?.data?.programId }

    @Test
    fun expectedWeightsAddUpOverTheWholePlan() {
        edit {
            weigh("2031-04-06", 80_000)
            plan("2031-04-06", Goal.Phase.BULK, 200)
            plan("2031-05-04", Goal.Phase.MAINTAIN, 0)
            plan("2031-05-18", Goal.Phase.CUT, -400, 79_000)
        }
        val season = read { season(today) }
        assertEquals(listOf(day("2031-05-03"), day("2031-05-17"), null), season.ahead.map { it.until })
        assertEquals(listOf(80_000L, 80_800L, 80_800L), season.ahead.map { it.startWeightG })
        assertEquals(listOf(80_800L, 80_800L, null), season.ahead.map { it.endWeightG })
        // 1.8 kg at 0.4 a week is 4.5 weeks, or 31.5 days.
        assertEquals(day("2031-05-18").plusDays(32), season.planned.last().reachesGoalOn)
        assertEquals(season.planned.last().reachesGoalOn, season.nextStart())
        assertEquals(80_000L, season.expectedOn(today))
        assertEquals(80_029L, season.expectedOn(today.plusDays(1)))
        assertEquals(80_400L, season.expectedOn(day("2031-06-01").minusDays(7)))
        assertEquals("leaving one out leaves out what it would do", 82_000L, read { season(today, without = day("2031-05-04")) }.let { it.expectedOn(day("2031-05-18"))!! + 800 })
    }

    @Test
    fun aNewPaceIsTheSameBlockAndPastBlocksShowWhatHappened() {
        edit {
            weigh("2031-01-05", 82_000)
            weigh("2031-02-01", 79_000)
            for ((from, phase, pace) in listOf(Triple("2031-01-05", Goal.Phase.CUT, -400L), Triple("2031-01-20", Goal.Phase.CUT, -300L), Triple("2031-02-02", Goal.Phase.BULK, 200L), Triple("2031-03-01", Goal.Phase.BULK, 250L))) {
                addVersion(GOAL, Goal(day(from), phase, pace, null))
            }
        }
        val season = read { season(today) }
        val cut = season.past.single()
        assertEquals(day("2031-01-05") to day("2031-02-01"), cut.from to cut.until)
        assertEquals(82_000L, cut.startWeightG)
        assertEquals(read { get(WEIGHT_TREND_DAY, day("2031-02-01"))!!.data.weightG }, cut.endWeightG)
        assertEquals(day("2031-02-02"), season.current!!.from)
        assertEquals(250L, season.current.goal.weeklyChangeG)
        assertEquals("the last weight is used, and its day is known", day("2031-02-01"), season.weightDay)
        assertNull(season.current.until)
        assertTrue(season.nextStart() > today)
    }

    @Test
    fun withoutAnythingSavedThereIsStillADayToStart() {
        val season = read { season(today) }
        assertEquals(emptyList<Block>(), season.ahead + season.past)
        assertNull(season.expectedOn(today.plusDays(9)))
        assertTrue(season.nextStart() > today)
    }

    @Test
    fun aBlockBringsItsProgramAndTakesItAlongWhenItMoves() {
        edit {
            follow("program-bulk", today)
            plan("2031-04-06", Goal.Phase.BULK, 200)
            plan("2031-06-01", Goal.Phase.CUT, -400, program = "program-cut")
        }
        assertEquals("program-bulk", followed("2031-05-31"))
        assertEquals("program-cut", followed("2031-06-01"))
        edit { plan("2031-06-15", Goal.Phase.CUT, -400, program = "program-cut", replaces = day("2031-06-01")) }
        assertEquals(listOf(day("2031-04-06"), day("2031-06-15")), read { all(GOAL) }.map { it.data.effectiveFrom })
        assertEquals(listOf(day("2031-04-06"), day("2031-06-15")), read { all(TARGETS) }.map { it.data.effectiveFrom })
        assertEquals("program-bulk", followed("2031-06-14"))
        assertEquals("program-cut", followed("2031-06-15"))
        edit { cancelPhase(day("2031-06-15"), today) }
        assertEquals("program-bulk", followed("2031-06-15"))
        assertEquals(1, read { all(GOAL) }.size)
    }

    @Test
    fun anotherProgramCanBeFollowedBeforeAPlannedSwitch() {
        edit {
            follow("program-bulk", today)
            plan("2031-06-01", Goal.Phase.CUT, -400, program = "program-cut")
        }
        edit { follow("program-other", today) }
        assertEquals("program-other", followed("2031-04-06"))
        assertEquals("program-cut", followed("2031-06-01"))
        // Following the planned one early is a change too, and the plan stays.
        edit { follow("program-cut", today.plusDays(1)) }
        assertEquals("program-cut", followed("2031-04-07"))
        // Without a plan, a version from "tomorrow" means a flight west, and the newest change still wins.
        edit { follow("program-bulk", today) }
        assertEquals("program-bulk", followed("2031-04-07"))
    }

    @Test
    fun aBlockThatHasStartedIsNeverRemoved() {
        edit { plan("2031-04-10", Goal.Phase.CUT, -400) }
        // The form was opened on Apr 9 and saved after Apr 10 had come.
        edit { plan("2031-04-20", Goal.Phase.CUT, -300, replaces = day("2031-04-10"), on = day("2031-04-10")) }
        assertEquals(listOf(day("2031-04-10"), day("2031-04-20")), read { all(GOAL) }.map { it.data.effectiveFrom })
    }

    @Test
    fun plannedSwitchesNameTheProgramAsItIsNow() {
        val program = Program(today, "program-cut", "Cut", Program.Order.NEXT_IN_LINE, emptyList())
        edit {
            saveProgram(program, today)
            plan("2031-06-01", Goal.Phase.CUT, -400, program = "program-cut")
        }
        edit { saveProgram(program.copy(name = "Cut, 4 days", archived = true), today) }
        val switch = read { plannedSwitches(today) }.single()
        assertEquals("Cut, 4 days" to true, switch.program.name to switch.program.archived)
        assertEquals(day("2031-06-01"), switch.goal.effectiveFrom)
        assertEquals("once it has started, it is no longer planned", emptyList<PlannedSwitch>(), read { plannedSwitches(day("2031-06-01")) })
    }
}
