package com.thelab.core.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

/** How many days' copies are kept. */
const val COPIES_KEPT = 14

/** A backup that the app saved by itself. [at] is when, by the phone's clock. */
class PhoneCopy internal constructor(internal val file: File, internal val number: Long, val at: Instant, internal val records: Int) {
    fun open(): InputStream = file.inputStream()

    override fun equals(other: Any?) = other is PhoneCopy && other.file == file

    override fun hashCode() = file.hashCode()
}

/**
 * The automatic backups, in a [folder] only this app can open. They are the same files as the ones the owner saves.
 *
 * What a file is, is in its name: a number that goes up by one, the time and how many records it holds. The number
 * gives the order, because the phone's clock can be wrong.
 */
class PhoneCopies(private val folder: File) {
    /** Newest first. */
    fun all(): List<PhoneCopy> = folder.list().orEmpty().mapNotNull { name ->
        val (number, at, records) = NAME.matchEntire(name)?.destructured ?: return@mapNotNull null
        PhoneCopy(File(folder, name), number.toLong(), Instant.ofEpochMilli(at.toLong()), records.toInt())
    }.sortedByDescending { it.number }

    /** Adds a copy with everything in [store], once it was read back and matched. Only then are the oldest ones removed. */
    internal suspend fun add(store: LabStore, at: OffsetDateTime): Written {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("There is no folder for backups")
        val unfinished = File(folder, "unfinished")
        try {
            val written = store.writeChecked(at, write = { SyncedOutput(unfinished) }, read = { unfinished.inputStream() })
            val number = (all().firstOrNull()?.number ?: 0) + 1
            val done = File(folder, "copy-$number-${at.toInstant().toEpochMilli()}-${written.records}.gz")
            if (!unfinished.renameTo(done)) throw IOException("The backup could not be given its name")
            removeOld(at.offset)
            return written
        } finally {
            unfinished.delete()
        }
    }

    /** Keeps the last copy of each day, for the newest [COPIES_KEPT] days that have one. */
    private fun removeOld(zone: ZoneId) {
        val all = all()
        val kept = all.distinctBy { it.at.atZone(zone).toLocalDate() }.take(COPIES_KEPT).toSet()
        // Even deleting leaves a record behind, so their number never goes down by itself. If it did, something got lost,
        // and the older copy may be the only one that still has it.
        all.filter { it !in kept && it.records <= all.first().records }.forEach { it.file.delete() }
    }

    private companion object {
        val NAME = Regex("""copy-(\d{1,18})-(\d{1,18})-(\d{1,9})\.gz""")
    }
}

/** Waits until the file has really reached the phone's storage, so that a dead battery can't leave an empty one. */
private class SyncedOutput(file: File) : FileOutputStream(file) {
    override fun close() {
        if (channel.isOpen) fd.sync()
        super.close()
    }
}

/** Saves a copy on the phone and makes room by removing the oldest. Once started it finishes, or leaves no trace. */
suspend fun LabStore.saveCopy(copies: PhoneCopies, at: OffsetDateTime) = withContext(Dispatchers.IO + NonCancellable) {
    val written = copies.add(this@saveCopy, at)
    edit { backedUp(at, written.rev, automatic = true) }
}
