package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import kotlin.random.Random
import kotlin.random.asJavaRandom

/** Made-up experiments, with made-up workouts that do or don't get better. */
@RunWith(RobolectricTestRunner::class)
class ExperimentsTest {
    private val store = LabStore(app)
    private val start = day("2031-01-06")
    private val eight = listOf(true, false, false, true, false, true, true, false)
    private val caffeine = Experiment(start, Experiment.What.CAFFEINE, null, dayBefore = false, carbsMg = null, bedBy = null, weeks = eight)
    private val carbs = Experiment(start, Experiment.What.CARBS, null, dayBefore = true, carbsMg = 300_000, bedBy = null, weeks = eight)
    private var ids = 0

    private fun workout(on: LocalDate, lifts: Map<String, Double>): Workout {
        val at = on.atTime(18, 0).atOffset(AT.offset)
        return Workout(
            on, at, at.plusHours(1), "Example", null, null, null, null,
            lifts.map { (name, kg) ->
                val lift = Exercise(name, Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
                WorkoutExercise("made-up-${ids++}", null, name, lift, null, null, null, listOf(WorkoutSet("made-up-${ids++}", SetType.WORKING, null, at, (kg * 1000).toLong(), 3, null, null, null)))
            },
        )
    }

    /**
     * Four workouts a week, in two that alternate, of someone who gets stronger. Every set, every day and every week goes
     * a little better or worse by chance, and [gain] better in the weeks with it.
     */
    private fun workouts(weeks: List<Boolean>, gain: Double, random: Random): List<Pair<Workout, ExperimentDay>> {
        fun chance(size: Double) = random.asJavaRandom().nextGaussian() * size
        return weeks.flatMapIndexed { week, with ->
            val good = chance(0.008)
            listOf(0, 1, 3, 4).mapIndexed { i, dayOfWeek ->
                val today = chance(0.012)
                val on = start.plusDays(7L * week + dayOfWeek)
                val lifts = List(3) { "example-lift-${i % 2}-$it" }.associateWith {
                    100 * (1 + 0.0004 * (7 * week + dayOfWeek) + (if (with) gain else 0.0) + good + today + chance(0.015))
                }
                workout(on, lifts) to ExperimentDay(week, dayOfWeek + 1, with)
            }
        }
    }

    @Test
    fun chanceIsRarelyTakenForAnAnswer() {
        for (weeks in listOf(6, 8, 12)) {
            val verdicts = List(300) { seed ->
                val random = Random(seed)
                drawWeeks(weeks, random).let { compare(workouts(it, 0.0, random), it).verdict }
            }
            val real = verdicts.count { it == Verdict.REAL }
            val maybe = verdicts.count { it == Verdict.MAYBE }
            println("$weeks weeks of nothing: $real of 300 real, $maybe maybe")
            assertTrue("$weeks weeks: $real of 300 look real", real <= 300 * 0.07)
            assertTrue("$weeks weeks: ${real + maybe} of 300 say something", real + maybe <= 300 * 0.24)
        }
    }

    @Test
    fun aDifferenceWorthHavingIsFound() {
        for ((weeks, least) in listOf(8 to 0.75, 12 to 0.95)) for (gain in listOf(0.04, -0.04)) {
            val found = List(100) { seed ->
                val random = Random(seed)
                drawWeeks(weeks, random).let { compare(workouts(it, gain, random), it) }
            }
            val real = found.count { it.verdict == Verdict.REAL }
            println("$weeks weeks of $gain: $real of 100 real, ${found.map { it.difference }.average()} on average")
            assertTrue("$real of 100", real >= 100 * least)
            assertEquals("getting stronger is taken out", gain, found.map { it.difference }.average(), 0.005)
        }
    }

    @Test
    fun sixWeeksNeverGiveMoreThanAMaybe() {
        val weeks = listOf(true, false, false, true, true, false)
        assertEquals(Verdict.MAYBE, compare(workouts(weeks, 0.10, Random(1)), weeks).verdict)
    }

    @Test
    fun theOrderOfTheWeeksIsFair() {
        for (weeks in 6..14 step 2) {
            val orders = weekOrders(weeks)
            assertEquals(orders.size, orders.distinct().size)
            assertTrue(orders.all { order -> order.count { it } == weeks / 2 && order.windowed(4).none { it.distinct().size == 1 } })
            assertEquals("each kind is as likely to come first", orders.size, orders.count { it.first() } * 2)
        }
        assertEquals(listOf(20, 62), listOf(weekOrders(6).size, weekOrders(8).size))
    }

    private fun plan(experiment: Experiment, vararg pauses: LifePause) = ExperimentPlan(experiment, pauses.toList())
    private fun pause(from: Long, to: Long?) = LifePause(start.plusDays(from), to?.let(start::plusDays), LifePause.Reason.SICK, null)

    @Test
    fun everyDayHasItsKindUntilItIsOver() {
        val plan = plan(caffeine)
        assertNull(plan.on(start.minusDays(1)))
        assertEquals(ExperimentDay(0, 1, true), plan.on(start))
        assertEquals(ExperimentDay(1, 1, false), plan.on(start.plusDays(7)))
        assertEquals(ExperimentDay(7, 7, false), plan.on(start.plusDays(55)))
        assertNull(plan.on(start.plusDays(56)))
        assertFalse(plan.isOver(start.plusDays(55)))
        assertTrue(plan.isOver(start.plusDays(56)))
        assertFalse("the day after can still have a workout", plan(carbs).isOver(start.plusDays(56)))
        assertTrue(plan(carbs).isOver(start.plusDays(57)))
    }

    @Test
    fun onHoldItKeepsItsPlace() {
        val sick = plan(caffeine, pause(3, 12))
        assertEquals(ExperimentDay(0, 3, true), sick.on(start.plusDays(2)))
        assertNull(sick.on(start.plusDays(3)))
        assertEquals(ExperimentDay(0, 4, true), sick.on(start.plusDays(13)))
        assertEquals(start.plusDays(65), sick.lastDay)
        val stillSick = plan(caffeine, pause(3, null))
        assertNull(stillSick.on(start.plusDays(30)))
        assertNull("nobody knows when it ends", stillSick.lastDay)
        assertFalse(stillSick.isOver(start.plusDays(300)))
    }

    private fun save(experiment: Experiment, workouts: List<Workout>) = runBlocking {
        store.edit {
            workouts.forEach { add(WORKOUT, it) }
            add(EXPERIMENT, experiment)
        }
    }

    private fun count(experiment: Experiment) = runBlocking { store.read { experimentCount(experiment) } }

    @Test
    fun workoutsThatSayNothingAreLeftOut() {
        val all = workouts(eight, 0.0, Random(1)).map { it.first }
        save(caffeine, listOf(all[0].copy(easier = true), all[1].copy(endedAt = null)) + all.drop(2))
        assertEquals(ExperimentCount(14, 16, 1), count(caffeine))
        assertEquals("a day that went differently", ExperimentCount(13, 16, 2), count(caffeine.copy(leftOut = listOf(all[2].day, all[2].day.plusDays(1)).take(1))))
        runBlocking { store.edit { add(LIGHTER_WEEK, LighterWeek(start.plusDays(7), start.plusDays(13))) } }
        assertEquals("a lighter week", ExperimentCount(14, 12, 5), count(caffeine))
        assertEquals("stopped after two weeks", ExperimentCount(2, 0, 5), count(caffeine.copy(lastDay = start.plusDays(13))))
    }

    @Test
    fun whatIsDoneTheDayBeforeCountsForTheNextWorkout() {
        // Mondays, Tuesdays, Thursdays and Fridays. The first Monday has no day before it, and each other one belongs to the week before.
        save(carbs, workouts(eight, 0.0, Random(1)).map { it.first } + workout(start.plusDays(56), mapOf("example-lift-0-0" to 100.0)))
        assertEquals(ExperimentCount(16, 16, 0), count(carbs))
        fun eat(day: Long, grams: Long, partly: Boolean = false) = runBlocking {
            store.edit {
                val on = start.plusDays(day)
                add(FOOD_ENTRY, FoodEntry(on, on.atTime(12, 0).atOffset(AT.offset), "Made-up day", null, "made_up", null, null, null, Nutrients(2_500_000, 150_000, grams * 1000, 70_000, null)))
                if (partly) set(NUTRITION_DAY, NutritionDay(on, NutritionDay.Status.PARTIAL))
            }
        }
        eat(0, 320)
        eat(7, 220)
        assertEquals("both as planned", ExperimentCount(16, 16, 0), count(carbs))
        eat(2, 220)
        eat(9, 320)
        assertEquals("the log says otherwise", ExperimentCount(15, 15, 2), count(carbs))
        eat(3, 100, partly = true)
        assertEquals("a day that isn't all there says nothing", ExperimentCount(15, 15, 2), count(carbs))
    }

    @Test
    fun anAnswerNeedsEightWorkoutsEachWay() = runBlocking {
        val random = Random(2)
        val all = workouts(eight, 0.05, random).map { it.first }
        save(caffeine, all)
        val answer = store.read { experimentAnswer(caffeine) }
        assertEquals(Verdict.REAL, answer.verdict)
        assertEquals(0.05, answer.difference, 0.02)
        assertEquals(listOf(16, 16), listOf(answer.times(true).of, answer.times(false).of))
        assertTrue(answer.times(true).good > 12 && answer.times(false).good < 4)
        // Only the first workout of most weeks is left.
        val few = caffeine.copy(leftOut = all.filterIndexed { i, _ -> i % 4 > 0 && i > 8 }.map { it.day })
        assertEquals(Verdict.TOO_FEW, store.read { experimentAnswer(few) }.verdict)
        assertEquals("nothing at all doesn't fail", Verdict.TOO_FEW, compare(emptyList(), eight).verdict)
    }

    @Test
    fun oneAtATimeAndItCanBeStopped() = runBlocking {
        assertEquals(start, store.read { experimentStart(start) })
        val id = store.edit { startExperiment(caffeine, start) }!!
        assertNull("one is running", store.edit { startExperiment(carbs, start.plusDays(5)) })
        store.edit { stopExperiment(id, start.plusDays(10)) }
        val stopped = store.read { get(EXPERIMENT, id)!!.data }
        assertEquals(start.plusDays(9), stopped.lastDay)
        assertNull(store.read { runningExperiment(start.plusDays(10)) })
        store.edit { goOnWithExperiment(id, start.plusDays(12)) }
        assertFalse("too late", stopped.canGoOn(start.plusDays(12)))
        assertNotNull(store.read { get(EXPERIMENT, id)!!.data.lastDay })
        store.edit { goOnWithExperiment(id, start.plusDays(10)) }
        assertEquals(caffeine, store.read { get(EXPERIMENT, id)!!.data })
        assertNotNull(store.read { runningExperiment(start.plusDays(10)) })
        assertNull("over", store.read { runningExperiment(start.plusDays(56)) })
        val next = store.edit { startExperiment(caffeine.copy(day = start.plusDays(60)), start.plusDays(60)) }!!
        store.edit { stopExperiment(next, start.plusDays(60)) }
        assertNull("nothing was tried yet", store.read { get(EXPERIMENT, next) })
    }

    @Test
    fun afterTodaysWorkoutItStartsTomorrow() = runBlocking {
        store.edit { add(WORKOUT, workout(start, mapOf("example-lift" to 100.0))) }
        assertEquals(start.plusDays(1), store.read { experimentStart(start) })
    }

    @Test
    fun weeksCanOnlyBeAddedWithoutAnAnswer() = runBlocking {
        val over = start.plusDays(58)
        val id = store.edit { startExperiment(caffeine, start) }!!
        store.edit { addExperimentWeeks(id, start.plusDays(20)) }
        assertEquals("not while it runs", eight, store.read { get(EXPERIMENT, id)!!.data.weeks })
        store.edit { addExperimentWeeks(id, over) }
        val longer = store.read { get(EXPERIMENT, id)!!.data }
        assertEquals(eight, longer.weeks.take(8))
        assertEquals(10, longer.weeks.size)
        assertEquals(listOf(start.plusDays(56), start.plusDays(57)), longer.waited)
        val plan = store.read { runningExperiment(over)!!.second }
        assertEquals(8 to 1, plan.on(over)!!.run { week to dayOfWeek })
        assertEquals(start.plusDays(71), plan.lastDay)

        store.edit { workouts(eight, 0.05, Random(3)).forEach { add(WORKOUT, it.first) } }
        val done = plan.experiment.copy(weeks = eight, waited = emptyList())
        store.read { assertFalse("an answer is final", experimentPlan(done).canAddWeeks(experimentAnswer(done), over)) }
    }
}
