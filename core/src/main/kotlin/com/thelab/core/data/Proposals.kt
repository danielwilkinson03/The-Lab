package com.thelab.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import java.time.DateTimeException
import java.time.LocalDate
import java.time.OffsetDateTime

/*
 * Changes Claude suggests. They arrive from the relay, wait for the owner, and touch nothing else until
 * approved. How they travel is in docs/SYNC_FORMAT.md under "Proposals".
 */

/** The relay uses the same number, in proposals.ts. */
private const val DAYS_TO_ANSWER = 14L

/** New targets without a start date, because they start on the day they are approved. */
@Serializable
private data class NewTargets(
    @SerialName("every_day") val everyDay: Nutrients,
    @SerialName("training_day") val trainingDay: Nutrients?,
    @SerialName("rest_day") val restDay: Nutrients?,
) {
    fun from(day: LocalDate) = Targets(day, everyDay, trainingDay, restDay)
}

/** A habit as it should be. A new one has no [habitId] yet, and it starts on the day it is approved, like a change does. */
@Serializable
private data class NewHabit(
    @SerialName("habit_id") val habitId: String?,
    val name: String,
    val weekdays: List<Weekday>?,
    @SerialName("times_a_week") val timesAWeek: Int?,
    val auto: AutoTick?,
    val paused: Boolean,
    val goal: HabitGoal? = null,
) {
    fun from(day: LocalDate, newId: String) = Habit(day, habitId ?: newId, name, weekdays, timesAWeek, auto, paused, goal)
}

/**
 * A program as it should be. A routine or planned exercise without an [id] is new. The owner's notes aren't in here,
 * because Claude never sees them.
 */
@Serializable
private data class NewProgram(
    @SerialName("program_id") val programId: String?,
    val name: String,
    val order: Program.Order,
    @SerialName("cycle_weeks") val cycleWeeks: Int,
    /** Which week of the cycle the day of approval is in, or `null` to go on counting as before. */
    @SerialName("week_now") val weekNow: Int?,
    /** Also makes it the program the owner follows. */
    val follow: Boolean,
    val routines: List<NewRoutine>,
) {
    @Serializable
    data class NewRoutine(val id: String?, val name: String, val weekdays: List<Weekday>, val week: Int?, val exercises: List<NewExercise>)

    @Serializable
    data class NewExercise(
        val id: String?,
        @SerialName("exercise_id") val exerciseId: String,
        val exercise: Exercise,
        val sets: List<PlannedSet>,
        val superset: Int?,
        @SerialName("rest_s") val restS: Long?,
        val progression: Progression?,
    )

    /** The whole program. What stays from [now] keeps its notes, and new parts get an id that starts with [newId]. */
    fun from(day: LocalDate, now: Program?, newId: String, weekStart: WeekStart, lighter: List<LighterWeek>): Program {
        val oldRoutines = now?.routines.orEmpty().associateBy { it.id }
        val oldExercises = now?.routines.orEmpty().flatMap { it.exercises }.associateBy { it.id }
        val new = Program(
            effectiveFrom = day,
            programId = programId ?: newId,
            name = name,
            order = order,
            cycleWeeks = cycleWeeks,
            cycleStart = now?.cycleStart ?: day,
            archived = now?.archived == true && !follow,
            routines = routines.mapIndexed { r, routine ->
                Routine(
                    id = routine.id ?: "$newId-$r",
                    name = routine.name,
                    weekdays = routine.weekdays,
                    week = routine.week,
                    note = oldRoutines[routine.id]?.note,
                    exercises = routine.exercises.mapIndexed { e, exercise ->
                        val old = oldExercises[exercise.id]
                        PlannedExercise(
                            id = exercise.id ?: "$newId-$r-$e",
                            exerciseId = exercise.exerciseId,
                            exercise = old?.exercise?.takeIf { old.exerciseId == exercise.exerciseId } ?: exercise.exercise,
                            sets = exercise.sets,
                            superset = exercise.superset,
                            restS = exercise.restS,
                            note = old?.note,
                            progression = exercise.progression,
                        )
                    },
                )
            },
        )
        return (if (weekNow != null) new.withWeekNow(weekNow, day, weekStart, lighter) else new).tidy()
    }
}

/** What approving a proposal would do now, for showing before and after. */
sealed interface ProposedChange {
    /** [dayNow] is the day it counts toward, without it. */
    data class AddFood(val entry: FoodEntry, val dayNow: FoodDay) : ProposedChange

    /** [nameTaken] when the owner already has a recipe called that. Both are kept if they approve it anyway. */
    data class AddRecipe(val recipe: Recipe, val nameTaken: Boolean) : ProposedChange

    /** [planned] are targets the owner already set for a later day. They still take over then. */
    data class SetTargets(val targets: Targets, val now: Targets?, val planned: Targets?) : ProposedChange

    /** [now] is the habit as it stands, or `null` for a new one. */
    data class SetHabit(val habit: Habit, val now: Habit?) : ProposedChange

    /**
     * [now] is the program as it stands, or `null` for a new one. [follow] is true when it also becomes the program the
     * owner follows, in place of [following].
     */
    data class SetProgram(val program: Program, val now: Program?, val follow: Boolean, val following: Program?) : ProposedChange

    /** It can't be applied any more, because what it was based on has changed. */
    data class OutOfDate(val what: ProposalSubject) : ProposedChange
}

/** What a proposal is about. */
enum class ProposalSubject { FOOD, RECIPE, TARGETS, HABIT, PROGRAM }

data class WaitingProposal(val id: String, val at: OffsetDateTime, val reason: String, val change: ProposedChange)

/** The proposals to answer, oldest first. */
fun Reader.waitingProposals(now: OffsetDateTime): List<WaitingProposal> =
    all(PROPOSAL).filter { it.data.isWaiting(now) }
        .map { WaitingProposal(it.id, it.data.at, it.data.reason, whatItWouldDo(it.id, it.data, now.toLocalDate())) }

/** One that was answered or expired. [name] is that of the food, recipe, habit or program, or `null` for new targets. */
data class EarlierProposal(val id: String, val subject: ProposalSubject, val name: String?, val status: Proposal.Status, val at: OffsetDateTime)

/** Newest first, by when each was answered or ran out. */
fun Reader.earlierProposals(now: OffsetDateTime, limit: Int): List<EarlierProposal> =
    all(PROPOSAL).filter { !it.data.isWaiting(now) }.map { (id, _, data) ->
        val status = if (data.status == Proposal.Status.WAITING) Proposal.Status.EXPIRED else data.status
        val name = when (val change = data.read()) {
            is FoodEntry -> change.name
            is Recipe -> change.name
            is NewHabit -> change.name
            is NewProgram -> change.name
            else -> null
        }
        EarlierProposal(id, data.subject, name, status, data.decidedAt ?: data.at.plusDays(DAYS_TO_ANSWER))
    }.sortedByDescending { it.at.toInstant() }.take(limit)

private fun Proposal.isWaiting(now: OffsetDateTime) =
    status == Proposal.Status.WAITING && now.isBefore(at.plusDays(DAYS_TO_ANSWER))

private val Proposal.subject
    get() = when (type) {
        FOOD_ENTRY.name -> ProposalSubject.FOOD
        RECIPE.name -> ProposalSubject.RECIPE
        HABIT.name -> ProposalSubject.HABIT
        PROGRAM.name -> ProposalSubject.PROGRAM
        else -> ProposalSubject.TARGETS
    }

/** The id a new record gets. It comes from the proposal, so one proposal can never become two of them. */
private fun newId(proposalId: String) = "proposal-$proposalId"

private fun Reader.whatItWouldDo(id: String, proposal: Proposal, today: LocalDate): ProposedChange = when (val change = proposal.read()) {
    is FoodEntry -> ProposedChange.AddFood(change, foodDays(change.day, change.day).single())
    is Recipe -> ProposedChange.AddRecipe(change, nameTaken = all(RECIPE).any { it.data.name.equals(change.name, ignoreCase = true) })
    is NewTargets -> {
        val now = inForce(TARGETS, today)
        if (now?.rev != proposal.baseRev) ProposedChange.OutOfDate(proposal.subject)
        else ProposedChange.SetTargets(
            targets = change.from(today),
            now = now?.data,
            planned = all(TARGETS).firstOrNull { it.data.effectiveFrom > today }?.data,
        )
    }
    is NewHabit -> {
        val new = change.from(today, newId(id))
        val versions = all(HABIT)
        val now = versions.lastOrNull { it.data.habitId == new.habitId }
        val nameIsTaken = versions.associate { it.data.habitId to it.data.name }.any { (other, name) -> other != new.habitId && name.equals(new.name, ignoreCase = true) }
        if (now?.rev != proposal.baseRev || nameIsTaken) ProposedChange.OutOfDate(proposal.subject)
        else ProposedChange.SetHabit(new, now?.data)
    }
    is NewProgram -> {
        val now = all(PROGRAM).lastOrNull { it.data.programId == change.programId }
        val following = activeProgram(today)?.data
        if (now?.rev != proposal.baseRev) ProposedChange.OutOfDate(proposal.subject)
        else ProposedChange.SetProgram(
            program = change.from(today, now?.data, newId(id), preferences().weekStartsOn, lighterWeeks()),
            now = now?.data,
            follow = change.follow && (now == null || following?.programId != change.programId),
            following = following,
        )
    }
    else -> ProposedChange.OutOfDate(proposal.subject)
}

/** The change in its own type, or `null` if this version of the app can't read or save it. */
private fun Proposal.read(): Any? = orNull {
    when (type) {
        FOOD_ENTRY.name -> LabJson.decodeFromJsonElement<FoodEntry>(change).also(FoodEntry::check)
        RECIPE.name -> LabJson.decodeFromJsonElement<Recipe>(change).also(Recipe::check)
        TARGETS.name -> LabJson.decodeFromJsonElement<NewTargets>(change).also { it.from(at.toLocalDate()).check() }
        HABIT.name -> LabJson.decodeFromJsonElement<NewHabit>(change).also {
            require((it.habitId == null) == (baseRev == null)) { "only a new habit is based on nothing" }
            it.from(at.toLocalDate(), newId("checked")).check()
        }
        PROGRAM.name -> LabJson.decodeFromJsonElement<NewProgram>(change).also {
            require((it.programId == null) == (baseRev == null)) { "only a new program is based on nothing" }
            require(it.weekNow == null || it.weekNow in 1..it.cycleWeeks) { "that week isn't in the cycle" }
            it.from(at.toLocalDate(), null, newId(PLACEHOLDER), WeekStart.MONDAY, emptyList()).check()
        }
        else -> null
    }
}

/** As long as an id from the relay. */
private const val PLACEHOLDER = "00000000-0000-0000-0000-000000000000"

/** `null` for anything malformed or outside the limits, such as a date that doesn't exist. */
private inline fun <T> orNull(block: () -> T): T? = try {
    block()
} catch (_: IllegalArgumentException) { // Covers SerializationException too.
    null
} catch (_: DateTimeException) {
    null
}

/**
 * Applies a proposal and marks it approved in one save, so a crash or a second tap can't apply it twice.
 * Returns false, and changes nothing, if it was already answered, expired or is out of date.
 */
suspend fun LabStore.approve(id: String, now: OffsetDateTime): Boolean = edit {
    val proposal = get(PROPOSAL, id)?.data
    if (proposal == null || !proposal.isWaiting(now)) return@edit false
    when (val change = whatItWouldDo(id, proposal, now.toLocalDate())) {
        is ProposedChange.AddFood -> addOnce(FOOD_ENTRY, newId(id), change.entry)
        is ProposedChange.AddRecipe -> addOnce(RECIPE, newId(id), change.recipe)
        is ProposedChange.SetTargets -> addVersion(TARGETS, change.targets)
        is ProposedChange.SetHabit -> saveHabit(change.habit)
        is ProposedChange.SetProgram -> {
            saveProgram(change.program, now.toLocalDate())
            if (change.follow) follow(change.program.programId, now.toLocalDate())
        }
        is ProposedChange.OutOfDate -> return@edit false
    }
    answer(id, proposal, Proposal.Status.APPROVED, now)
    true
}

/** Turns a proposal down. One that is out of date counts as expired, so Claude doesn't learn that it was a bad idea. */
suspend fun LabStore.reject(id: String, now: OffsetDateTime) = edit {
    val proposal = get(PROPOSAL, id)?.data
    if (proposal != null && proposal.status == Proposal.Status.WAITING) {
        val usable = proposal.isWaiting(now) && whatItWouldDo(id, proposal, now.toLocalDate()) !is ProposedChange.OutOfDate
        answer(id, proposal, if (usable) Proposal.Status.REJECTED else Proposal.Status.EXPIRED, now)
    }
}

private fun Editor.answer(id: String, proposal: Proposal, status: Proposal.Status, now: OffsetDateTime) =
    change(PROPOSAL, id, proposal.copy(status = status, decidedAt = now))

/** A proposal as the relay sends it. */
@Serializable
private data class Received(
    val id: String,
    val type: String,
    val change: JsonObject,
    val reason: String,
    @SerialName("base_rev") val baseRev: Long?,
    val at: Moment,
) {
    fun asWaiting() = Proposal(type, change, reason, baseRev, Proposal.Status.WAITING, at, null)
}

/**
 * Saves the proposals in the relay's [answer] to `GET /sync/v1/proposals`, and changes nothing else. Returns
 * what to send back with `POST /sync/v1/proposals`, or `null` if there is nothing to say yet.
 *
 * The relay keeps sending a proposal until it hears what became of it, so a lost request sorts itself out
 * the next time. One that this version of the app can't read is left there for a newer one.
 */
suspend fun LabStore.receiveProposals(answer: JsonObject, now: OffsetDateTime): JsonObject? {
    val received = answer.getValue("proposals").jsonArray.mapNotNull {
        orNull {
            LabJson.decodeFromJsonElement<Received>(it).also { sent ->
                require(ID.matches(sent.id))
                PROPOSAL.toJson(sent.asWaiting())
            }
        }
    }
    val answered = edit {
        received.mapNotNull { sent ->
            val new = sent.asWaiting()
            if (get(PROPOSAL, sent.id) == null) {
                if (new.read() == null) return@mapNotNull null
                addOnce(PROPOSAL, sent.id, new)
            }
            val saved = get(PROPOSAL, sent.id)?.data ?: return@mapNotNull null
            if (saved.status == Proposal.Status.WAITING && !saved.isWaiting(now)) answer(sent.id, saved, Proposal.Status.EXPIRED, now)
            get(PROPOSAL, sent.id)?.takeIf { it.data.status != Proposal.Status.WAITING }
        }
    }
    if (answered.isEmpty()) return null
    return buildJsonObject {
        put("answers", buildJsonArray {
            answered.forEach {
                val saved = PROPOSAL.toJson(it.data)
                add(buildJsonObject {
                    put("id", it.id)
                    put("status", saved.getValue("status"))
                    put("decided_at", saved.getValue("decided_at"))
                })
            }
        })
    }
}
