package com.thelab.core.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.thelab.core.OnePerApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.DateTimeException
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Everything the owner has logged, saved on the phone. Screens, backups and the copy for Claude all read
 * it through here. docs/SAVED_DATA.md explains how to use it and how to add to it.
 */
class LabStore internal constructor(context: Context, private val clock: () -> Long = System::currentTimeMillis) {
    private val database = LabDatabase(context)
    private val saves = MutableStateFlow(0)

    /**
     * Saves everything in [block] together, or nothing if it fails. Once called it finishes, even if the
     * screen that asked closes.
     */
    suspend fun <T> edit(block: Editor.() -> T): T = withContext(Dispatchers.IO + NonCancellable) {
        database.writableDatabase.inTransaction { Editor(it, clock()).run { block().also { finish() } } }.also { saves.update { it + 1 } }
    }

    /** Fills a new file with [block] in place of the damaged one. See [replaceUnreadable]. */
    internal suspend fun replaceFile(block: Editor.() -> Unit) {
        val putBack = database.setAside(clock())
        try {
            edit(block)
        } catch (e: Exception) {
            putBack()
            throw e
        }
    }

    /** Everything read in one [block] is from the same moment, so numbers and dates belong together. */
    suspend fun <T> read(block: Reader.() -> T): T =
        withContext(Dispatchers.IO) { database.writableDatabase.inTransaction { Reader(it).block() } }

    /** Reads now, and again after every save, for a screen that stays up to date. */
    fun <T> watch(block: Reader.() -> T): Flow<T> = saves.map { read(block) }.distinctUntilChanged()

    /** Emits now, and again after every save, without reading anything. */
    val everySave: Flow<Unit> get() = saves.map {}

    companion object {
        private val one = OnePerApp { LabStore(it) }

        /** The app's one store. */
        fun of(context: Context): LabStore = one.of(context)
    }
}

private inline fun <T> SQLiteDatabase.inTransaction(block: (SQLiteDatabase) -> T): T {
    beginTransaction()
    try {
        return block(this).also { setTransactionSuccessful() }
    } finally {
        endTransaction()
    }
}

/**
 * A record as it is saved. [json] is `null` for the marker a deleted record leaves behind. [savedAt] is in
 * milliseconds since 1970. Unlike [rev], it can be compared with a record from before the app was reinstalled.
 */
data class RawRecord(val kind: String, val id: String, val rev: Long, val savedAt: Long, val json: String?)

open class Reader internal constructor(internal val db: SQLiteDatabase) {
    /** The app-wide change number of the last save. */
    val rev: Long get() = getState("rev")!!.toLong()

    fun <T : Any> get(kind: Kind<T>, id: String): Record<T>? =
        select(kind, "id = ?", arrayOf(id)).firstOrNull()

    fun <T : Any> get(kind: SingleKind<T>): Record<T>? = select(kind).lastOrNull()

    fun <T : Any> get(kind: DayKind<T>, day: LocalDate): Record<T>? = between(kind, day, day).lastOrNull()

    fun <T : Any> all(kind: Kind<T>): List<Record<T>> = select(kind)

    /** Both days included, oldest first. */
    fun <T : Any> between(kind: Kind<T>, from: LocalDate, to: LocalDate): List<Record<T>> =
        select(kind, "day BETWEEN ? AND ?", arrayOf(from.toString(), to.toString()))

    /** The newest by day, then time. */
    fun <T : Any> latest(kind: Kind<T>, upTo: LocalDate): Record<T>? =
        select(kind, "day <= ?", arrayOf(upTo.toString()), "day DESC, time DESC, rev DESC, id DESC LIMIT 1").firstOrNull()

    /** The version that applies on [day]: the latest to start, and the newest change if two start together. */
    fun <T : Any> inForce(kind: VersionedKind<T>, day: LocalDate): Record<T>? = latest(kind, day)

    /** The newest by day, then time, of those whose saved text has [text] in it and not [without]. Only they are read, so this stays quick. */
    internal fun <T : Any> newestWith(kind: Kind<T>, text: String, limit: Int, without: String? = null): List<Record<T>> =
        select(kind, "instr(json, ?) > 0 AND (? = '' OR instr(json, ?) = 0)", arrayOf(text, without.orEmpty(), without.orEmpty()), "day DESC, time DESC, rev DESC, id DESC LIMIT $limit")

    /**
     * The days with a record, up to [upTo], and the id of the latest one on each. [with] and [without] go by the saved
     * text. Nothing gets decoded, so this stays quick over years of records.
     */
    internal fun daysWith(kind: Kind<*>, upTo: LocalDate, with: String = "", without: String? = null): Map<LocalDate, String> =
        db.rawQuery(
            "SELECT day, id FROM records WHERE kind = ? AND json IS NOT NULL AND day <= ? AND (? = '' OR instr(json, ?) > 0) AND (? = '' OR instr(json, ?) = 0) ORDER BY day, time, rev, id",
            arrayOf(kind.name, upTo.toString(), with, with, without.orEmpty(), without.orEmpty()),
        ).use { rows -> buildMap { while (rows.moveToNext()) put(LocalDate.parse(rows.getString(0)), rows.getString(1)) } }

    /** For sync: what changed after [afterRev], deleted markers included, in the order the relay wants. */
    fun changes(afterRev: Long, throughRev: Long): List<RawRecord> =
        raw("rev > ? AND rev <= ?", arrayOf(afterRev.toString(), throughRev.toString()), "rev, kind, id")

    /**
     * When the last backup was saved, and how many records changed since. The [automatic] ones on the phone are counted
     * apart from those the owner saved to a file, because only a file elsewhere survives losing the phone.
     */
    fun backupStatus(automatic: Boolean = false): BackupStatus {
        val name = backupName(automatic)
        val backedUpRev = getState("${name}_rev")?.toLong() ?: 0
        val changed = db.rawQuery("SELECT COUNT(*) FROM records WHERE rev > ? AND kind NOT IN (${ESTIMATES.joinToString { "'$it'" }})", arrayOf(backedUpRev.toString()))
            .use { it.moveToFirst(); it.getInt(0) }
        return BackupStatus(getState("${name}_at")?.let(OffsetDateTime::parse), changed)
    }

    /** What restoring [backup] would do. Where both have a record, the one saved last wins. */
    internal fun compare(backup: Backup): RestorePlan {
        val here = raw("1", emptyArray(), "rev").associateBy { it.kind to it.id }
        val (known, new) = backup.records.partition { (it.kind to it.id) in here }
        val (newer, older) = known.partition { it.savedAt > here.getValue(it.kind to it.id).savedAt }
        return RestorePlan(new, newer, older.filter { it.json != null && here.getValue(it.kind to it.id).json == null })
    }

    private fun <T : Any> select(
        kind: Kind<T>, where: String = "1", args: Array<String> = emptyArray(), order: String = "day, time, rev, id",
    ): List<Record<T>> = raw("kind = ? AND json IS NOT NULL AND $where", arrayOf(kind.name, *args), order)
        .map { Record(it.id, it.rev, kind.fromJson(it.json!!)) }

    internal fun raw(where: String, args: Array<String>, order: String): List<RawRecord> =
        db.rawQuery("SELECT kind, id, rev, saved_at, json FROM records WHERE $where ORDER BY $order", args).use { rows ->
            buildList(rows.count) {
                while (rows.moveToNext()) {
                    add(RawRecord(rows.getString(0), rows.getString(1), rows.getLong(2), rows.getLong(3), rows.textOrNull(4)))
                }
            }
        }

    protected fun backupName(automatic: Boolean) = if (automatic) "auto_backup" else "backup"

    protected fun getState(name: String): String? =
        db.rawQuery("SELECT value FROM state WHERE name = ?", arrayOf(name)).use { if (it.moveToFirst()) it.getString(0) else null }
}

private fun Cursor.textOrNull(column: Int) = if (isNull(column)) null else getString(column)

/** Reads and saves. Every change in one [LabStore.edit] shares one new change number. */
class Editor internal constructor(db: SQLiteDatabase, private val now: Long) : Reader(db) {
    private var weighInsChanged = false
    private val burnedChanges = BurnedChanges()
    private var touched: MutableMap<Pair<String, String>, JsonObject?>? = null
    private val newRev by lazy { (rev + 1).also { setState("rev", it.toString()) } }

    /** Saves a new record and returns its permanent id. */
    fun <T : Any> add(kind: EntryKind<T>, data: T): String = newId().also { write(kind, it, data) }

    /**
     * Adds a record under an id the caller worked out, for anything that might run twice, such as an import.
     * Does nothing and returns false if that id was ever used, even if it was deleted since.
     */
    fun <T : Any> addOnce(kind: EntryKind<T>, id: String, data: T): Boolean {
        require(ID.matches(id)) { "an id needs 8 to 64 letters, digits, - or _" }
        if (find(kind.name, id) != null) return false
        write(kind, id, data)
        return true
    }

    fun <T : Any> change(kind: EntryKind<T>, id: String, data: T) {
        check(find(kind.name, id)?.json != null) { "nothing to change: that ${kind.name} is not saved" }
        write(kind, id, data)
    }

    fun delete(kind: EntryKind<*>, id: String) = remove(kind, id)

    /** Puts a deleted record back as it was. */
    fun <T : Any> undoDelete(kind: EntryKind<T>, deleted: Record<T>) {
        val now = find(kind.name, deleted.id)
        check(now != null && now.json == null) { "that ${kind.name} is not deleted" }
        write(kind, deleted.id, deleted.data)
    }

    /** Saves the one record for its day, replacing any earlier one. */
    fun <T : Any> set(kind: DayKind<T>, data: T) {
        val json = kind.toJson(data)
        put(kind.name, "day-${json.day()}", json)
    }

    fun clear(kind: DayKind<*>, day: LocalDate) = remove(kind, "day-$day")

    /** Saves the one record for [id], replacing any earlier one. It also brings back one that was cleared. */
    fun <T : Any> set(kind: KeyedKind<T>, id: String, data: T) {
        require(ID.matches(id)) { "an id needs 8 to 64 letters, digits, - or _" }
        write(kind, id, data)
    }

    fun clear(kind: KeyedKind<*>, id: String) = remove(kind, id)

    fun <T : Any> set(kind: SingleKind<T>, data: T) = write(kind, "the-only-${kind.name}", data)

    /** Starts a new version on its `effective_from`. Earlier versions stay as they are. */
    fun <T : Any> addVersion(kind: VersionedKind<T>, data: T): String = newId().also { write(kind, it, data) }

    /** Removes a version that hasn't started yet. One that has is history, and stays. */
    fun cancelPlanned(kind: VersionedKind<*>, id: String, today: LocalDate) {
        val planned = find(kind.name, id)?.json ?: return
        check(LabJson.decodeFromString(JsonObject.serializer(), planned).day()!! > today.toString()) {
            "that ${kind.name} has already started"
        }
        remove(kind, id)
    }

    /** Runs [change] and gives every record it changed, as it was before and after. See [AutomaticChange.Touched]. */
    internal fun whatChanges(change: () -> Unit): List<AutomaticChange.Touched> {
        check(touched == null) { "one automatic change can't be part of another" }
        val before = mutableMapOf<Pair<String, String>, JsonObject?>()
        touched = before
        try {
            change()
        } finally {
            touched = null
        }
        return before.map { (record, old) ->
            val (kind, id) = record
            AutomaticChange.Touched(kind, id, old, find(kind, id)?.json?.let(::parsed))
        }.filter { it.before != it.after }
    }

    /** For undoing: saves a record as it was, or deletes it when [json] is `null`. */
    internal fun putBack(kind: String, id: String, json: JsonObject?) = put(kind, id, json)

    /** Runs at the end of every edit, so the app's own estimates always fit what is logged, whatever changed it. */
    internal fun finish() {
        unlessUnreadable { updateTrend() }
        unlessUnreadable { updateBurned(burnedChanges) }
    }

    /** One old record that can't be read stops an estimate, but must never stop the owner's new entry from saving. */
    private inline fun unlessUnreadable(update: () -> Unit) {
        try {
            update()
        } catch (_: IllegalArgumentException) { // Includes everything the JSON reader throws.
        } catch (_: DateTimeException) {
        }
    }

    private fun updateTrend() {
        if (!weighInsChanged) return
        val old = all(WEIGHT_TREND_DAY).associate { it.data.day to it.data }
        val new = weightTrend(all(WEIGH_IN).map { it.data }).associateBy { it.day }
        for ((day, trend) in new) if (old[day] != trend) set(WEIGHT_TREND_DAY, trend)
        for (day in old.keys - new.keys) clear(WEIGHT_TREND_DAY, day)
    }

    private fun remove(kind: Kind<*>, id: String) {
        if (find(kind.name, id)?.json != null) put(kind.name, id, null)
    }

    private fun <T : Any> write(kind: Kind<T>, id: String, data: T) = put(kind.name, id, kind.toJson(data))

    /** Saving what is already there changes nothing, so working out the trend again doesn't cause a big sync. */
    private fun put(kind: String, id: String, json: JsonObject?) {
        // Half an emoji, left by cutting a name short, can't be written to a file. This swaps it for a �.
        val text = json?.toString()?.encodeToByteArray()?.decodeToString()
        val old = find(kind, id)
        if (text != null && text == old?.json) return
        touched?.let { if ((kind to id) !in it) it[kind to id] = old?.json?.let(::parsed) ?: json?.startsOn()?.let { day -> versionBefore(kind, json, day) } }
        // A later save always has a later time, even if the phone's clock was ahead before.
        put(RawRecord(kind, id, newRev, maxOf(now, (old?.savedAt ?: 0) + 1), text))
    }

    private fun put(record: RawRecord) {
        if (record.kind == WEIGH_IN.name) weighInsChanged = true
        val json = record.json?.let { LabJson.decodeFromString(JsonObject.serializer(), it) }
        if (record.kind in BurnedChanges.KINDS) {
            // The day it was on before counts too, for an entry that moves to another day or is deleted.
            val before = find(record.kind, record.id)?.json?.let { LabJson.decodeFromString(JsonObject.serializer(), it) }
            listOfNotNull(before?.day(), json?.day()).forEach { burnedChanges.note(record.kind, LocalDate.parse(it)) }
        }
        val row = ContentValues().apply {
            put("kind", record.kind)
            put("id", record.id)
            put("rev", record.rev)
            put("saved_at", record.savedAt)
            put("day", json?.day())
            put("time", json?.text("at")?.let { OffsetDateTime.parse(it).toEpochSecond() })
            put("json", record.json)
        }
        db.insertWithOnConflict("records", null, row, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
    }

    private fun find(kind: String, id: String) = raw("kind = ? AND id = ?", arrayOf(kind, id), "rev").firstOrNull()

    /** See [restoreBackup]. */
    internal fun merge(backup: Backup, bringBackDeleted: Boolean) {
        val plan = compare(backup)
        val restored = plan.new + plan.newer + if (bringBackDeleted) plan.deletedHere else emptyList()
        if (restored.isEmpty()) return

        val before = rev
        val here = raw("1", emptyArray(), "rev")
        restored.forEach(::put)
        if (here.isEmpty()) {
            setState("rev", backup.rev.toString())
            return
        }
        // Restored records need new change numbers, so that a sync sends them and the next backup counts them.
        // The highest number decides between two goals that start on the same day, so everything saved since the
        // oldest restored record is numbered again in the order it was saved.
        val replaced = restored.map { it.kind to it.id }.toSet()
        val inOrder = (here.filter { (it.kind to it.id) !in replaced } + restored)
            .filter { it.savedAt >= restored.minOf(RawRecord::savedAt) }
            .groupBy { it.savedAt to it.rev }
            .toSortedMap(compareBy({ it.first }, { it.second }))
        var next = before
        for (savedTogether in inOrder.values) {
            next++
            savedTogether.forEach { put(it.copy(rev = next)) }
        }
        keepBases(here, backup.records, replaced)
        // Brought back just now, so an older backup can't delete them again.
        if (bringBackDeleted) plan.deletedHere.forEach {
            db.execSQL("UPDATE records SET saved_at = ? WHERE kind = ? AND id = ?", arrayOf<Any>(maxOf(now, find(it.kind, it.id)!!.savedAt), it.kind, it.id))
        }
        setState("rev", next.toString())
    }

    /** A waiting proposal names what it was based on by change number, so it has to follow the new numbers. */
    private fun keepBases(here: List<RawRecord>, inBackup: List<RawRecord>, restored: Set<Pair<String, String>>) {
        for (record in raw("kind = ? AND json IS NOT NULL", arrayOf(PROPOSAL.name), "rev")) {
            val proposal = PROPOSAL.fromJson(record.json!!)
            if (proposal.status != Proposal.Status.WAITING || proposal.baseRev == null) continue
            val numberedBefore = if ((record.kind to record.id) in restored) inBackup else here
            val base = numberedBefore.firstOrNull { it.kind == proposal.type && it.rev == proposal.baseRev } ?: continue
            val now = find(base.kind, base.id)?.takeIf { it.json == base.json } ?: continue
            put(record.copy(json = PROPOSAL.toJson(proposal.copy(baseRev = now.rev)).toString()))
        }
    }

    internal fun backedUp(at: OffsetDateTime, rev: Long, automatic: Boolean = false) {
        val name = backupName(automatic)
        setState("${name}_at", at.toString())
        setState("${name}_rev", rev.toString())
    }

    private fun setState(name: String, value: String) = db.setState(name, value)
}

internal fun SQLiteDatabase.setState(name: String, value: String) =
    execSQL("INSERT OR REPLACE INTO state (name, value) VALUES (?, ?)", arrayOf(name, value))

/** For anything that needs a permanent id of its own, such as a set in a workout. */
fun newId() = UUID.randomUUID().toString()

internal val ID = Regex("[A-Za-z0-9_-]{8,64}")

private fun JsonObject.text(field: String) = (this[field] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.day() = text("day") ?: text("effective_from")
