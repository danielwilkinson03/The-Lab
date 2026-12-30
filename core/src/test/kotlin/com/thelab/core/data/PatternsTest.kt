package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test as Check
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class PatternsTest {
    private val store = LabStore(app)
    private val today = day("2031-04-05")
    private val press = Exercise("Example press", Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS)
    private var ids = 0

    private fun id() = "made-up-${ids++}"

    private fun workout(on: LocalDate, kg: Double, reps: Long, routine: String? = null, hour: Int = 18, type: SetType = SetType.WORKING): Workout {
        val at = on.atTime(hour, 0).atOffset(AT.offset)
        val set = WorkoutSet(id(), type, null, at, (kg * 1000).toLong(), reps, null, null, null)
        return Workout(on, at, at.plusHours(1), "Example", null, routine, null, null, listOf(WorkoutExercise(id(), null, "example-press", press, null, null, null, listOf(set))))
    }

    private fun eaten(on: LocalDate, kcal: Long, carbs: Long) =
        FoodEntry(on, on.atTime(12, 0).atOffset(AT.offset), "Made-up day", null, "made_up", 1.0, "day", null, Nutrients(kcal * 1000, 150_000, carbs * 1000, 70_000, null))

    private fun scores(vararg workouts: Workout) = workoutScores(workouts.toList()).map { it.item.day to Math.round(it.score * 1000) }

    @Check
    fun gettingStrongerIsNotAPattern() {
        // The estimated max goes up by the same amount each time.
        val steady = Array(10) { workout(today.minusDays(40L - 4 * it), 100.0 + it, 1) }
        assertEquals("the first and last have nothing on one side", 8, scores(*steady).size)
        assertTrue(scores(*steady).all { it.second == 0L })
        assertTrue("exactly as usual isn't better", workoutScores(steady.toList()).none { it.good })
    }

    @Check
    fun onlyTheSameLiftInTheSamePlaceIsCompared() {
        fun n(days: Long) = today.minusDays(days)
        assertEquals(listOf(n(20) to 50L), scores(workout(n(30), 100.0, 1), workout(n(20), 105.0, 1), workout(n(10), 100.0, 1)))
        assertEquals("a light day is a routine of its own", emptyList<Any>(), scores(workout(n(30), 100.0, 1, "routine-a"), workout(n(20), 95.0, 1, "routine-b"), workout(n(10), 100.0, 1, "routine-a")))
        assertEquals("too long ago to be usual", emptyList<Any>(), scores(workout(n(80), 100.0, 1), workout(n(20), 105.0, 1), workout(n(10), 100.0, 1)))
        assertEquals("light on purpose", listOf(n(20) to 0L), scores(workout(n(40), 100.0, 1), workout(n(30), 80.0, 1), workout(n(20), 100.0, 1), workout(n(10), 100.0, 1)))
        assertEquals("no warm-ups", emptyList<Any>(), scores(workout(n(30), 100.0, 1, type = SetType.WARM_UP), workout(n(20), 105.0, 1), workout(n(10), 100.0, 1)))
    }

    /** Workouts every other day. On about half of the days before, [helps] says so and the owner ate more. */
    private fun fill(count: Int, gain: Double, random: Random = Random(5), helps: (Int) -> Boolean) = runBlocking {
        store.edit {
            saveHabit(Habit(today.minusDays(200), "made-up-stretch", "Stretch", DayOfWeek.entries.toList(), null))
            for (n in 1..count) {
                val on = today.minusDays(2L * n)
                val more = helps(n)
                add(WORKOUT, workout(on, 100.0 * (1 + (if (more) gain else 0.0) + random.nextDouble(-0.02, 0.02)), 3))
                add(FOOD_ENTRY, eaten(on.minusDays(1), 2500, if (more) 340 else 220))
                if (random.nextBoolean()) setHabitDone("made-up-stretch", on.minusDays(1), true)
            }
        }
    }

    private fun lifting(parts: PatternParts = PatternParts()) = runBlocking { store.read { patterns(today, parts) } }.getValue(Outcome.LIFTING)

    @Check
    fun aRealDifferenceIsFoundAndSaidInTheOwnersNumbers() {
        val random = Random(1)
        fill(60, 0.04) { random.nextBoolean() }
        val lifting = lifting()
        assertEquals(58, lifting.compared)
        val carbs = lifting.found.single()
        assertEquals(Nutrient.CARBS, (carbs.factor as Factor.DayBefore).nutrient)
        assertTrue(carbs.with && carbs.isSure)
        assertEquals("every workout is on one of the sides", 58, carbs.better.of + carbs.other.of)
        assertTrue(carbs.better.good * 10 > carbs.better.of * 7)
        assertEquals(0.04, carbs.difference, 0.02)
        assertTrue(Factor.HabitBefore("made-up-stretch", "Stretch") in lifting.unclear)
        assertTrue("always the same time, always a day of rest", lifting.waiting.containsAll(listOf(Factor.AfterRest, Factor.StartedFrom(LocalTime.of(18, 0)))))
        assertFalse(lifting(PatternParts(food = false)).found.any())
        assertTrue(lifting(PatternParts(habits = false)).unclear.none { it is Factor.HabitBefore })
    }

    @Check
    fun sleepIsComparedOnceItWasAnswered() = runBlocking {
        val random = Random(2)
        val slept = List(61) { random.nextInt(1, 6) }
        assertTrue("without answers it isn't mentioned", lifting().run { unclear + waiting }.none { it is Factor.Slept })
        fill(60, 0.0) { random.nextBoolean() }
        store.edit {
            for (n in 1..60) {
                setFeeling(today.minusDays(2L * n), Feeling.Question.SLEEP, slept[n])
                // What was logged without an answer about sleep says nothing about it.
                if (n % 10 == 0) setFeeling(today.minusDays(2L * n), Feeling.Question.SLEEP, null)
                val row = workout(today.minusDays(2L * n), if (slept[n] >= 4) 106.0 else 100.0, 3, hour = 19)
                add(WORKOUT, row.copy(exercises = row.exercises.map { it.copy(exerciseId = "example-row") }))
            }
        }
        val sleep = lifting().found.single { it.factor is Factor.Slept }
        assertTrue(sleep.with)
        assertTrue("split into two sides that are nearly equal", (sleep.factor as Factor.Slept).atLeast in 3..4)
        assertTrue("days without an answer are on no side", sleep.better.of + sleep.other.of < lifting().compared)
        assertTrue(lifting(PatternParts(feeling = false)).run { found.map { it.factor } + unclear + waiting }.none { it is Factor.Slept })
    }

    @Check
    fun nothingIsSaidTooEarly() {
        fill(14, 0.05) { it % 2 == 0 }
        val lifting = lifting()
        assertEquals(12, lifting.compared)
        assertEquals(emptyList<Pattern>(), lifting.found)
        assertEquals(emptyList<Factor>(), lifting.unclear)
        assertTrue(Factor.DayBefore(Nutrient.CARBS, null) in lifting.waiting)
    }

    @Check
    fun workoutsThatWereLightOnPurposeAreNotJudgedButAreNoRest() = runBlocking {
        fill(40, 0.0) { it % 2 == 0 }
        assertEquals(38, lifting().compared)
        store.edit {
            // One made easier with one tap, and one in a lighter week.
            add(WORKOUT, workout(today.minusDays(21), 92.0, 3).copy(easier = true))
            add(WORKOUT, workout(today.minusDays(41), 92.0, 3))
            add(LIGHTER_WEEK, LighterWeek(today.minusDays(41), today.minusDays(41)))
            // And one on the way back after time off.
            add(WORKOUT, workout(today.minusDays(31), 92.0, 3))
            add(EASE_BACK, EaseBack(today.minusDays(31), today.minusDays(31), today.minusDays(60), 2))
        }
        assertEquals("none gets a score", 38, lifting().compared)
        val tests = store.read {
            val all = finishedWorkouts(100).map { it.data }
            liftingTests(all, all(LIGHTER_WEEK).map { it.data }, easeBacks(), emptyList(), emptyList())
        }
        val rest = tests.single { it.factor == Factor.AfterRest }
        assertEquals("the days after them weren't after a rest day", 3, rest.sides.count { it == false })
    }

    @Check
    fun daysThatAreNotFullyLoggedAreNotCompared() = runBlocking {
        val random = Random(1)
        fill(60, 0.04) { random.nextBoolean() }
        store.edit { for (n in 1L..60L) set(NUTRITION_DAY, NutritionDay(today.minusDays(2 * n + 1), NutritionDay.Status.PARTIAL)) }
        assertEquals(emptyList<Pattern>(), lifting().found)
        assertTrue(Factor.DayBefore(Nutrient.CARBS, null) in lifting().waiting)
    }

    @Check
    fun daysOnTargetAreComparedToo() = runBlocking {
        store.edit {
            addVersion(TARGETS, Targets(today.minusDays(200), Nutrients(2_500_000, null, null, null, null), null, null))
            for (n in 1L..100L) {
                val on = today.minusDays(n)
                val weekend = on.dayOfWeek == DayOfWeek.SATURDAY || on.dayOfWeek == DayOfWeek.SUNDAY
                add(FOOD_ENTRY, eaten(on, if (weekend && n % 4 != 0L) 3_400 else 2_450, 300))
            }
            add(FOOD_ENTRY, eaten(today, 100, 10))
        }
        val eating = store.read { patterns(today) }.getValue(Outcome.EATING)
        assertEquals("today isn't over", 100, eating.compared)
        val weekend = eating.found.single()
        assertEquals(Factor.Weekend, weekend.factor)
        assertFalse("weekdays go better", weekend.with)
        assertEquals(weekend.better.of, weekend.better.good)
        assertEquals(listOf(Factor.WorkoutDay, Factor.WeighedIn), eating.waiting)
        assertEquals(listOf(Factor.WeighedIn), store.read { patterns(today, PatternParts(workouts = false)) }.getValue(Outcome.EATING).waiting)
        assertNull(store.read { patterns(today, PatternParts(targets = false)) }[Outcome.EATING])
    }

    /** Twelve things that make no difference, next to workouts that only go up and down by chance. */
    private fun noise(random: Random, side: (factor: Int, workout: Int) -> Boolean): List<Test> {
        val workouts = List(60) { workout(today.minusDays(180L - 3 * it), 100.0 + random.nextDouble(-4.0, 4.0), 3) }
        val scores = workoutScores(workouts)
        return List(12) { factor -> Test(Outcome.LIFTING, Factor.HabitBefore("made-up-$factor", "Made up"), scores, scores.indices.map { side(factor, it) }) }
    }

    @Check
    fun chanceIsRarelyTakenForAPattern() {
        for ((name, side) in listOf<Pair<String, (Random) -> (Int, Int) -> Boolean>>(
            "any order" to { random -> { _, _ -> random.nextBoolean() } },
            "in blocks" to { _ -> { factor, workout -> (workout + factor) / (factor + 2) % 2 == 0 } },
        )) {
            val runs = List(400) { seed -> judge(noise(Random(seed), side(Random(seed + 1000)))).getValue(Outcome.LIFTING).found }
            val early = runs.count { it.isNotEmpty() }
            val sure = runs.count { found -> found.any { it.isSure } }
            println("$name: $early of 400 with an early pattern, $sure with a sure one")
            assertTrue("$name: $early of 400 have an early pattern", early <= 400 * 0.25)
            assertTrue("$name: $sure of 400 have a sure pattern", sure <= 400 * 0.03)
        }
    }

    @Check
    fun twoThingsThatGoTogetherAreSaidTogether() {
        val random = Random(3)
        val yes = List(60) { random.nextBoolean() }
        val scores = yes.map { Scored(Unit, (if (it) 0.03 else -0.03) + random.nextDouble(-0.03, 0.03), good = it) }
        fun test(name: String, sides: List<Boolean?>) = Test(Outcome.LIFTING, Factor.HabitBefore("made-up-$name", name), scores, sides)
        val found = judge(listOf(test("first", yes), test("opposite", yes.mapIndexed { i, it -> if (i % 12 == 0) it else !it }))).getValue(Outcome.LIFTING).found
        assertEquals(listOf(true, false), found.map { it.with })
        assertNull(found[0].goesWith)
        assertEquals(found[0].factor, found[1].goesWith?.factor)
    }

    @Check
    fun theSumsMatchTheTextbook() {
        // Made-up numbers, checked against SciPy's mannwhitneyu(method="asymptotic").
        val a = listOf(1.1, 2.2, 3.3, 4.4, 5.5, 6.6, 7.7, 7.7)
        val b = listOf(0.5, 1.1, 1.5, 2.0, 2.2, 3.0, 3.1, 4.0, 4.2)
        assertEquals(0.038205, chanceOf(rankSum(a, b)), 1e-5)
        assertEquals(rankSum(a, b), -rankSum(b, a), 1e-9)
        assertEquals(0.05, chanceOf(1.959964), 1e-6)
        assertEquals(1.0, chanceOf(rankSum(listOf(1.0, 1.0), listOf(1.0, 1.0))), 1e-6)
    }
}
