package com.thelab.core.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * One kind of saved record, such as a food entry. Which type a kind has decides what can be done to it,
 * so breaking a rule like "targets are never edited in place" doesn't compile.
 *
 * [name] is saved with every record and must never change. Field names in the saved classes are just as
 * permanent. Two names have a meaning everywhere: `day` or `effective_from` is the day a record belongs
 * to, and `at` is the moment it happened.
 *
 * [check] refuses values that must never be saved. It runs on saving only, never on reading, so a
 * stricter check can't make old records unreadable.
 */
sealed class Kind<T : Any>(val name: String, private val serializer: KSerializer<T>, private val check: (T) -> Unit) {
    internal fun toJson(data: T): JsonObject {
        check(data)
        return LabJson.encodeToJsonElement(serializer, data).jsonObject
    }

    internal fun fromJson(json: String): T = LabJson.decodeFromString(serializer, json)
}

/** Any number of records, each of which can be changed or deleted: food entries, weigh-ins, recipes. */
class EntryKind<T : Any>(name: String, serializer: KSerializer<T>, check: (T) -> Unit = {}) :
    Kind<T>(name, serializer, check)

/** At most one record for each day, such as the weight trend. */
class DayKind<T : Any>(name: String, serializer: KSerializer<T>, check: (T) -> Unit = {}) :
    Kind<T>(name, serializer, check)

/**
 * Dated versions: goals, targets, programs and habits. A change is a new version with
 * its own `effective_from`, so what applied on a past day stays as it was.
 */
class VersionedKind<T : Any>(name: String, serializer: KSerializer<T>, check: (T) -> Unit = {}) :
    Kind<T>(name, serializer, check)

/**
 * At most one record for each thing that has an id of its own, saved under that id: the settings of an exercise,
 * or whether a habit was done on a day.
 */
class KeyedKind<T : Any>(name: String, serializer: KSerializer<T>, check: (T) -> Unit = {}) :
    Kind<T>(name, serializer, check)

/** Exactly one record in the whole app, such as the preferences. */
class SingleKind<T : Any>(name: String, serializer: KSerializer<T>, check: (T) -> Unit = {}) :
    Kind<T>(name, serializer, check)

/** A saved record. [rev] is the app-wide change number of its last save, and goes up with every save. */
data class Record<T : Any>(val id: String, val rev: Long, val data: T)

/** Every field is always written, and a field this version doesn't know is an error instead of being dropped. */
internal val LabJson = Json {
    encodeDefaults = true
    explicitNulls = true
}
