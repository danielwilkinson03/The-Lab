package com.thelab.claude

import android.annotation.SuppressLint
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Which kinds of data the relay may hold. */
@Serializable
data class Sections(
    val nutrition: Boolean,
    val weight: Boolean,
    val goals: Boolean,
    /** Off for a connection from before habits could be sent: the owner never agreed to them. */
    val habits: Boolean = false,
    /** Off for a connection from before workouts could be sent, for the same reason. */
    val workouts: Boolean = false,
)

/** What the phone remembers about its relay. The relay itself keeps track of how far the copy has got. */
@Serializable
data class Connection(
    /** Such as `https://relay.example`, without a slash at the end. */
    val address: String,
    /** The phone's key, encrypted by a [KeyLock]. */
    val lockedKey: String,
    val phase: Phase,
    /** What the owner chose. */
    val sections: Sections,
    /** What the relay last confirmed. While it differs from [sections], switched-off data may still be there. */
    val confirmed: Sections? = null,
    /** The sync that was started last, to carry on with if it was cut off. */
    val running: RunningSync? = null,
    /** The app's change number that the copy has reached. `null` until the first sync has finished. */
    val syncedRev: Long? = null,
    /** When the last finished sync started, by the relay's clock. */
    val copiedAt: String? = null,
    /** Why the last try failed, or `null` if it worked. */
    val problem: Problem? = null,
    /** The phone's data was replaced from a backup, so the next sync must be a full one. */
    val startOver: Boolean = false,
    /** The [SENT_KINDS] of the app that made the copy. After an update that sends more, everything goes once more. */
    val kinds: Int = 1,
) {
    @Serializable
    enum class Phase {
        @SerialName("connected") CONNECTED,
        /** The relay no longer accepts this phone, because a new setup code was made. */
        @SerialName("cut_off") CUT_OFF,
        /** The owner disconnected, but the relay hasn't confirmed that the copy is gone. */
        @SerialName("disconnecting") DISCONNECTING,
    }
}

@Serializable
data class RunningSync(val id: String, val full: Boolean, val from: Long, val to: Long, val kinds: Int = 1)

@Serializable
enum class Problem {
    @SerialName("unreachable") UNREACHABLE,
    /** The relay answered, but it had trouble of its own. */
    @SerialName("relay_failed") RELAY_FAILED,
    /** The relay turned down what this version of the app sent, so trying again won't help. */
    @SerialName("refused") REFUSED,
    /** The phone can't open its key any more, such as after moving to a new phone, so it can't delete the copy. */
    @SerialName("key_lost") KEY_LOST,
    @SerialName("phone_failed") PHONE_FAILED,
}

/** A setup the relay hasn't said yes to. If its answer got lost, only the same key gets in again. */
@Serializable
data class SetupTry(val address: String, val lockedKey: String)

/** Saves the [Connection] on the phone, apart from the logged data, so a backup never contains it. */
class ConnectionStore(context: Context) {
    private val file = context.getSharedPreferences("claude_connection", Context.MODE_PRIVATE)
    private val current = MutableStateFlow(load("connection", Connection.serializer()))

    /** `null` when nothing is connected. */
    val connection: StateFlow<Connection?> = current.asStateFlow()

    /** Changes what is saved and returns it. It is on the phone's storage before this returns. */
    @Synchronized
    fun update(change: (Connection?) -> Connection?): Connection? {
        val new = change(current.value)
        if (new == current.value) return new
        save("connection", new, Connection.serializer())
        current.value = new
        return new
    }

    var setupTry: SetupTry?
        get() = load("setup_try", SetupTry.serializer())
        set(value) = save("setup_try", value, SetupTry.serializer())

    private fun <T : Any> load(name: String, type: KSerializer<T>): T? =
        file.getString(name, null)?.let { SavedJson.decodeFromString(type, it) }

    @SuppressLint("ApplySharedPref", "UseKtx") // A sync or disconnect must never go ahead on something that wasn't saved.
    private fun <T : Any> save(name: String, value: T?, type: KSerializer<T>) {
        val json = value?.let { SavedJson.encodeToString(type, it) }
        check(file.edit().putString(name, json).commit()) { "The connection could not be saved" }
    }

    private companion object {
        val SavedJson = Json { ignoreUnknownKeys = true }
    }
}
