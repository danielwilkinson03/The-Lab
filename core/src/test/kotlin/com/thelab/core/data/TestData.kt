package com.thelab.core.data

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.time.OffsetDateTime

val app: Context get() = RuntimeEnvironment.getApplication()

fun day(text: String): LocalDate = LocalDate.parse(text)

val AT: OffsetDateTime = OffsetDateTime.parse("2031-04-05T12:30:00-05:00")

fun oats(day: String = "2031-04-05", at: OffsetDateTime = AT, name: String = "Rolled oats") = FoodEntry(
    day(day), at, name, "Example Mills", "usda", 60.0, "g", 60_000, Nutrients(227_400, 7_900, 40_600, 3_900, 6_100),
)

/** Reads a file from relay/fixtures. */
fun fixture(name: String): JsonElement =
    Json.parseToJsonElement(object {}.javaClass.getResource("/$name")!!.readText())

/** The made-up data the relay is tested on, as a backup. */
fun madeUpData(withHabits: Boolean = false, withWorkouts: Boolean = false): Backup {
    fun saved(file: String, isOn: Boolean) = if (isOn) fixture(file).jsonObject.getValue("saved").jsonArray else emptyList()
    val records = (fixture("records.json").jsonArray + saved("workouts.json", withWorkouts) + saved("habits.json", withHabits)).map { it.jsonObject }.map {
        RawRecord(it.text("kind"), it.text("id"), it.getValue("rev").jsonPrimitive.long, 0, it.getValue("data").toString())
    }
    return Backup(AT, records.last().rev, records)
}

fun JsonObject.text(field: String) = getValue(field).jsonPrimitive.content

fun Reader.everything() = raw("1", emptyArray(), "rev, kind, id")

val KINDS = listOf(FOOD_ENTRY, PLANNED_FOOD, NUTRITION_DAY, EXPENDITURE_DAY, WEIGH_IN, WEIGHT_TREND_DAY, GOAL, TARGETS, TARGET_SHIFT, PREFERENCES, PROPOSAL, CUSTOM_FOOD, RECIPE, RESTAURANT_MENU, HABIT, HABIT_CHECK, HABIT_COUNT, HABIT_REMINDER, AUTOMATION_CHOICE, AUTOMATIC_CHANGE) +
    listOf(EXERCISE, EXERCISE_SETTINGS, GYM, PROGRAM, ACTIVE_PROGRAM, PLANNED_WORKOUT, WORKOUT, SET_GOALS, LIGHTER_WEEK, EASE_BACK, LIFE_PAUSE, EXPERIMENT, FEELING, WATER_ENTRY, WATER_GOAL, WATER_SETTINGS)

fun kindOf(record: RawRecord): Kind<*> = KINDS.single { it.name == record.kind }

/** Reads a record the way the app does, and gives what saving it now would write. */
fun <T : Any> Kind<T>.savedAgain(json: String) = toJson(fromJson(json))

val QUICK_ADD = FoodEntry(day("2031-04-05"), AT.plusHours(12), "Dinner out", null, "quick_add", null, null, null, Nutrients.UNKNOWN.copy(energyCal = 845_000))
