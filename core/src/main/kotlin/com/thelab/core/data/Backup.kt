package com.thelab.core.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.OffsetDateTime
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipException

/*
 * A backup is one compressed text file with every record of every kind: a first line about the backup,
 * one line per record, and a last line with a checksum that shows whether any of it is missing or damaged.
 */

/** A backup that was read and found whole. */
class Backup internal constructor(val savedAt: OffsetDateTime, internal val rev: Long, internal val records: List<RawRecord>) {
    /** Leaves out the markers of deleted records, and the app's own estimates. */
    val size = records.count { it.json != null && it.kind !in ESTIMATES }
}

/** [at] is `null` before the first backup. */
data class BackupStatus(val at: OffsetDateTime?, val changedSince: Int)

/** What restoring would do: add the [new] ones, and update those where the backup's version is [newer]. */
class RestorePlan internal constructor(
    internal val new: List<RawRecord>,
    internal val newer: List<RawRecord>,
    internal val deletedHere: List<RawRecord>,
) {
    val added = new.count { it.json != null && it.kind !in ESTIMATES }
    val updated = newer.count { it.kind !in ESTIMATES }

    /** Records in the backup that were deleted on the phone since. They come back only if the owner asks. */
    val deletedSince = deletedHere.count { it.kind !in ESTIMATES }
}

/** The file can't be used as a backup, and nothing on the phone was changed. */
class BadBackup(val reason: Reason, cause: Throwable? = null) : IOException("Not usable as a backup: $reason", cause) {
    enum class Reason { NOT_A_BACKUP, DAMAGED, NEWER_APP }
}

@Serializable
private data class Header(
    val format: String,
    @SerialName("data_version") val dataVersion: Int,
    @SerialName("saved_at") val savedAt: Moment,
    val rev: Long,
    val records: Int,
)

@Serializable
private data class Line(
    val kind: String,
    val id: String,
    val rev: Long,
    @SerialName("saved_at") val savedAt: Long,
    val data: JsonObject?,
)

@Serializable
private data class Footer(val sha256: String)

private const val FORMAT = "the-lab-backup"

/**
 * Writes a backup with [write], reads it back with [read], and counts it as saved only if every record
 * came back the same. Once started it finishes, so that leaving the screen can't leave half a file.
 */
suspend fun LabStore.saveBackup(
    at: OffsetDateTime,
    write: () -> OutputStream,
    read: () -> InputStream,
) = withContext(Dispatchers.IO + NonCancellable) {
    val written = writeChecked(at, write, read)
    edit { backedUp(at, written.rev) }
}

internal class Written(val rev: Long, val records: Int)

/** Must run on a thread that may wait for files. */
internal suspend fun LabStore.writeChecked(at: OffsetDateTime, write: () -> OutputStream, read: () -> InputStream): Written {
    val (rev, records) = read { rev to raw("1", emptyArray(), "rev, kind, id") }
    write().use { writeBackup(it, at, rev, records) }
    // A cut-off file throws BadBackup here, which to the caller is just another save that failed.
    if (read().use(::readBackup).records != records) throw IOException("The file doesn't hold what was written")
    return Written(rev, records.size)
}

/** Reads and checks a whole backup without changing anything. Throws [BadBackup] if it can't be used. */
suspend fun openBackup(read: () -> InputStream): Backup = withContext(Dispatchers.IO) { read().use(::readBackup) }

/** What [restoreBackup] would do now, without doing it. */
suspend fun LabStore.planRestore(backup: Backup): RestorePlan = read { compare(backup) }

/**
 * Adds the records in [backup] that aren't on the phone. Where both have a record, the one saved last stays.
 * Records deleted on the phone since the backup stay deleted unless [bringBackDeleted].
 */
suspend fun LabStore.restoreBackup(backup: Backup, bringBackDeleted: Boolean = false) = edit { merge(backup, bringBackDeleted) }

/** Whether every record can be read. If not, no backup can be saved, and nothing can be restored the usual way. */
suspend fun LabStore.isReadable(): Boolean = try {
    read { raw("1", emptyArray(), "rev") }
    true
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    false
}

/**
 * For saved data that can't be read any more: moves the damaged file aside and starts again from [backup]. The damaged
 * file stays on the phone, because some of it might still be rescued. If anything fails, it is put back.
 */
suspend fun LabStore.replaceUnreadable(backup: Backup) = withContext(Dispatchers.IO + NonCancellable) {
    check(!isReadable()) { "The saved data can be read, so a restore must add to it instead" }
    replaceFile { merge(backup, bringBackDeleted = false) }
}

private fun writeBackup(output: OutputStream, at: OffsetDateTime, rev: Long, records: List<RawRecord>) {
    val digest = MessageDigest.getInstance("SHA-256")
    GZIPOutputStream(output).bufferedWriter().use { writer ->
        fun line(text: String) {
            digest.update("$text\n".toByteArray())
            writer.write("$text\n")
        }
        line(LabJson.encodeToString(Header.serializer(), Header(FORMAT, DATA_VERSION, at, rev, records.size)))
        for (record in records) {
            val data = record.json?.let { LabJson.decodeFromString(JsonObject.serializer(), it) }
            line(LabJson.encodeToString(Line.serializer(), Line(record.kind, record.id, record.rev, record.savedAt, data)))
        }
        writer.write(LabJson.encodeToString(Footer.serializer(), Footer(digest.digest().toHex())) + "\n")
    }
}

private fun readBackup(input: InputStream): Backup {
    val notABackup = BadBackup.Reason.NOT_A_BACKUP
    val damaged = BadBackup.Reason.DAMAGED
    val reader = unzip(notABackup) { GZIPInputStream(input).bufferedReader() }
    // Look only at the start first. The rest could be some huge file, or from a newer app that changed everything.
    val first = unzip(notABackup) { reader.readShortLine() }
    val about = decode(first, notABackup) { LabJson.decodeFromString(JsonObject.serializer(), it) }
    if (about["format"]?.toString() != "\"$FORMAT\"") throw BadBackup(notABackup)
    if ((about["data_version"]?.toString()?.toIntOrNull() ?: 0) > DATA_VERSION) throw BadBackup(BadBackup.Reason.NEWER_APP)

    val lines = listOf(first) + unzip(damaged) { reader.readLines() }
    val digest = MessageDigest.getInstance("SHA-256")
    lines.dropLast(1).forEach { digest.update("$it\n".toByteArray()) }
    val footer = decode(lines.last(), damaged) { LabJson.decodeFromString(Footer.serializer(), it) }
    if (footer.sha256 != digest.digest().toHex()) throw BadBackup(damaged)

    val header = decode(lines.first(), damaged) { LabJson.decodeFromString(Header.serializer(), it) }
    val records = lines.drop(1).dropLast(1).map { line ->
        val record = decode(line, damaged) { LabJson.decodeFromString(Line.serializer(), it) }
        RawRecord(record.kind, record.id, record.rev, record.savedAt, record.data?.toString())
    }
    if (records.size != header.records) throw BadBackup(damaged)
    return Backup(header.savedAt, header.rev, records)
}

/** The first line, or its first 1,000 characters: far more than a backup's first line needs. */
private fun java.io.Reader.readShortLine() = buildString {
    while (length < 1000) {
        val next = read()
        if (next == -1 || next == '\n'.code) break
        append(next.toChar())
    }
}

private inline fun <T> unzip(reason: BadBackup.Reason, block: () -> T): T = try {
    block()
} catch (e: ZipException) {
    throw BadBackup(reason, e)
} catch (e: EOFException) {
    throw BadBackup(reason, e)
}

private inline fun <T> decode(line: String, reason: BadBackup.Reason, block: (String) -> T): T = try {
    block(line)
} catch (e: SerializationException) {
    throw BadBackup(reason, e)
}

private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
