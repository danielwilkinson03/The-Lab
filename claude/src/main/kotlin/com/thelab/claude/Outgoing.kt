package com.thelab.claude

import com.thelab.core.data.HabitDay
import com.thelab.core.data.RawRecord
import com.thelab.core.data.Reader
import com.thelab.core.data.habitWeeks
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.LocalDate

/*
 * What may leave the phone. Anything not listed here stays, including kinds and fields that are added to the
 * app later. The lists follow docs/SYNC_FORMAT.md, and the relay must know a field before it is added here.
 */

/** Raise it when a kind or field is added below, so that a phone that is already connected sends everything once more. */
internal const val SENT_KINDS = 1

/** The fields that go out, and for a field with more fields [inside], which of those. */
private class Fields(vararg val names: String, val inside: Map<String, Fields> = emptyMap())

private class Outgoing(val isOn: (Sections) -> Boolean, val fields: Fields) {
    constructor(isOn: (Sections) -> Boolean, vararg names: String) : this(isOn, Fields(*names))
}

private val NUTRITION = Sections::nutrition
private val WEIGHT = Sections::weight
private val GOALS = Sections::goals
private val WORKOUTS = Sections::workouts
private val NUTRIENTS = arrayOf("energy_cal", "protein_mg", "carbs_mg", "fat_mg", "fiber_mg")
private val AMOUNTS = Fields(*NUTRIENTS)
private val INGREDIENT = Fields("name", "brand", "source", "amount", "unit", "measure", "unit_size", "per", "nutrients", inside = mapOf("nutrients" to AMOUNTS))

// Lifting. The owner's notes are left out at every level.
private val EXERCISE = Fields("name", "main_muscle", "other_muscles", "equipment", "tracking", "cardio")
private val RULE = Fields("method", "step_g", "good_workouts", "bad_workouts", "back_off_tenths")
private val PLANNED_SET = Fields("type", "reps_min", "reps_max", "weight_g", "percent_tenths", "rir_tenths", "seconds", "distance_cm", "incline_tenths", "level_tenths")
private val DONE_SET = Fields("id", "type", "plan", "done_at", "weight_g", "reps", "rir_tenths", "seconds", "distance_cm", "incline_tenths", "level_tenths", inside = mapOf("plan" to PLANNED_SET))
private val PLANNED_EXERCISE = Fields(
    "id", "exercise_id", "exercise", "sets", "superset", "rest_s", "progression",
    inside = mapOf("exercise" to EXERCISE, "sets" to PLANNED_SET, "progression" to RULE),
)
private val DONE_EXERCISE = Fields(
    "id", "plan_id", "exercise_id", "exercise", "superset", "rest_s", "sets",
    inside = mapOf("exercise" to EXERCISE, "sets" to DONE_SET),
)
private val ROUTINE = Fields("id", "name", "weekdays", "week", "exercises", inside = mapOf("exercises" to PLANNED_EXERCISE))
private val GYM = Fields(
    "name", "weight_unit", "bars", "plates", "dumbbells_g", "machines",
    inside = mapOf(
        "bars" to Fields("name", "equipment", "weight_g"),
        "plates" to Fields("weight_g", "pairs"),
        "machines" to Fields("exercise_id", "weights_g", "empty_g", "one_end"),
    ),
)

private val KINDS = mapOf(
    "food_entry" to Outgoing(NUTRITION, "day", "at", "name", "brand", "source", "amount", "unit", "weight_mg", *NUTRIENTS),
    // Without food_id, which only the phone can use.
    "planned_food" to Outgoing(NUTRITION, "day", "at", "name", "brand", "source", "amount", "unit", "weight_mg", *NUTRIENTS),
    "custom_food" to Outgoing(
        NUTRITION, Fields("name", "brand", "serving_name", "serving_weight_mg", "serving_volume_ul", "nutrients", inside = mapOf("nutrients" to AMOUNTS)),
    ),
    "recipe" to Outgoing(NUTRITION, Fields("name", "ingredients", "cooked_weight_mg", "servings", inside = mapOf("ingredients" to INGREDIENT))),
    "water_entry" to Outgoing(NUTRITION, "day", "at", "name", "volume_ul"),
    "water_goal" to Outgoing(NUTRITION, "effective_from", "volume_ul"),
    "water_settings" to Outgoing(NUTRITION, Fields("unit", "cups", inside = mapOf("cups" to Fields("name", "volume_ul")))),
    "nutrition_day" to Outgoing(NUTRITION, "day", "status"),
    "expenditure_day" to Outgoing(NUTRITION, "day", "energy_cal"),
    "weigh_in" to Outgoing(WEIGHT, "day", "at", "weight_g"),
    "weight_trend_day" to Outgoing(WEIGHT, "day", "weight_g"),
    "goal" to Outgoing(GOALS, "effective_from", "phase", "weekly_change_g", "goal_weight_g"),
    "targets" to Outgoing(
        GOALS,
        Fields("effective_from", "every_day", "training_day", "rest_day", inside = listOf("every_day", "training_day", "rest_day").associateWith { AMOUNTS }),
    ),
    "target_shift" to Outgoing(GOALS, "day", "energy_cal"),
    "preferences" to Outgoing({ true }, "weight_unit", "week_starts_on"),
    "workout" to Outgoing(
        WORKOUTS,
        Fields("day", "at", "ended_at", "name", "program_id", "routine_id", "gym_id", "exercises", "easier", "planned_id", inside = mapOf("exercises" to DONE_EXERCISE)),
    ),
    "program" to Outgoing(
        WORKOUTS,
        Fields("effective_from", "program_id", "name", "order", "routines", "cycle_weeks", "cycle_start", "archived", inside = mapOf("routines" to ROUTINE)),
    ),
    "active_program" to Outgoing(WORKOUTS, "effective_from", "program_id"),
    "lighter_week" to Outgoing(WORKOUTS, "day", "last_day"),
    "life_pause" to Outgoing(WORKOUTS, "day", "last_day"), // Never why.
    "planned_workout" to Outgoing(WORKOUTS, Fields("day", "name", "program_id", "routine_id", "exercises", "moved_from", inside = mapOf("exercises" to PLANNED_EXERCISE))),
    "exercise" to Outgoing(WORKOUTS, EXERCISE),
    "exercise_settings" to Outgoing(WORKOUTS, Fields("rest_s", "max_g", "suggest", "progression", "goal", inside = mapOf("progression" to RULE, "goal" to Fields("weight_g", "since")))),
    "set_goals" to Outgoing(WORKOUTS, Fields("effective_from", "goals", "workouts_a_week", inside = mapOf("goals" to Fields("muscles", "sets")))),
    "ease_back" to Outgoing(WORKOUTS, "day", "last_day", "off_since", "steps"),
    "gym" to Outgoing(WORKOUTS, GYM),
)

/** The relay shortens these to 100 characters or less. Cutting them here keeps a part from getting too big. */
private val TEXTS = setOf("name", "brand", "unit", "serving_name")
private const val MAX_TEXT = 1000

/** The record as it goes to the relay, or `null` if it stays on the phone. */
internal fun RawRecord.outgoing(sections: Sections): JsonObject? {
    val allowed = KINDS[kind]?.takeIf { it.isOn(sections) } ?: return null
    return buildJsonObject {
        put("kind", kind)
        put("id", id)
        put("rev", rev)
        put("deleted", json == null)
        json?.let { put("data", Json.parseToJsonElement(it).only(allowed.fields)) }
    }
}

/** Keeps the listed fields of an object, or of every object in a list. */
private fun JsonElement.only(fields: Fields): JsonElement = when (this) {
    is JsonNull -> this
    is JsonArray -> JsonArray(map { it.only(fields) })
    else -> JsonObject(
        fields.names.associateWith { field ->
            val value = jsonObject[field] ?: JsonNull
            val inside = fields.inside[field]
            when {
                inside != null -> value.only(inside)
                field in TEXTS -> JsonPrimitive(value.jsonPrimitive.contentOrNull?.take(MAX_TEXT))
                else -> value
            }
        },
    )
}

/** Writes every field, also one that has its usual value. */
private val WholeJson = Json { encodeDefaults = true }

/** The relay takes no more. */
private const val HABIT_WEEKS = 26

/**
 * Every habit with what came of it, which the relay can't work out: a day is missed because it went by, and a workout
 * that ticks a habit is not in the copy. Notes, times and what was eaten or lifted are not in here.
 */
internal fun Reader.outgoingHabits(syncId: String, today: LocalDate): JsonObject = buildJsonObject {
    put("sync_id", syncId)
    put("day", today.toString())
    putJsonArray("habits") {
        for ((version, now, weeks) in habitWeeks(today, HABIT_WEEKS, today)) addJsonObject {
            val saved = WholeJson.encodeToJsonElement(now.habit).jsonObject
            put("id", now.habit.habitId)
            put("version", version)
            put("name", now.habit.name.take(MAX_TEXT))
            put("since", now.versions.first().effectiveFrom.toString())
            for (field in listOf("effective_from", "weekdays", "times_a_week", "auto", "paused")) put(field, saved.getValue(field))
            put("goal", now.habit.goal?.let { WholeJson.encodeToJsonElement(it.copy(unit = it.unit?.take(MAX_TEXT))) } ?: JsonNull)
            put("needs_target", now.needsTarget)
            putJsonArray("weeks") {
                for (week in weeks) addJsonObject {
                    put("from", week.from.toString())
                    put("days", week.days.joinToString("") { it.letter })
                    put("done", week.done)
                    put("planned", week.planned)
                    put("extra", week.extra)
                    put("strength", week.strength)
                    put("amounts", WholeJson.encodeToJsonElement(week.amounts))
                }
            }
        }
    }
}

private val HabitDay.letter
    get() = when (this) {
        HabitDay.DONE -> "d"
        HabitDay.EXTRA -> "e"
        HabitDay.MISSED -> "m"
        HabitDay.NONE -> "-"
    }

// The relay takes 200, but Cloudflare's free plan gives each request 10 ms of work, and 200 workouts come close.
private const val MAX_RECORDS = 100
private const val MAX_BYTES = 400 * 1024 // The relay takes 512 KB, which includes a few words around the records.

/** Splits the records into parts the relay accepts, in the same order. */
internal fun List<JsonObject>.inParts(): List<JsonArray> {
    val parts = mutableListOf<JsonArray>()
    var part = mutableListOf<JsonObject>()
    var bytes = 0
    for (record in this) {
        val size = record.toString().toByteArray().size + 1
        if (part.size == MAX_RECORDS || (part.isNotEmpty() && bytes + size > MAX_BYTES)) {
            parts += JsonArray(part)
            part = mutableListOf()
            bytes = 0
        }
        part += record
        bytes += size
    }
    if (part.isNotEmpty()) parts += JsonArray(part)
    return parts
}
