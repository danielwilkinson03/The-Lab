package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigDecimal
import java.time.LocalDate

/** The app and the relay must give the same answers from the same made-up data. */
@RunWith(RobolectricTestRunner::class)
class SameAnswersAsClaudeTest {
    private val store = LabStore(app)
    private val answers = fixture("expected.json").jsonObject.getValue("answers").jsonObject
    private val today = day("2031-04-06")

    private val fields = mapOf(
        Nutrient.ENERGY to "energy_kcal", Nutrient.PROTEIN to "protein_g", Nutrient.CARBS to "carbs_g",
        Nutrient.FAT to "fat_g", Nutrient.FIBER to "fiber_g",
    )

    @Before
    fun fill() {
        runBlocking { store.restoreBackup(madeUpData()) }
    }

    private fun <T> read(block: Reader.() -> T): T = runBlocking { store.read(block) }

    private fun JsonObject.at(vararg path: String): JsonElement =
        path.fold(this as JsonElement) { json, field -> json.jsonObject.getValue(field) }

    private fun JsonObject.number(field: String) = this[field]?.jsonPrimitive?.doubleOrNull?.toBigDecimal()?.stripTrailingZeros()

    private fun JsonObject.nutrients() = Nutrient.entries.associateWith { number(fields.getValue(it)) }

    private fun shown(values: Nutrients) = Nutrient.entries.associateWith { n -> n.of(values)?.let { n.shown(it).plain() } }

    /** So that 175 and 175.0 compare as the same. */
    private fun BigDecimal.plain() = stripTrailingZeros()

    private fun assertSameDay(expected: JsonObject, day: FoodDay) {
        assertEquals(expected.text("status"), day.status.name.lowercase())
        assertEquals(expected.getValue("entries").jsonPrimitive.int, day.entries)
        assertEquals(expected.nutrients(), shown(day.totals))
        val unknown = expected["entries_without_a_value"]?.jsonObject.orEmpty().mapValues { it.value.jsonPrimitive.int }
        assertEquals(unknown, day.unknown.mapKeys { fields.getValue(it.key) })
    }

    private fun assertSameAverage(expected: JsonObject, average: FoodAverage) {
        assertEquals(expected.getValue("days_counted").jsonPrimitive.int, average.daysCounted)
        assertEquals(expected.getValue("days_missing").jsonPrimitive.int, average.daysMissing)
        assertEquals(expected.getValue("days_partial").jsonPrimitive.int, average.daysPartial)
        assertEquals(expected.at("average_per_day").jsonObject.nutrients(), Nutrient.entries.associateWith { average.perDay[it]?.plain() })
    }

    private fun assertSameTargets(expected: JsonObject, targets: Targets) {
        assertEquals(expected.text("effective_from"), targets.effectiveFrom.toString())
        assertEquals(expected.at("every_day").jsonObject.nutrients(), shown(targets.everyDay))
        assertEquals(expected["training_day"]?.jsonObject?.nutrients(), targets.trainingDay?.let(::shown))
        assertEquals(expected["rest_day"]?.jsonObject?.nutrients(), targets.restDay?.let(::shown))
    }

    private fun JsonElement.objects() = (this as JsonArray).map { it.jsonObject }

    @Test
    fun foodByDay() {
        val answer = answers.at("get_nutrition_by_day").jsonObject
        val days = read { foodDays(day("2031-03-24"), today) }
        val expected = answer.at("days").objects()
        assertEquals(expected.map { it.text("date") }, days.map { it.day.toString() })
        expected.zip(days).forEach { (e, d) -> assertSameDay(e, d) }
        assertSameAverage(answer.at("whole_range").jsonObject, days.average(today))
    }

    @Test
    fun foodByWeek() {
        val answer = answers.at("get_nutrition_by_week").jsonObject
        val startsOn = read { get(PREFERENCES) }!!.data.weekStartsOn
        val days = read { foodDays(day("2031-03-05"), today) }
        val weeks = days.groupBy { it.day.weekStart(startsOn) }
        val expected = answer.at("weeks").objects()
        assertEquals(expected.map { it.text("week_of") }, weeks.keys.map(LocalDate::toString))
        expected.zip(weeks.values).forEach { (e, w) -> assertSameAverage(e, w.average(today)) }
        assertSameAverage(answer.at("whole_range").jsonObject, days.average(today))
        answer.at("targets_in_force").objects().forEach {
            assertSameTargets(it, read { inForce(TARGETS, day(it.text("effective_from"))) }!!.data)
        }
    }

    @Test
    fun overview() {
        val answer = answers.at("get_overview").jsonObject
        val unit = read { get(PREFERENCES) }!!.data.weightUnit
        val goal = read { inForce(GOAL, today) }!!.data
        assertEquals(answer.at("goal").jsonObject.text("phase"), goal.phase.name.lowercase())
        assertEquals(answer.at("goal", "weekly_change").jsonObject.number("value"), unit.shown(goal.weeklyChangeG!!).plain())
        assertSameTargets(answer.at("targets").jsonObject, read { inForce(TARGETS, today) }!!.data)

        val days = read { foodDays(today.minusDays(28), today) }
        assertSameDay(answer.at("food", "latest_day").jsonObject, days.last())
        assertSameAverage(answer.at("food", "last_7_days").jsonObject, days.takeLast(8).average(today))
        assertSameAverage(answer.at("food", "last_28_days").jsonObject, days.average(today))

        val last = read { latest(WEIGH_IN, today) }!!.data
        assertEquals(answer.at("weight", "last_weigh_in").jsonObject.number("weight"), unit.shown(last.weightG).plain())
        val expected = answer.at("weight", "trend").jsonObject
        val trend = read { trendNow(today) }!!
        assertEquals(expected.text("date"), trend.day.toString())
        assertEquals(expected.number("weight"), unit.shown(trend.weightG).plain())
        assertEquals(expected.number("change_7_days"), unit.shown(trend.change7DaysG!!).plain())
        assertEquals(expected.number("change_28_days"), unit.shown(trend.change28DaysG!!).plain())
    }

    /** make_fixture.py worked out the trend by itself, so a mistake would have to be made twice. */
    @Test
    fun theTrendItself() {
        assertEquals(read { all(WEIGHT_TREND_DAY) }.map { it.data }, weightTrend(read { all(WEIGH_IN) }.map { it.data }))
    }

    /** Also worked out twice, the second time with exact fractions. */
    @Test
    fun theCaloriesBurnedThemselves() {
        val saved = read { all(EXPENDITURE_DAY) }.map { it.data }
        assertEquals(27, saved.size)
        for (day in day("2031-02-20").daysThrough(today)) {
            assertEquals("$day", saved.find { it.day == day }?.energyCal, read { burned(day) }.estimate?.perDayCal)
        }
    }

    @Test
    fun weight() {
        val answer = answers.at("get_weight_trend").jsonObject
        val unit = read { get(PREFERENCES) }!!.data.weightUnit
        val days = read { weightDays(day("2031-03-01"), today) }
        assertEquals(answer.getValue("days_without_a_weigh_in").jsonPrimitive.int, days.count { it.weighIns.isEmpty() })
        val expected = answer.at("days").objects()
        assertEquals(expected.size, days.size)
        expected.zip(days).forEach { (e, d) ->
            assertEquals(e.at("weigh_ins").objects().map { it.number("weight") }, d.weighIns.map { unit.shown(it.weightG).plain() })
            assertEquals(e.number("trend"), d.trendG?.let { unit.shown(it).plain() })
            assertEquals(e.number("estimated_kcal_burned"), d.burnedCal?.let { Nutrient.ENERGY.shown(it).plain() })
        }
    }

    /** The weekly review adds nothing of its own: it must repeat what the other questions answer. */
    @Test
    fun theWeeklyReview() {
        val (from, through) = day("2031-03-30") to day("2031-04-05")
        val review = read { weekReview(today, weeksAgo = 1) }
        assertEquals(from to through, review.from to review.through)
        assertSameAverage(answers.at("get_nutrition_by_week", "weeks").objects().single { it.text("week_of") == "2031-03-30" }, review.food.average)
        assertEquals("no workouts were restored, so every day was a rest day", read { inForce(TARGETS, through) }!!.data.restDay, review.food.targets)

        val weights = answers.at("get_weight_trend", "days").objects().associateBy { it.text("date") }
        assertEquals(from.daysThrough(through).count { weights.getValue("$it").at("weigh_ins").objects().isNotEmpty() }, review.weight.weighInDays)
        val unit = review.unit
        val lastTrend = from.daysThrough(through).last { weights.getValue("$it").number("trend") != null }
        assertEquals(lastTrend, review.weight.trend!!.day)
        assertEquals(weights.getValue("$lastTrend").number("trend"), unit.shown(review.weight.trend.weightG).plain())
        assertEquals(read { trendNow(through) }, review.weight.trend)

        // These come with extra food, so they are added after the food was compared.
        runBlocking { store.restoreBackup(madeUpData(withHabits = true)) }
        val habits = answers.at("get_habits", "habits").objects()
        val expected = habits.mapNotNull { habit ->
            habit.at("weeks").objects().find { it.text("week_of") == "$from" }?.let { week ->
                habit.text("name") to listOf("done", "planned", "extra", "strength").map { week.getValue(it).jsonPrimitive.int }
            }
        }.toMap()
        assertTrue(expected.size >= 5)
        val shown = read { weekReview(today, weeksAgo = 1) }.habits
        for (week in shown) assertEquals(week.habit.name, expected[week.habit.name], listOf(week.done, week.planned, week.extra, week.strength))
        assertEquals("a paused one without a tick is left out", expected.keys - "Cold shower", shown.map { it.habit.name }.toSet())
    }

    private fun fillWithWorkouts() = runBlocking { store.restoreBackup(madeUpData(withWorkouts = true)) }

    @Test
    fun liftingRecordsAndEstimatedMaxes() {
        fillWithWorkouts()
        for ((id, answer) in answers.at("get_exercise_history").jsonObject) {
            val sessions = read { liftSessions(id) }
            val expected = answer.jsonObject.at("sessions").objects()
            assertEquals(id, expected.map { it.text("workout_id") }, sessions.map { it.workoutId })
            assertEquals(id, expected.map { it.at("sets").objects().size }, sessions.map { it.sets.size })
            assertEquals(id, expected.map { it.number("estimated_max") }, sessions.map { s -> s.top(Best.ESTIMATED_MAX)?.let { WeightUnit.LB.shown(it.value).plain() } })
            assertEquals(
                id,
                answer.jsonObject.at("records").objects().map { listOf(it.text("record"), it.number("value"), it.text("date"), it.text("workout_id")) }.toSet(),
                sessions.records().map { best ->
                    val shown = when (best.best) {
                        Best.ESTIMATED_MAX, Best.WEIGHT -> WeightUnit.LB.shown(best.value)
                        Best.DISTANCE -> BigDecimal.valueOf(best.value, 2)
                        else -> BigDecimal.valueOf(best.value)
                    }
                    listOf(best.best.name.lowercase(), shown.plain(), best.day.toString(), best.workoutId)
                }.toSet(),
            )
        }
    }

    @Test
    fun weeklySets() {
        fillWithWorkouts()
        for (week in answers.at("get_weekly_sets", "weeks").objects()) {
            val shown = read { muscleSets(day(week.text("from")), day(week.text("to"))) }
            val expected = week.at("by_muscle").jsonObject.mapValues { (_, sets) ->
                MuscleSets(sets.jsonObject.getValue("sets").jsonPrimitive.int, sets.jsonObject.getValue("more_as_a_helper").jsonPrimitive.int)
            }
            assertEquals(week.text("week_of"), expected, shown.mapKeys { it.key.name.lowercase() })
            assertEquals(week.getValue("sets").jsonPrimitive.int, shown.values.sumOf { it.main })
        }
    }

    @Test
    fun whichProgramAndWhatIsNext() {
        fillWithWorkouts()
        val answer = answers.at("get_programs").jsonObject
        val active = read { activeProgram(today) }!!
        assertEquals(answer.at("following").jsonObject.text("program_id"), active.data.programId)
        assertEquals("the same version of it", answer.at("program").jsonObject.text("changed_on"), active.data.effectiveFrom.toString())
        assertEquals(answer.at("next_up").objects().map { it.text("id") }, read { routinesFor(today) }.map { it.id })
        val fixed = answers.at("get_programs_fixed", "program").jsonObject
        val program = read { programs(today) }.single { it.data.programId == fixed.text("program_id") }.data
        assertEquals(fixed.getValue("week_now").jsonPrimitive.int, program.weekOn(today, read { preferences() }.weekStartsOn, read { lighterWeeks() }))
    }

    /** The owner's notes and [phoneOnly] are left out of what is sent, and nothing else is. */
    @Test
    fun savedWorkoutsHaveTheFieldsTheRelayExpectsAndNotes() {
        // An exercise and its settings have the same id.
        val sent = fixture("workouts.json").jsonObject.getValue("sent").objects().associateBy { it.text("kind") to it.text("id") }
        val saved = madeUpData(withWorkouts = true).records.filter { it.kind to it.id in sent }
        assertEquals(sent.size, saved.size)
        for (record in saved) {
            val fields = JsonObject(kindOf(record).savedAgain(record.json!!) - phoneOnly[record.kind].orEmpty())
            assertEquals(record.id, sent.getValue(record.kind to record.id).at("data").fields(), fields.withoutNotes().fields())
        }
    }

    private fun JsonElement.withoutNotes(): JsonElement = when (this) {
        // An exercise of a planned workout also knows which one of the program it is a copy of. Only the app needs that.
        is JsonObject -> JsonObject((this - "note" - (if ("progression" in this) setOf("plan_id") else emptySet())).mapValues { it.value.withoutNotes() })
        is JsonArray -> JsonArray(map { it.withoutNotes() })
        else -> this
    }

    /** Saved for the app itself. A sync must leave these out. */
    private val phoneOnly = mapOf("food_entry" to setOf("food_id"), "exercise_settings" to setOf("goal"), "gym" to setOf("lacks", "missing_exercises"))

    /** The relay refuses a record with a missing or extra field, so what is saved must have the fields it knows. */
    @Test
    fun savedRecordsHaveExactlyTheFieldsTheRelayExpects() {
        for (record in madeUpData().records) {
            val saved = JsonObject(kindOf(record).savedAgain(record.json!!) - phoneOnly[record.kind].orEmpty())
            assertEquals(LabJson.parseToJsonElement(record.json).fields(), saved.fields())
        }
    }

    /** 60 and 60.0 are the same number. */
    private fun JsonElement.fields(): Any? = when (this) {
        is JsonObject -> mapValues { it.value.fields() }
        is JsonArray -> map { it.fields() }
        else -> jsonPrimitive.doubleOrNull ?: jsonPrimitive.content
    }

    @Test
    fun exactHalvesRoundAwayFromZero() {
        assertEquals("1", Nutrient.ENERGY.shown(500).toString())
        assertEquals("0.1", Nutrient.PROTEIN.shown(50).toString())
        assertEquals("-0.1", WeightUnit.KG.shown(-50).toString())
        assertEquals("0.0", WeightUnit.KG.shown(-49).toString())
        assertEquals("220.5", WeightUnit.LB.shown(100_000).toString())
    }
}
