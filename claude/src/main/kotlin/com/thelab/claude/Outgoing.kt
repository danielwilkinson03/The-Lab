package com.thelab.claude

import com.thelab.core.data.RawRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/*
 * What may leave the phone. Anything not listed here stays, including kinds and fields that are added to the
 * app later. The lists follow docs/SYNC_FORMAT.md, and the relay must know a field before it is added here.
 */

private class Outgoing(val isOn: (Sections) -> Boolean, vararg val fields: String)

private val NUTRITION = Sections::nutrition
private val WEIGHT = Sections::weight
private val GOALS = Sections::goals
private val NUTRIENTS = arrayOf("energy_cal", "protein_mg", "carbs_mg", "fat_mg", "fiber_mg")

private val KINDS = mapOf(
    "food_entry" to Outgoing(NUTRITION, "day", "at", "name", "brand", "source", "amount", "unit", "weight_mg", *NUTRIENTS),
    "nutrition_day" to Outgoing(NUTRITION, "day", "status"),
    "expenditure_day" to Outgoing(NUTRITION, "day", "energy_cal"),
    "weigh_in" to Outgoing(WEIGHT, "day", "at", "weight_g"),
    "weight_trend_day" to Outgoing(WEIGHT, "day", "weight_g"),
    "goal" to Outgoing(GOALS, "effective_from", "phase", "weekly_change_g", "goal_weight_g"),
    "targets" to Outgoing(GOALS, "effective_from", "every_day", "training_day", "rest_day"),
    "preferences" to Outgoing({ true }, "weight_unit", "week_starts_on"),
)

/** Fields that hold a group of nutrients, which get the same check one level down. */
private val GROUPS = setOf("every_day", "training_day", "rest_day")

/** The relay shortens these to 100 characters or less. Cutting them here keeps a part from getting too big. */
private val TEXTS = setOf("name", "brand", "unit")
private const val MAX_TEXT = 1000

/** The record as it goes to the relay, or `null` if it stays on the phone. */
internal fun RawRecord.outgoing(sections: Sections): JsonObject? {
    val allowed = KINDS[kind]?.takeIf { it.isOn(sections) } ?: return null
    return buildJsonObject {
        put("kind", kind)
        put("id", id)
        put("rev", rev)
        put("deleted", json == null)
        json?.let { put("data", Json.parseToJsonElement(it).jsonObject.only(allowed.fields)) }
    }
}

private fun JsonObject.only(fields: Array<out String>): JsonObject = JsonObject(
    fields.associateWith { field ->
        val value: JsonElement = this[field] ?: JsonNull
        when {
            field in GROUPS && value is JsonObject -> value.only(NUTRIENTS)
            field in TEXTS -> JsonPrimitive(value.jsonPrimitive.contentOrNull?.take(MAX_TEXT))
            else -> value
        }
    },
)

private const val MAX_RECORDS = 200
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
