package com.thelab.core.data

/*
 * What an import needs to know before it saves anything. It adds records with [Editor.addOnce], under ids that
 * start with a prefix of its own, so that running it again adds nothing twice.
 */

/** Every id ever used for this kind, with false for the ones that were deleted since. */
fun Reader.usedIds(kind: EntryKind<*>): Map<String, Boolean> =
    db.rawQuery("SELECT id, json IS NOT NULL FROM records WHERE kind = ?", arrayOf(kind.name)).use { rows ->
        buildMap { while (rows.moveToNext()) put(rows.getString(0), rows.getInt(1) == 1) }
    }

/** False for data that saving would refuse, to say so before trying. */
fun <T : Any> Kind<T>.accepts(data: T): Boolean = runCatching { toJson(data) }.isSuccess
