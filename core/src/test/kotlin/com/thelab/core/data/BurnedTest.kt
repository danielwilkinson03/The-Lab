package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.random.Random
import kotlin.random.asJavaRandom

/**
 * Made-up people whose true calories burned are known, because the test decides them. Weight follows from what
 * they eat and burn, with the ups and downs a real scale shows. The estimate has to find the number again.
 */
@RunWith(RobolectricTestRunner::class)
class BurnedTest {
    private val start = day("2031-03-02")

    /** Saves [days] of a made-up life, and gives the estimates for the mornings after [after] days. */
    private fun live(
        burned: Int, days: Int, seed: Int = 1, scatterG: Double = 500.0,
        goals: List<Goal> = emptyList(), waterG: (Int) -> Double = { 0.0 },
        logsFood: (Int) -> Boolean = { true }, weighsIn: (Int) -> Boolean = { true }, eats: (Int) -> Int,
    ): LabStore {
        app.deleteDatabase("the-lab.db")
        val store = LabStore(app)
        val random = Random(seed).asJavaRandom()
        var weight = 80_000.0
        runBlocking {
            store.edit {
                goals.forEach { addVersion(GOAL, it) }
                for (i in 0 until days) {
                    val date = start.plusDays(i.toLong())
                    val scale = (weight + waterG(i) + random.nextGaussian() * scatterG).roundToLong()
                    if (weighsIn(i)) add(WEIGH_IN, WeighIn(date, date.atTime(LocalTime.of(7, 0)).atOffset(ZoneOffset.UTC), scale))
                    if (logsFood(i)) add(FOOD_ENTRY, food(date, eats(i)))
                    weight += (eats(i) - burned) / 7.7
                }
            }
        }
        return store
    }

    private fun food(day: LocalDate, kcal: Int?) = FoodEntry(
        day, day.atTime(12, 0).atOffset(ZoneOffset.UTC), "Food", null, "quick_add", null, null, null,
        Nutrients.UNKNOWN.copy(energyCal = kcal?.let { it * 1000L }),
    )

    private fun LabStore.check(days: Int) = runBlocking { read { burned(start.plusDays(days.toLong())) } }

    private fun LabStore.estimate(days: Int) = check(days).estimate!!.perDayCal / 1000.0

    private fun goal(day: Int, phase: Goal.Phase) = Goal(start.plusDays(day.toLong()), phase, 0, null)

    @Test
    fun findsTheExactAnswerWhenTheScaleIsPerfect() {
        val store = live(burned = 2650, days = 28, scatterG = 0.0) { if (it % 7 > 4) 3400 else 2800 }
        assertEquals(2650.0, store.estimate(28), 1.0)
        val answer = store.check(28).estimate!!
        assertEquals(0, answer.daysLeftOut)
        assertEquals(answer.eatenPerDayCal - answer.perDayCal.toDouble(), answer.weightChangeG * CAL_PER_GRAM / 28.0, 300.0)
    }

    @Test
    fun staysExactWhenEatingChangesHalfway() {
        for (day in listOf(5, 9, 14, 20, 25)) {
            assertEquals("changed on day $day", 2650.0, live(2650, 28, scatterG = 0.0) { if (it < day) 3000 else 2100 }.estimate(28), 1.0)
        }
    }

    @Test
    fun findsTheAnswerBehindARealisticScale() {
        val errors = (1..40).map { seed ->
            val eating = Random(seed)
            val food = List(28) { 2950 + eating.nextInt(-400, 400) }
            live(2650, 28, seed) { food[it] }.estimate(28) - 2650
        }
        assertTrue("on average ${errors.average()}", abs(errors.average()) < 40)
        assertTrue("typically off by ${errors.map(::abs).average()}", errors.map(::abs).average() < 110)
    }

    @Test
    fun waterLostAtTheStartOfACutIsNotTakenForCaloriesBurned() {
        val goals = listOf(goal(0, Goal.Phase.BULK), goal(14, Goal.Phase.CUT))
        val errors = (1..40).map { seed ->
            live(2650, 28, seed, goals = goals, waterG = { if (it > 14) -1200.0 else 0.0 }) { if (it < 14) 3000 else 2150 }.estimate(28) - 2650
        }
        // Without allowing for it, the error would be about 500 kcal.
        assertTrue("on average ${errors.average()}", abs(errors.average()) < 130)
    }

    @Test
    fun aWeekWithTooLittleDataIsFlagged() {
        val store = live(2650, 28, logsFood = { it !in 7..9 }, weighsIn = { it !in 14..18 }) { 2900 }
        val check = store.check(28)
        assertEquals(listOf(true, false, false, true), check.weeks.map { it.isEnough })
        assertEquals(listOf(7, 7, 4, 7), check.weeks.map { it.foodDays })
        assertEquals(listOf(7, 2, 7, 7), check.weeks.map { it.weighInDays })
        assertEquals(start.plusDays(21), check.weeks.first().from)
        assertNull(check.estimate)
    }

    @Test
    fun oneThinWeekInTheMiddleIsAllowedButTheLastWeekHasToBeGood() {
        val middle = live(2650, 28, scatterG = 0.0, logsFood = { it !in 7..10 }) { 2900 }.check(28).estimate!!
        assertEquals(4, middle.daysLeftOut)
        assertEquals(2650.0, middle.perDayCal / 1000.0, 1.0)
        assertNull(live(2650, 28, logsFood = { it < 23 }) { 2900 }.check(28).estimate)
    }

    @Test
    fun needsAboutThreeWeeksToStart() {
        val store = live(2650, 21, scatterG = 0.0) { 2900 }
        assertNull(store.check(18).estimate)
        assertEquals(2650.0, store.estimate(21), 1.0)
        assertEquals(start, store.check(21).estimate!!.from)
    }

    @Test
    fun todayAndDaysWithUnknownCaloriesDoNotCount() = runBlocking {
        val store = live(2650, 28, scatterG = 0.0) { 2900 }
        val before = store.check(28)
        store.edit {
            add(FOOD_ENTRY, food(start.plusDays(28), 300))
        }
        assertEquals(before, store.check(28))
        store.edit {
            add(FOOD_ENTRY, food(start.plusDays(3), null))
            set(NUTRITION_DAY, NutritionDay(start.plusDays(4), NutritionDay.Status.PARTIAL))
        }
        assertEquals(2, store.check(28).estimate!!.daysLeftOut)
    }

    @Test
    fun anImpossibleAnswerIsNotShown() {
        assertNull(live(2650, 28) { 100 }.let { store ->
            runBlocking {
                store.edit { all(WEIGH_IN).forEachIndexed { i, it -> change(WEIGH_IN, it.id, it.data.copy(weightG = 80_000L + i * 1000)) } }
            }
            store.check(28).estimate
        })
        assertNotNull(live(2650, 28) { 2650 }.check(28).estimate)
    }

    /** What is saved must be what working everything out from the start would give. */
    private fun assertSavedFits(store: LabStore) = runBlocking {
        store.read {
            val end = listOfNotNull(all(FOOD_ENTRY).maxOfOrNull { it.data.day }, all(WEIGH_IN).maxOfOrNull { it.data.day }).maxOrNull()
            val right = end?.let { start.minusDays(40).daysThrough(it) }.orEmpty().mapNotNull { day -> burned(day).estimate?.let { ExpenditureDay(day, it.perDayCal) } }
            assertEquals(right, all(EXPENDITURE_DAY).map { it.data })
        }
    }

    @Test
    fun theSavedEstimatesStayRightWhateverChanges() = runBlocking {
        val store = live(2650, 60, goals = listOf(goal(0, Goal.Phase.BULK), goal(30, Goal.Phase.CUT))) { if (it < 30) 3000 else 2200 }
        assertSavedFits(store)
        assertTrue(store.read { all(EXPENDITURE_DAY) }.size > 35)

        val food = store.read { all(FOOD_ENTRY) }
        store.edit { change(FOOD_ENTRY, food[20].id, food[20].data.copy(energyCal = 5_000_000)) }
        assertSavedFits(store)
        store.edit { change(FOOD_ENTRY, food[25].id, food[25].data.copy(day = start.plusDays(50))) }
        assertSavedFits(store)
        store.edit { set(NUTRITION_DAY, NutritionDay(start.plusDays(40), NutritionDay.Status.PARTIAL)) }
        assertSavedFits(store)
        store.edit { all(WEIGH_IN).takeLast(3).forEach { delete(WEIGH_IN, it.id) } }
        assertSavedFits(store)
        store.edit { all(FOOD_ENTRY).takeLast(6).forEach { delete(FOOD_ENTRY, it.id) } }
        assertSavedFits(store)
        store.edit { addVersion(GOAL, goal(30, Goal.Phase.BULK)) }
        assertSavedFits(store)
        store.edit { add(FOOD_ENTRY, food(start.plusDays(75), 2000)) }
        assertSavedFits(store)
        store.edit { all(FOOD_ENTRY).forEach { delete(FOOD_ENTRY, it.id) } }
        assertSavedFits(store)
        store.edit { all(WEIGH_IN).forEach { delete(WEIGH_IN, it.id) } }
        assertSavedFits(store)
    }

    @Test
    fun anUnreadableOldRecordNeverStopsANewEntry() = runBlocking {
        val store = live(2650, 28) { 2900 }
        app.openOrCreateDatabase("the-lab.db", 0, null).use {
            it.execSQL("UPDATE records SET json = '{\"day\":\"2031-03-05\"}' WHERE kind = 'weigh_in' AND day = '2031-03-05'")
        }
        store.edit {
            add(WEIGH_IN, WeighIn(start.plusDays(28), AT, 80_000))
            add(FOOD_ENTRY, food(start.plusDays(28), 2900))
        }
        assertEquals(1, store.read { between(WEIGH_IN, start.plusDays(28), start.plusDays(28)) }.size)
        assertEquals(29, store.read { all(FOOD_ENTRY) }.size)
    }

    @Test
    fun loggingFoodTodayLeavesEarlierEstimatesAlone() = runBlocking {
        val store = live(2650, 40) { 2900 }
        val rev = store.read { rev }
        store.edit { add(FOOD_ENTRY, food(start.plusDays(40), 500)) }
        assertEquals(listOf("day-${start.plusDays(40)}"), store.read { changes(rev, Long.MAX_VALUE) }.filter { it.kind == "expenditure_day" }.map { it.id })
        val next = store.read { everything().maxOf { it.rev } }
        store.edit { add(FOOD_ENTRY, food(start.plusDays(40), 700)) }
        assertEquals(listOf("food_entry"), store.read { changes(next, Long.MAX_VALUE) }.map { it.kind })
    }
}
