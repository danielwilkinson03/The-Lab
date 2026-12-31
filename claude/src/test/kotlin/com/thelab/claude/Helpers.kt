package com.thelab.claude

import com.thelab.core.data.LabStore
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeighIn
import com.thelab.core.data.openBackup
import com.thelab.core.data.restoreBackup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.zip.GZIPOutputStream

val AT: OffsetDateTime = OffsetDateTime.parse("2031-04-06T00:30:00+02:00")
val ALL_ON = Sections(nutrition = true, weight = true, goals = true, habits = true, workouts = true)

/** The made-up records the relay is tested on. */
val madeUpRecords: List<JsonObject> =
    Json.parseToJsonElement(object {}.javaClass.getResource("/records.json")!!.readText()).jsonArray.map { it.jsonObject }

/** Puts them on the phone by restoring a backup, so they keep their ids and change numbers. */
suspend fun LabStore.fillWithMadeUpData(withHabits: Boolean = false, withWorkouts: Boolean = false, withMore: Boolean = false) {
    fun saved(from: JsonObject, isOn: Boolean) = if (isOn) from.getValue("saved").jsonArray.map { it.jsonObject } else emptyList()
    val records = madeUpRecords + saved(madeUpWorkouts, withWorkouts) + saved(madeUpHabits, withHabits) + saved(madeUpMore, withMore)
    val rev = records.last().getValue("rev")
    val lines = listOf("""{"format":"the-lab-backup","data_version":1,"saved_at":"2031-04-06T00:30:00+02:00","rev":$rev,"records":${records.size}}""") +
        records.map { """{"kind":${it["kind"]},"id":${it["id"]},"rev":${it["rev"]},"saved_at":1,"data":${it["data"]}}""" }
    val text = lines.joinToString("") { "$it\n" }
    val sha = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    val file = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write("$text{\"sha256\":\"$sha\"}\n".toByteArray()) } }
    restoreBackup(openBackup { file.toByteArray().inputStream() })
}

private val madeUpHabits = Json.parseToJsonElement(object {}.javaClass.getResource("/habits.json")!!.readText()).jsonObject

/** What the relay must be sent about the made-up habits, worked out separately by make_fixture.py. */
val expectedHabits: JsonObject = madeUpHabits.getValue("sent").jsonObject

/** `saved` is what the phone has, with the owner's notes. `sent` is what may leave it. */
val madeUpWorkouts = Json.parseToJsonElement(object {}.javaClass.getResource("/workouts.json")!!.readText()).jsonObject

/** Water, planned food, own foods, recipes and goals. Their change numbers follow those of the workouts, not of the habits. */
val madeUpMore = Json.parseToJsonElement(object {}.javaClass.getResource("/more.json")!!.readText()).jsonObject

fun weighIn(grams: Long) = WeighIn(LocalDate.parse("2031-04-05"), OffsetDateTime.parse("2031-04-05T06:45:00+02:00"), grams)

suspend fun LabStore.logWeight(grams: Long = 80_150): String = edit { add(WEIGH_IN, weighIn(grams)) }

fun JsonObject.text(field: String) = getValue(field).jsonPrimitive.content

/** Android's own key storage doesn't exist in these tests. The simulated phone tries the real one. */
class FakeKeyLock : KeyLock {
    var lost = false
    override fun lock(key: String) = "locked:$key"
    override fun open(locked: String) = if (lost) null else locked.removePrefix("locked:")
}

class FakeSchedule : SyncSchedule {
    var soon = 0
    var regular = false
    override fun soon() { soon++ }
    override fun regularly() { regular = true }
    override fun stop() { regular = false }
}
