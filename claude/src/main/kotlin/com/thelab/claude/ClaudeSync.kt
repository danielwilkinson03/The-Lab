package com.thelab.claude

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.thelab.claude.Connection.Phase
import com.thelab.core.data.LabStore
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.RawRecord
import com.thelab.core.data.preferences
import com.thelab.core.data.receiveProposals
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Asks Android to run [ClaudeSync.run] in the background, also after the app is closed. */
interface SyncSchedule {
    /** Soon, and again later for as long as it fails. */
    fun soon()

    /** Every few hours, so the copy's date stays current. */
    fun regularly()

    fun stop()
}

/** A code for connecting Claude. It works once, until [expiresAt]. */
@Serializable
data class SignInCode(val code: String, @SerialName("expires_at") val expiresAt: String)

/**
 * Keeps the owner's private relay in step with the phone, so that Claude can read it. The phone holds the
 * original: nothing here can change what was logged, and what Claude suggests only waits for the owner. docs/SYNC_FORMAT.md describes the steps.
 */
class ClaudeSync(
    private val store: LabStore,
    private val saved: ConnectionStore,
    private val keys: KeyLock,
    private val schedule: SyncSchedule,
    private val now: () -> OffsetDateTime = OffsetDateTime::now,
    private val relayAt: (String) -> Relay = ::HttpRelay,
) {
    /** Outlives any screen, so that leaving one can't stop a sync or a disconnect halfway. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val oneAtATime = Mutex()

    val connection: StateFlow<Connection?> get() = saved.connection

    /** The app-wide change number. The copy is behind while it is above [Connection.syncedRev]. */
    fun latestRev() = store.watch { rev }

    /** Call once when the app starts. From then on, every save is followed by a sync. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun keepUpToDate() {
        // "Force stop" in Android's settings also throws away what was scheduled.
        if (connection.value?.phase == Phase.CONNECTED) schedule.regularly()
        if (connection.value?.phase == Phase.DISCONNECTING) schedule.soon()
        scope.launch {
            connection.map { it?.phase == Phase.CONNECTED }.distinctUntilChanged()
                .flatMapLatest { connected -> if (connected) latestRev() else emptyFlow() }
                // Damaged data is explained on the backup card. It must not close the app from here.
                .retryWhen { _, _ -> delay(60_000); true }
                .collect { rev ->
                    val now = connection.value
                    if (now != null && (rev != now.syncedRev || now.sections != now.confirmed)) schedule.soon()
                }
        }
    }

    /**
     * Fetches what Claude suggested, without waiting for the next sync. Call when the app comes to the front. While
     * something else is going on with the relay it does nothing, because every sync begins with this too.
     */
    fun checkSuggestions(): Job = scope.launch {
        val now = connection.value?.takeIf { it.phase == Phase.CONNECTED } ?: return@launch
        if (!oneAtATime.tryLock()) return@launch
        try {
            fetchProposals(now)
        } finally {
            oneAtATime.unlock()
        }
    }

    /** Runs [block] to its end, even when the screen that asked is gone. */
    suspend fun <T> finishEvenIfClosed(block: suspend ClaudeSync.() -> T): T = scope.async { block() }.await()

    /**
     * Connects this phone with a setup code. Throws [RelayRefused] if the code is wrong or used, and any other
     * [IOException] if there was no answer. In both cases it can simply be called again.
     *
     * @param sections asked once the relay has said yes, so that a switch flipped while waiting still counts.
     */
    suspend fun connect(address: String, setupCode: String, sections: () -> Sections) = oneAtATime.withLock {
        val before = connection.value
        // A phone that was cut off keeps its old key until the new one works, because it can still delete the copy.
        check(before == null || (before.phase == Phase.CUT_OFF && before.address == address)) { "Disconnect first" }
        val key = saved.setupTry?.takeIf { it.address == address }?.let { keys.open(it.lockedKey) } ?: newPhoneKey()
        val locked = keys.lock(key)
        saved.setupTry = SetupTry(address, locked)
        relayAt(address).call("POST", "pair", buildJsonObject { put("setup_code", setupCode.trim()); put("phone_key", key) }, key = null)
        saved.update { now ->
            // If the owner chose to disconnect while waiting, the new key is what can delete the copy.
            if (now?.phase == Phase.DISCONNECTING) now.copy(lockedKey = locked)
            else Connection(address, locked, Phase.CONNECTED, sections())
        }
        saved.setupTry = null
        schedule.regularly()
        schedule.soon()
    }

    /** Takes effect here at once, and on the relay with the next sync, which deletes what was switched off. */
    fun setSections(sections: Sections) {
        saved.update { it?.copy(sections = sections) }
        schedule.soon()
    }

    /** From here on nothing is sent. The copy is deleted by the next [run], which is retried until it works. */
    fun disconnect() {
        saved.update { it?.copy(phase = Phase.DISCONNECTING, running = null, problem = null) }
        schedule.soon()
    }

    /** For when the owner deleted the relay itself, so that it can never answer again. */
    fun forget() {
        saved.update { null }
        schedule.stop()
    }

    /** Call after damaged data was replaced from a backup. Its change numbers start over, so the copy can't be carried on with. */
    fun startOver() {
        val now = saved.update { it?.copy(startOver = true, running = null, syncedRev = null) }
        if (now?.phase == Phase.CONNECTED) schedule.soon()
    }

    suspend fun newSignInCode(): SignInCode = oneAtATime.withLock {
        val now = connection.value ?: throw IOException("Not connected")
        try {
            now.call("POST", "sign-in-code", null, SignInCode.serializer())
        } catch (e: RelayRefused) {
            if (e.status == 401) cutOff(now)
            throw e
        } catch (e: KeyLost) {
            cutOff(now)
            throw IOException(e)
        }
    }

    /**
     * Brings the relay up to date, or finishes a disconnect. Returns false if it should be tried again later.
     * Being stopped at any point is fine: the next run carries on from what the relay already has.
     */
    suspend fun run(): Boolean = oneAtATime.withLock {
        val connection = connection.value ?: return true
        try {
            when (connection.phase) {
                Phase.CONNECTED -> syncUntilComplete()
                Phase.DISCONNECTING -> deleteCopy(connection)
                Phase.CUT_OFF -> true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RelayRefused) {
            when {
                e.status == 401 && e.code == "not_connected" -> true.also { cutOff(connection) }
                e.status >= 500 || e.status == 429 || e.status == 409 -> failed(connection, Problem.RELAY_FAILED)
                else -> true.also { failed(connection, Problem.REFUSED) }
            }
        } catch (_: IOException) {
            failed(connection, Problem.UNREACHABLE)
        } catch (_: KeyLost) {
            if (connection.phase == Phase.CONNECTED) cutOff(connection) else failed(connection, Problem.KEY_LOST)
            true
        } catch (e: Exception) {
            // Never let the background sync close the app while the owner is logging.
            Log.w("ClaudeSync", "Sync failed: ${e.javaClass.simpleName}")
            failed(connection, Problem.PHONE_FAILED)
        }
    }

    private class KeyLost : Exception()

    private fun failed(during: Connection, problem: Problem): Boolean {
        updateSame(during) { it.copy(problem = problem) }
        return false
    }

    private fun cutOff(during: Connection) {
        val now = updateSame(during) { it.copy(phase = Phase.CUT_OFF, running = null, problem = null) }
        // Not after a disconnect that came in meanwhile, which still has to be finished.
        if (now?.phase == Phase.CUT_OFF) schedule.stop()
    }

    /** Changes the connection only if the owner hasn't disconnected or set up another one meanwhile. */
    private fun updateSame(during: Connection, change: (Connection) -> Connection) =
        saved.update { if (it != null && it.lockedKey == during.lockedKey && it.phase == during.phase) change(it) else it }

    /** Every pass sends what changed before it began, so more passes are needed only while the owner is logging. */
    private suspend fun syncUntilComplete(): Boolean {
        repeat(MAX_PASSES) {
            val connection = connection.value
            if (connection?.phase != Phase.CONNECTED) return false
            try {
                val complete = syncOnce(connection)
                // Something could still have changed while the last answer was on its way.
                val now = this.connection.value
                if (complete && now?.sections == connection.sections && now.syncedRev == store.read { rev }) return true
            } catch (_: ChangedMeanwhile) {
                // The owner flipped a switch or disconnected. Begin again with the new choice.
            } catch (e: RelayRefused) {
                // Another sync replaced this one, or the copy isn't where the phone thought. Begin a new one.
                if (e.status != 409) throw e
                updateSame(connection) { it.copy(running = null, syncedRev = if (e.code == "full_sync_needed") null else it.syncedRev) }
            }
        }
        return false
    }

    /** Returns whether the copy is now complete. */
    private suspend fun syncOnce(connection: Connection): Boolean {
        fetchProposals(connection)
        // This also deletes whatever was switched off, before anything else is sent.
        val status = connection.call("PUT", "sections", connection.sections.toJson(), RelayStatus.serializer())
        val sync = connection.running?.takeIf { it.id == status.runningSync?.syncId && (it.full || !connection.startOver) } ?: newSync(status.syncedRev.takeIf { !connection.startOver })
        // Saved first, so that a sync that is cut off can be carried on with.
        // A full sync empties the copy first, so from here on it holds nothing until this one has finished.
        updateSame(connection) {
            it.copy(confirmed = connection.sections, running = sync, syncedRev = if (sync.full) null else it.syncedRev)
        }
        val start = buildJsonObject {
            put("format", 1)
            put("sync_id", sync.id)
            put("mode", if (sync.full) "full" else "changes")
            put("from_rev", sync.from)
            put("to_rev", sync.to)
            put("phone_time", PHONE_TIME.format(now()))
        }
        val progress = connection.call("POST", "start", start, Progress.serializer())
        val records = store.read { changes(sync.from, sync.to) }
            .filter { progress.receivedThrough == null || it.comesAfter(progress.receivedThrough) }
            .filter { it.json != null || !sync.full }
            .mapNotNull { it.outgoing(connection.sections) }
        var parts = progress.partsReceived
        for (part in records.inParts()) {
            checkUnchanged(connection)
            parts++
            val body = buildJsonObject { put("sync_id", sync.id); put("part", parts); put("records", part) }
            connection.call("POST", "records", body, JsonObject.serializer())
        }
        if (connection.sections.habits) {
            checkUnchanged(connection)
            // Before the change number is read below, so a habit ticked meanwhile is sent by another pass.
            val today = now().toLocalDate()
            connection.call("PUT", "habits", store.read { outgoingHabits(sync.id, today) }, JsonObject.serializer())
        }
        checkUnchanged(connection)
        val finish = buildJsonObject { put("sync_id", sync.id); put("parts", parts); put("current_rev", store.read { rev }) }
        val done = connection.call("POST", "finish", finish, Finished.serializer())
        updateSame(connection) {
            // Not if the data was replaced during this sync: what it sent is no longer what the phone has.
            if (it.running?.id != sync.id) it
            else it.copy(running = null, syncedRev = done.syncedRev, copiedAt = done.dataAsOf, problem = null, startOver = it.startOver && !sync.full)
        }
        return done.complete
    }

    private suspend fun newSync(copiedThrough: Long?): RunningSync {
        // Until the owner picks a unit the screens use what is usual in the region. The relay can't know that one.
        if (store.read { get(PREFERENCES) } == null) store.edit { if (get(PREFERENCES) == null) set(PREFERENCES, preferences()) }
        val rev = store.read { rev }
        // A copy that is ahead of the phone belongs to data the phone no longer has.
        val from = copiedThrough?.takeIf { it <= rev }
        return RunningSync(UUID.randomUUID().toString(), full = from == null, from = from ?: 0, to = rev)
    }

    private fun checkUnchanged(connection: Connection) {
        val now = this.connection.value
        if (now?.phase != Phase.CONNECTED || now.sections != connection.sections) throw ChangedMeanwhile()
    }

    private class ChangedMeanwhile : Exception()

    private suspend fun deleteCopy(connection: Connection): Boolean {
        fetchProposals(connection)
        try {
            connection.call("DELETE", "copy", null, JsonObject.serializer())
        } catch (e: RelayRefused) {
            // The relay doesn't know this key at all: a newer setup already emptied the copy this phone made.
            if (e.status != 401 || e.code != "not_connected") throw e
        }
        forget()
        return true
    }

    /**
     * Proposals exist only on the relay until they are saved here, so they are fetched before anything can
     * delete them. Trouble with them never holds up a sync or a disconnect.
     */
    private suspend fun fetchProposals(connection: Connection) {
        try {
            val answers = store.receiveProposals(connection.call("GET", "proposals", null, JsonObject.serializer()), now()) ?: return
            connection.call("POST", "proposals", answers, JsonObject.serializer())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ClaudeSync", "Proposals were not fetched: ${e.javaClass.simpleName}")
        }
    }

    /** Sends a request with this phone's key. */
    private suspend fun <T> Connection.call(method: String, path: String, body: JsonObject?, answer: DeserializationStrategy<T>): T {
        val key = keys.open(lockedKey) ?: throw KeyLost()
        val json: JsonElement = relayAt(address).call(method, path, body, key)
        return try {
            AnswerJson.decodeFromJsonElement(answer, json)
        } catch (e: IllegalArgumentException) {
            throw IOException("That answer isn't from the relay", e)
        }
    }

    companion object {
        private const val MAX_PASSES = 5

        // Lower case xxx writes +00:00 where the usual format writes Z, which the relay refuses.
        private val PHONE_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx")

        @SuppressLint("StaticFieldLeak") // Only ever holds the app itself.
        private var current: Pair<Context, ClaudeSync>? = null

        /** The app's one sync. */
        @Synchronized
        fun of(context: Context): ClaudeSync {
            val app = context.applicationContext
            current?.let { (owner, sync) -> if (owner === app) return sync }
            return ClaudeSync(LabStore.of(app), ConnectionStore(app), PhoneKeyLock, SyncJobs(app)).also { current = app to it }
        }
    }
}

private fun Sections.toJson() = buildJsonObject {
    put("nutrition", nutrition)
    put("weight", weight)
    put("goals", goals)
    put("habits", habits)
    put("workouts", workouts)
}

@Serializable
private data class RelayStatus(
    @SerialName("synced_rev") val syncedRev: Long?,
    @SerialName("running_sync") val runningSync: Progress?,
)

@Serializable
private data class Progress(
    @SerialName("sync_id") val syncId: String,
    @SerialName("parts_received") val partsReceived: Int,
    @SerialName("received_through") val receivedThrough: Place?,
)

@Serializable
private data class Place(val rev: Long, val kind: String, val id: String)

/** The relay's order: by change number, then kind, then id. */
private fun RawRecord.comesAfter(place: Place) =
    compareValuesBy(Place(rev, kind, id), place, Place::rev, Place::kind, Place::id) > 0

@Serializable
private data class Finished(
    @SerialName("synced_rev") val syncedRev: Long,
    val complete: Boolean,
    @SerialName("data_as_of") val dataAsOf: String,
)
