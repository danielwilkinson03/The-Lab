package com.thelab.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.OffsetDateTime

/*
 * Things the app does by itself. The owner chooses for each one whether it just happens, is asked first or is off, and
 * can look back at every change and undo it. docs/AUTOMATIONS.md explains how a feature joins in.
 */

/** What the owner chose for an [Automation]. */
@Serializable
enum class AutoMode(val label: String) {
    @SerialName("do_it") DO_IT("Do it"),
    @SerialName("ask") ASK("Ask me first"),
    @SerialName("off") OFF("Off"),
}

/**
 * Something the app can do by itself. List it in the feature's `automations`, and it gets a place on the page.
 *
 * @property id is saved with the owner's choice and with every change. Never change it once released.
 * @property description says in a sentence what it changes, and when.
 * @property modes what the owner can choose from. Leave out [AutoMode.DO_IT] for what must never happen without a tap.
 * @property usual applies until the owner chooses.
 */
class Automation(
    val id: String,
    val label: String,
    val description: String,
    val modes: List<AutoMode> = AutoMode.entries,
    val usual: AutoMode = AutoMode.ASK,
) {
    init {
        checkId(id)
        require(usual in modes) { "the usual choice has to be one of the choices" }
    }
}

/** The owner's choice for one automation, saved under its id with [setMode]. */
val AUTOMATION_CHOICE = KeyedKind("automation_choice", AutomationChoice.serializer(), AutomationChoice::check)

/** Something an automation changed, saved with [doItself] or [doWhenAsked] together with the change itself. */
val AUTOMATIC_CHANGE = EntryKind("automatic_change", AutomaticChange.serializer(), AutomaticChange::check)

@Serializable
data class AutomationChoice(val automation: String, val mode: AutoMode) {
    internal fun check() = checkId(automation)
}

@Serializable
data class AutomaticChange(
    val day: Day,
    val at: Moment,
    /** The [Automation.id]. */
    val automation: String,
    /** What changed, such as "Daily calories went from 2,750 to 2,840". */
    val title: String,
    val why: String,
    /** False when the owner said yes to it first. */
    @SerialName("by_itself") val byItself: Boolean,
    val touched: List<Touched>,
    @SerialName("undone_at") val undoneAt: Moment? = null,
) {
    /**
     * One saved record before and after, to be able to undo it. `null` means it wasn't there. For a new version of a goal,
     * program or anything else with an `effective_from`, [before] is the version that applied until then.
     */
    @Serializable
    data class Touched(val kind: String, val id: String, val before: JsonObject?, val after: JsonObject?)

    internal fun check() {
        checkDay(day)
        checkMoment(at)
        undoneAt?.let(::checkMoment)
        checkId(automation)
        require(title.isNotBlank() && why.isNotBlank()) { "a change needs a title and a reason" }
        require(touched.isNotEmpty()) { "a change has to change something" }
    }
}

/** What the owner chose for [automation], or its usual mode. */
fun Reader.modeOf(automation: Automation): AutoMode =
    get(AUTOMATION_CHOICE, automation.id)?.data?.mode?.takeIf { it in automation.modes } ?: automation.usual

fun Editor.setMode(automation: Automation, mode: AutoMode) {
    require(mode in automation.modes) { "${automation.id} can't be set to $mode" }
    set(AUTOMATION_CHOICE, automation.id, AutomationChoice(automation.id, mode))
}

/**
 * Lets [automation] make its [change] without asking, and remembers it for the owner to see and undo. Runs [change] only
 * when the owner has it on [AutoMode.DO_IT]. Returns whether anything changed.
 *
 * Check inside [change] that it is still needed: a job can run twice.
 */
fun Editor.doItself(automation: Automation, title: String, why: String, now: OffsetDateTime, change: Editor.() -> Unit): Boolean =
    modeOf(automation) == AutoMode.DO_IT && remember(automation, title, why, now, byItself = true, change)

/** The same for a change the owner just said yes to, whatever the mode is. */
fun Editor.doWhenAsked(automation: Automation, title: String, why: String, now: OffsetDateTime, change: Editor.() -> Unit): Boolean =
    remember(automation, title, why, now, byItself = false, change)

private fun Editor.remember(automation: Automation, title: String, why: String, now: OffsetDateTime, byItself: Boolean, change: Editor.() -> Unit): Boolean {
    val touched = whatChanges { change() }
    if (touched.isEmpty()) return false
    add(AUTOMATIC_CHANGE, AutomaticChange(now.toLocalDate(), now, automation.id, title, why, byItself, touched))
    return true
}

/** A change for the list. [canUndo] is false once it was undone, or when what it changed was changed again since. */
data class PastChange(val id: String, val data: AutomaticChange, val canUndo: Boolean)

/** Newest first. With [automation], only its own, such as to not repeat what the owner undid. */
fun Reader.automaticChanges(today: LocalDate, limit: Int, automation: Automation? = null): List<PastChange> =
    newestWith(AUTOMATIC_CHANGE, "\"automation\":\"${automation?.let { "${it.id}\"" }.orEmpty()}", limit)
        .map { PastChange(it.id, it.data, undoOf(it.data, today) != null) }

/**
 * Puts back everything the change did, or nothing. Returns false when that isn't possible any more. Past days keep what
 * applied on them: a new version that has already started is followed by one like the version before it, from today.
 */
fun Editor.undoAutomatic(id: String, now: OffsetDateTime): Boolean {
    val change = get(AUTOMATIC_CHANGE, id)?.data ?: return false
    val undo = undoOf(change, now.toLocalDate()) ?: return false
    undo.forEach { putBack(it.kind, it.id ?: newId(), it.json) }
    change(AUTOMATIC_CHANGE, id, change.copy(undoneAt = now))
    return true
}

/** What to save to undo one record. A `null` [id] makes a new one, and a `null` [json] deletes it. */
private class PutBack(val kind: String, val id: String?, val json: JsonObject?)

/** `null` when any part of [change] can't be undone. */
private fun Reader.undoOf(change: AutomaticChange, today: LocalDate): List<PutBack>? {
    if (change.undoneAt != null) return null
    return change.touched.map { undoOf(it, today) ?: return null }
}

private fun Reader.undoOf(touched: AutomaticChange.Touched, today: LocalDate): PutBack? {
    val (kind, id, before, after) = touched
    // Workouts were done in it, so it is history now.
    if (kind == LIGHTER_WEEK.name && wasUsed(id, today)) return null
    if (kind == EASE_BACK.name && easedSince(id)) return null
    val start = (after ?: before)?.startsOn()
    val asItWas = PutBack(kind, id, before)
    val isUntouched = jsonOf(kind, id) == after
    return when {
        start == null -> asItWas.takeIf { isUntouched }
        // A plan that was dropped can come back until the day it would have started.
        after == null -> asItWas.takeIf { isUntouched && start > today }
        start > today -> PutBack(kind, id, null).takeIf { isUntouched }
        // It counts by what applies, not by which record: undoing a later change leaves a new version that says the same.
        before == null || versionBefore(kind, after, today)?.withoutStart() != after.withoutStart() -> null
        else -> PutBack(kind, null, JsonObject(before + (STARTS to JsonPrimitive(today.toString()))))
    }
}

private const val STARTS = "effective_from"

internal fun JsonObject.startsOn(): LocalDate? = (this[STARTS] as? JsonPrimitive)?.content?.let(LocalDate::parse)

private fun JsonObject.withoutStart() = this - STARTS

/** Kinds that hold versions of several things, and the field that says which one. */
private val SEVERAL = mapOf(HABIT.name to "habit_id", PROGRAM.name to "program_id")

/** The version of the same thing as [version] that applies on [day]. */
internal fun Reader.versionBefore(kind: String, version: JsonObject, day: LocalDate): JsonObject? {
    val field = SEVERAL[kind]
    return raw("kind = ? AND day <= ? AND json IS NOT NULL", arrayOf(kind, day.toString()), "day DESC, rev DESC, id DESC").asSequence()
        .map { parsed(it.json!!) }
        .firstOrNull { field == null || it[field] == version[field] }
}

private fun Reader.jsonOf(kind: String, id: String): JsonObject? =
    raw("kind = ? AND id = ?", arrayOf(kind, id), "rev").firstOrNull()?.json?.let(::parsed)

internal fun parsed(json: String) = LabJson.decodeFromString(JsonObject.serializer(), json)
