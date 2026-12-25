package com.thelab.workouts

import com.thelab.core.data.ACTIVE_PROGRAM
import com.thelab.core.data.ActiveProgram
import com.thelab.core.data.BigDayPlan
import com.thelab.core.data.DayTargets
import com.thelab.core.data.Editor
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Goal
import com.thelab.core.data.LabStore
import com.thelab.core.data.LifePause
import com.thelab.core.data.Muscle
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.Preferences
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.SetGoal
import com.thelab.core.data.TARGETS
import com.thelab.core.data.TargetCheck
import com.thelab.core.data.Targets
import com.thelab.core.data.WEEKLY_TARGETS
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeighIn
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.activeProgram
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.checkTargets
import com.thelab.core.data.dayTargets
import com.thelab.core.data.doWhenAsked
import com.thelab.core.data.dropBigDay
import com.thelab.core.data.endLifePause
import com.thelab.core.data.endLighterWeek
import com.thelab.core.data.follow
import com.thelab.core.data.nutrientsFor
import com.thelab.core.data.oneTimeWorkouts
import com.thelab.core.data.planLighterWeek
import com.thelab.core.data.preferences
import com.thelab.core.data.routinesFor
import com.thelab.core.data.saveProgram
import com.thelab.core.data.saveSetGoals
import com.thelab.core.data.saveShifts
import com.thelab.core.data.setMode
import com.thelab.core.data.shiftedWeek
import com.thelab.core.data.startLifePause
import com.thelab.core.data.startPhase
import com.thelab.core.data.undoAutomatic
import com.thelab.core.data.withBigDay
import com.thelab.core.data.withDays
import com.thelab.workouts.adjust.ADJUST_SETS
import com.thelab.workouts.adjust.adjustSets
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.missed.MISSED_WORKOUTS
import com.thelab.workouts.missed.rearranged
import com.thelab.workouts.missed.reason
import com.thelab.workouts.missed.save
import com.thelab.workouts.missed.title
import com.thelab.workouts.session.Day
import com.thelab.workouts.session.EIGHT_TO_TWELVE
import com.thelab.workouts.session.newWorkout
import com.thelab.workouts.stuck.take
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Weeks of a made-up owner who changes targets, plans big days, puts things on hold, misses workouts and undoes what the
 * app did, in random order. Whatever happens, a day that is over keeps the targets it had. To try more than the usual
 * few, set `SEEDS`, such as `SEEDS=400 ./gradlew :feature:workouts:testDebugUnitTest --tests '*PastDaysTest*'`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class PastDaysTest(private val seed: Int) {
    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val library = ExerciseLibrary.of(app)
    private val random = Random(seed)
    private var today = LocalDate.of(2031, 3, 3).plusDays(random.nextLong(7))
    private val steps = mutableListOf<String>()
    private val past = mutableMapOf<LocalDate, DayTargets?>()

    private fun <T> read(block: Reader.() -> T): T = runBlocking { store.read(block) }
    private fun chance(percent: Int) = random.nextInt(100) < percent
    private fun at(hour: Int) = today.atTime(hour, 0).atOffset(ZoneOffset.UTC)

    private fun <T> edit(what: String, block: Editor.() -> T): T {
        val result = runBlocking { store.edit(block) }
        steps += "$today $what"
        if (past.isNotEmpty()) {
            val lookup = read { dayTargets(past.keys.min(), past.keys.max()) }
            for ((day, was) in past) assertEquals("seed $seed: the target of $day after ${steps.takeLast(12)}", was, lookup.on(day))
        }
        return result
    }

    @Test
    fun aDayThatIsOverKeepsItsTargets() {
        begin()
        repeat(70) {
            logDay()
            letTheAppAct()
            changeSomething()
            past[today] = read { dayTargets(today) }
            today = today.plusDays(1)
        }
    }

    private fun begin() {
        val from = today.minusDays(30)
        val routines = listOf("barbell-bench-press", "seated-cable-row", "barbell-squat", "lat-pulldown").mapIndexed { i, name ->
            val exercise = PlannedExercise("plan-$name", "std-$name", library.original("std-$name")!!, List(3) { EIGHT_TO_TWELVE })
            Routine("routine-$i-0000", "Day $i", listOf(exercise), weekdays = someWeekdays(random.nextInt(1, 3)))
        }
        edit("begin") {
            set(PREFERENCES, Preferences(WeightUnit.KG, WeekStart.entries.random(random)))
            addVersion(PROGRAM, Program(from, "program-1", "Example", Program.Order.WEEKDAYS, routines))
            addVersion(ACTIVE_PROGRAM, ActiveProgram(from, "program-1"))
            val everyDay = Targets(from, nutrientsFor(2_500_000, 160, 70), null, null)
            addVersion(TARGETS, if (chance(70)) everyDay.withDays(training, rest, 4, from) else everyDay)
            for (automation in listOf(MISSED_WORKOUTS, WEEKLY_TARGETS, ADJUST_SETS)) setMode(automation, automation.modes.random(random))
            saveSetGoals(listOf(SetGoal(listOf(Muscle.CHEST), 3)), null, from)
        }
    }

    private val training = nutrientsFor(2_900_000, 160, 70)
    private val rest = nutrientsFor(2_400_000, 160, 70)
    private fun someWeekdays(count: Int) = DayOfWeek.entries.shuffled(random).take(count).sorted()

    private fun logDay() {
        edit("log") {
            if (chance(80)) add(WEIGH_IN, WeighIn(today, at(7), 80_000L + random.nextInt(-600, 600)))
            val eaten = nutrientsFor(2_600_000L + random.nextInt(-300, 300) * 1000, 160, 80)
            if (chance(92)) add(FOOD_ENTRY, FoodEntry(today, at(12), "Made-up meal", null, "custom", null, null, null, eaten))
        }
        val made = read {
            val moved = oneTimeWorkouts(today).firstOrNull { it.data.day == today }
            if (moved != null) newWorkout(moved.id, moved.data, at(17), library) else routinesFor(today).firstOrNull()?.let { newWorkout("program-1", it, at(17), library) }
        }
        if (made == null || !chance(65)) return
        val done = made.exercises.map { exercise -> exercise.copy(sets = exercise.sets.map { it.copy(weightG = 60_000, reps = 9, doneAt = at(17)) }) }
        edit("train") { add(WORKOUT, made.copy(endedAt = at(18), exercises = done)) }
    }

    private fun letTheAppAct() {
        val week = read { rearranged(today) }
        if (week != null && chance(75)) edit("rearrange") { doWhenAsked(MISSED_WORKOUTS, week.title(), week.reason(), at(8)) { save(week, today) } }
        val update = read { checkTargets(today, preferences().weekStartsOn) } as? TargetCheck.Update
        if (update != null && chance(70)) edit("weekly update") { doWhenAsked(WEEKLY_TARGETS, "Made-up title", "Made-up reason", at(8)) { addVersion(TARGETS, update.new) } }
        if (chance(70)) edit("adjust sets") { adjustSets(library, at(9), byItself = true) }
    }

    private fun changeSomething() {
        when (random.nextInt(14)) {
            0 -> newPhase()
            1 -> edit("training and rest days") { inForce(TARGETS, today)?.let { addVersion(TARGETS, it.data.withDays(training, rest, 4, today)) } }
            2, 3 -> planBigDay()
            4 -> edit("drop the big day") { dropBigDay(shiftedWeek(today, today)) }
            5 -> edit("hold") { startLifePause(LifePause.Reason.SICK, today) }
            6, 7 -> edit("back") { endLifePause(today) }
            8, 9 -> read { automaticChanges(today, 5).firstOrNull { it.canUndo } }?.let { edit("undo ${it.data.automation}") { undoAutomatic(it.id, at(10)) } }
            10 -> edit("lighter week") { planLighterWeek(today.plusDays(random.nextLong(4)), today) }
            11 -> edit("end the lighter week") { endLighterWeek(today) }
            12 -> edit("change the program") {
                val program = activeProgram(today)?.data ?: return@edit
                saveProgram(program.copy(effectiveFrom = today, routines = program.routines.map { it.copy(weekdays = someWeekdays(2)) }), today)
            }
            13 -> edit("follow") { follow("program-1".takeIf { chance(50) }, today) }
        }
    }

    private fun newPhase() {
        val day = if (chance(70)) today else today.plusDays(random.nextLong(1, 20))
        val phase = Goal.Phase.entries.random(random)
        val pace = when (phase) {
            Goal.Phase.BULK -> 200L
            Goal.Phase.CUT -> -300L
            Goal.Phase.MAINTAIN -> null
        }
        val everyDay = nutrientsFor(2_000_000L + random.nextInt(12) * 100_000, 160, 70)
        edit("$phase from $day") { startPhase(Goal(day, phase, pace, null), Targets(day, everyDay, null, null), today) }
    }

    private fun planBigDay() {
        val week = read { shiftedWeek(today.plusDays(if (chance(30)) 7 else 0), today) }
        val days = week.open.map { it.day }
        val plan = week.withBigDay(days.random(random), random.nextLong(1, 9) * 100_000, days.filter { chance(60) }.toSet())
        if (plan !is BigDayPlan.Fits) return
        edit("big day") { saveShifts(plan.week) }
        assertEquals("the week keeps its total", 0L, read { shiftedWeek(days.first(), today) }.days.sumOf { it.shiftCal })
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun seeds() = (1..(System.getenv("SEEDS")?.toInt() ?: 8)).map { arrayOf<Any>(it) }
    }
}
