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

/** The types of a [NewMeal] and a [NewPlan]. All other types are named after the kind of record they add. */
private const val MEAL = "meal"
private const val PLANNED_MEAL = "planned_meal"

/** Foods eaten together. Each becomes an entry of its own, so that one of them can be changed or deleted later. */
@Serializable
private data class NewMeal(val foods: List<FoodEntry>) {
    fun check() {
        require(foods.size in 2..20) { "a meal has a few foods" }
        require(foods.distinctBy { it.day to it.at }.size == 1) { "a meal is eaten at one time" }
        foods.forEach(FoodEntry::check)
    }
}

/** Food for later, all for one time. Each becomes a [PLANNED_FOOD] of its own. */
@Serializable
private data class NewPlan(val foods: List<FoodEntry>) {
    fun check() {
        require(foods.size in 1..20) { "a planned meal has a few foods" }
        require(foods.distinctBy { it.day to it.at }.size == 1) { "a meal is planned for one time" }
        foods.forEach(FoodEntry::check)
    }
}

/** A daily goal for water without a start date, because it starts on the day it is approved. */
@Serializable
private data class NewWaterGoal(@SerialName("volume_ul") val volumeUl: Long?)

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

    /** The whole program. What stays from [now] keeps its notes, and new parts get an id that starts with [newId]. */
    fun from(day: LocalDate, now: Program?, newId: String, made: MadeUpExercises, weekStart: WeekStart, off: Standstill): Program {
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
                        val plan = exercise.planned("$newId-$r-$e", made)
                        plan.copy(exercise = old?.exercise?.takeIf { old.exerciseId == plan.exerciseId } ?: plan.exercise, note = old?.note)
                    },
                )
            },
        )
        return (if (weekNow != null) new.withWeekNow(weekNow, day, weekStart, off) else new).tidy()
    }
}

/** A planned exercise in a program or a workout. Without an [exerciseId], [exercise] isn't in the owner's list yet. */
@Serializable
private data class NewExercise(
    val id: String? = null,
    @SerialName("exercise_id") val exerciseId: String?,
    val exercise: Exercise,
    val sets: List<PlannedSet>,
    val superset: Int?,
    @SerialName("rest_s") val restS: Long?,
    val progression: Progression? = null,
) {
    fun planned(newId: String, made: MadeUpExercises): PlannedExercise {
        val (exerciseId, exercise) = if (exerciseId == null) made.idFor(exercise) else exerciseId to exercise
        return PlannedExercise(id ?: newId, exerciseId, exercise, sets, superset, restS, progression = progression)
    }
}

/**
 * Exercises that come with a proposal, because the list doesn't have them. Two mentions of one name are one exercise,
 * and one that the owner made meanwhile is used instead of a second one, or its history would be split.
 */
private class MadeUpExercises(private val own: List<Record<Exercise>>, private val newId: String) {
    /** What has to be saved, by its id. */
    val new = linkedMapOf<String, Exercise>()

    fun idFor(wanted: Exercise): Pair<String, Exercise> {
        fun Exercise.isWanted() = name.equals(wanted.name, ignoreCase = true) && tracking == wanted.tracking
        own.firstOrNull { it.data.isWanted() }?.let { return it.id to it.data }
        new.entries.firstOrNull { it.value.isWanted() }?.let { return it.toPair() }
        return ("$newId-x${new.size}" to wanted).also { (id, exercise) -> new[id] = exercise }
    }
}

/** One workout for one day. It replaces the waiting one with [plannedId], if there is one. */
@Serializable
private data class NewWorkout(
    @SerialName("planned_workout_id") val plannedId: String?,
    val day: Day,
    val name: String,
    @SerialName("program_id") val programId: String?,
    @SerialName("routine_id") val routineId: String?,
    val exercises: List<NewExercise>,
) {
    fun from(newId: String, made: MadeUpExercises) = PlannedWorkout(
        day, name, programId, routineId, exercises.mapIndexed { i, exercise -> exercise.planned("$newId-$i", made) }.withTidySupersets(),
    )
}

@Serializable
private data class NewFollow(@SerialName("program_id") val programId: String?)

/** What is set for some exercises, before and after. The owner's note isn't in here, because Claude never sees it. */
@Serializable
private data class NewSettings(val exercises: List<One>) {
    @Serializable
    data class One(
        @SerialName("exercise_id") val exerciseId: String,
        val exercise: Exercise,
        val was: ExerciseSettings,
        val now: ExerciseSettings,
    )

    fun check() {
        require(exercises.isNotEmpty() && exercises.distinctBy { it.exerciseId }.size == exercises.size) { "each exercise is in there once" }
        exercises.forEach {
            checkId(it.exerciseId)
            it.exercise.check()
            it.now.check()
            require(it.was.note == null && it.now.note == null) { "a note is the owner's own" }
        }
    }
}

/** A bulk, a cut or maintaining, with its targets. Both start on the day it is approved. */
@Serializable
private data class NewPhase(
    val phase: Goal.Phase,
    @SerialName("weekly_change_g") val weeklyChangeG: Long?,
    @SerialName("goal_weight_g") val goalWeightG: Long?,
    val targets: NewTargets,
) {
    fun from(day: LocalDate) = Goal(day, phase, weeklyChangeG, goalWeightG)
}

/** What approving a proposal would do now, for showing before and after. */
sealed interface ProposedChange {
    /** [dayNow] is the day it counts toward, without it. */
    data class AddFood(val entry: FoodEntry, val dayNow: FoodDay) : ProposedChange

    /** Several foods eaten at one time, each saved as its own entry. [dayNow] is the day they count toward, without them. */
    data class AddMeal(val entries: List<FoodEntry>, val dayNow: FoodDay) : ProposedChange

    /** Food for the meal plan. [plannedAlready] is what the plan has for that day, and [dayNow] what was eaten. */
    data class PlanMeal(val entries: List<FoodEntry>, val dayNow: FoodDay, val plannedAlready: List<FoodEntry>) : ProposedChange

    /** [dayNow] is the water of its day, without this drink. */
    data class AddWater(val entry: WaterEntry, val dayNow: WaterDay, val unit: VolumeUnit) : ProposedChange

    /** Either is `null` for no goal. */
    data class SetWaterGoal(val volumeUl: Long?, val nowUl: Long?, val unit: VolumeUnit) : ProposedChange

    /** [nameTaken] when the owner already has a recipe called that. Both are kept if they approve it anyway. */
    data class AddRecipe(val recipe: Recipe, val nameTaken: Boolean) : ProposedChange

    /** [planned] are targets the owner already set for a later day. They still take over then. */
    data class SetTargets(val targets: Targets, val now: Targets?, val planned: Targets?) : ProposedChange

    /** [now] is the habit as it stands, or `null` for a new one. */
    data class SetHabit(val habit: Habit, val now: Habit?) : ProposedChange

    /**
     * [now] is the program as it stands, or `null` for a new one. [follow] is true when it also becomes the program the
     * owner follows, in place of [following]. [newExercises] are added to the owner's list, by their id.
     */
    data class SetProgram(
        val program: Program,
        val now: Program?,
        val follow: Boolean,
        val following: Program?,
        val newExercises: Map<String, Exercise> = emptyMap(),
    ) : ProposedChange

    /** [id] is that of the one it replaces, which is [now] as it stands. [insteadOf] is the routine it takes the place of. */
    data class PlanWorkout(
        val id: String?,
        val workout: PlannedWorkout,
        val now: PlannedWorkout?,
        val insteadOf: Routine?,
        val newExercises: Map<String, Exercise>,
    ) : ProposedChange

    /** Follows [program] instead of [following]. Either is `null` for none. */
    data class Follow(val program: Program?, val following: Program?) : ProposedChange

    data class SetExercises(val exercises: List<One>) : ProposedChange {
        data class One(val id: String, val name: String, val now: ExerciseSettings, val new: ExerciseSettings)
    }

    /** [planned] is a phase the owner already planned for later. It still takes over then. */
    data class StartPhase(val goal: Goal, val now: Goal?, val targets: SetTargets, val planned: Goal?) : ProposedChange

    /** It can't be applied any more, because what it was based on has changed. */
    data class OutOfDate(val what: ProposalSubject) : ProposedChange
}

/** What a proposal is about. */
enum class ProposalSubject { FOOD, MEAL, PLAN, WATER, WATER_GOAL, RECIPE, TARGETS, HABIT, PROGRAM, WORKOUT, FOLLOW, EXERCISES, PHASE }

data class WaitingProposal(val id: String, val at: OffsetDateTime, val reason: String, val change: ProposedChange)

/** The proposals to answer, oldest first. */
fun Reader.waitingProposals(now: OffsetDateTime): List<WaitingProposal> =
    all(PROPOSAL).filter { it.data.isWaiting(now) }
        .map { WaitingProposal(it.id, it.data.at, it.data.reason, whatItWouldDo(it.id, it.data, now.toLocalDate())) }

/** One that was answered or expired. [name] is that of what it was about, or `null` where there is only one of it, such as the targets. */
data class EarlierProposal(val id: String, val subject: ProposalSubject, val name: String?, val status: Proposal.Status, val at: OffsetDateTime)

/** Newest first, by when each was answered or ran out. */
fun Reader.earlierProposals(now: OffsetDateTime, limit: Int): List<EarlierProposal> =
    all(PROPOSAL).filter { !it.data.isWaiting(now) }.map { (id, _, data) ->
        val status = if (data.status == Proposal.Status.WAITING) Proposal.Status.EXPIRED else data.status
        val name = when (val change = data.read()) {
            is FoodEntry -> change.name
            is NewMeal -> change.foods.joinToString { it.name }
            is NewPlan -> change.foods.joinToString { it.name }
            is Recipe -> change.name
            is NewHabit -> change.name
            is NewProgram -> change.name
            is NewWorkout -> change.name
            is NewFollow -> all(PROGRAM).lastOrNull { it.data.programId == change.programId }?.data?.name
            is NewSettings -> change.exercises.joinToString { it.exercise.name }
            else -> null
        }
        EarlierProposal(id, data.subject, name, status, data.decidedAt ?: data.at.plusDays(DAYS_TO_ANSWER))
    }.sortedByDescending { it.at.toInstant() }.take(limit)

private fun Proposal.isWaiting(now: OffsetDateTime) =
    status == Proposal.Status.WAITING && now.isBefore(at.plusDays(DAYS_TO_ANSWER))

private val Proposal.subject
    get() = when (type) {
        FOOD_ENTRY.name -> ProposalSubject.FOOD
        MEAL -> ProposalSubject.MEAL
        PLANNED_MEAL -> ProposalSubject.PLAN
        WATER_ENTRY.name -> ProposalSubject.WATER
        WATER_GOAL.name -> ProposalSubject.WATER_GOAL
        RECIPE.name -> ProposalSubject.RECIPE
        HABIT.name -> ProposalSubject.HABIT
        PROGRAM.name -> ProposalSubject.PROGRAM
        PLANNED_WORKOUT.name -> ProposalSubject.WORKOUT
        ACTIVE_PROGRAM.name -> ProposalSubject.FOLLOW
        EXERCISE_SETTINGS.name -> ProposalSubject.EXERCISES
        GOAL.name -> ProposalSubject.PHASE
        else -> ProposalSubject.TARGETS
    }

/** The id a new record gets. It comes from the proposal, so one proposal can never become two of them. */
private fun newId(proposalId: String) = "proposal-$proposalId"

/** The food that approving [change] logs or plans, by the id that each entry gets. */
fun foodAddedBy(proposalId: String, change: ProposedChange): Map<String, FoodEntry> = when (change) {
    is ProposedChange.AddFood -> mapOf(newId(proposalId) to change.entry)
    is ProposedChange.AddMeal -> change.entries.byId(proposalId)
    is ProposedChange.PlanMeal -> change.entries.byId(proposalId)
    else -> emptyMap()
}

private fun List<FoodEntry>.byId(proposalId: String) = withIndex().associate { (i, entry) -> "${newId(proposalId)}-$i" to entry }

/** The id that a drink gets when its proposal is approved. */
fun waterAddedBy(proposalId: String) = newId(proposalId)

private fun Reader.whatItWouldDo(id: String, proposal: Proposal, today: LocalDate): ProposedChange = when (val change = proposal.read()) {
    is FoodEntry -> ProposedChange.AddFood(change, foodDays(change.day, change.day).single())
    is NewMeal -> change.foods.first().day.let { ProposedChange.AddMeal(change.foods, foodDays(it, it).single()) }
    is NewPlan -> change.foods.first().day.let { day ->
        if (day < today) ProposedChange.OutOfDate(proposal.subject)
        else ProposedChange.PlanMeal(change.foods, foodDays(day, day).single(), between(PLANNED_FOOD, day, day).map { it.data })
    }
    is WaterEntry -> ProposedChange.AddWater(change, waterDays(change.day, change.day).single(), waterSettings().unit)
    is NewWaterGoal -> {
        val now = inForce(WATER_GOAL, today)
        if (now?.rev != proposal.baseRev) ProposedChange.OutOfDate(proposal.subject)
        else ProposedChange.SetWaterGoal(change.volumeUl, now?.data?.volumeUl, waterSettings().unit)
    }
    is Recipe -> ProposedChange.AddRecipe(change, nameTaken = all(RECIPE).any { it.data.name.equals(change.name, ignoreCase = true) })
    is NewTargets -> {
        val now = inForce(TARGETS, today)
        if (now?.rev != proposal.baseRev) ProposedChange.OutOfDate(proposal.subject)
        else newTargets(change, today)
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
        else {
            val made = MadeUpExercises(all(EXERCISE), newId(id))
            ProposedChange.SetProgram(
                program = change.from(today, now?.data, newId(id), made, preferences().weekStartsOn, standstill()),
                now = now?.data,
                follow = change.follow && (now == null || following?.programId != change.programId),
                following = following,
                newExercises = made.new,
            )
        }
    }
    is NewWorkout -> {
        val now = change.plannedId?.let { get(PLANNED_WORKOUT, it) }
        if (now?.rev != proposal.baseRev || change.day < today || now != null && wasStarted(now)) ProposedChange.OutOfDate(proposal.subject)
        else {
            val made = MadeUpExercises(all(EXERCISE), newId(id))
            // Claude doesn't see the note, and the day that a moved workout left stays free.
            val workout = change.from(newId(id), made).let { if (now != null && it.routineId == now.data.routineId) it.copy(movedFrom = now.data.movedFrom, note = now.data.note) else it }
            val routine = programs(today).firstOrNull { it.data.programId == change.programId && !it.data.archived }
                ?.data?.routines?.firstOrNull { it.id == change.routineId }
            ProposedChange.PlanWorkout(
                id = now?.id,
                // Without its routine there is nothing left to take the place of, but the workout itself still fits.
                workout = if (routine == null) workout.copy(programId = null, routineId = null, movedFrom = null) else workout,
                now = now?.data,
                insteadOf = routine,
                newExercises = made.new,
            )
        }
    }
    is NewFollow -> {
        val following = activeProgram(today)?.data
        val program = programs(today).firstOrNull { it.data.programId == change.programId }?.data?.takeIf { !it.archived }
        val isGone = change.programId != null && program == null
        if (inForce(ACTIVE_PROGRAM, today)?.rev != proposal.baseRev || isGone || program?.programId == following?.programId) ProposedChange.OutOfDate(proposal.subject)
        else ProposedChange.Follow(program, following)
    }
    is NewSettings -> {
        val exercises = change.exercises.map { one ->
            val now = get(EXERCISE_SETTINGS, one.exerciseId)?.data ?: ExerciseSettings()
            // A new goal counts from the yes, not from the chat about it.
            val goal = one.now.goal?.let { if (it == one.was.goal) it else it.copy(since = today) }
            val new = one.now.copy(note = now.note, goal = goal)
            one to ProposedChange.SetExercises.One(one.exerciseId, get(EXERCISE, one.exerciseId)?.data?.name ?: one.exercise.name, now, new)
        }
        if (exercises.any { (one, set) -> set.now.copy(note = null) != one.was }) ProposedChange.OutOfDate(proposal.subject)
        else ProposedChange.SetExercises(exercises.map { it.second })
    }
    is NewPhase -> {
        val now = inForce(GOAL, today)
        if (now?.rev != proposal.baseRev) ProposedChange.OutOfDate(proposal.subject)
        else ProposedChange.StartPhase(change.from(today), now?.data, newTargets(change.targets, today), all(GOAL).firstOrNull { it.data.effectiveFrom > today }?.data)
    }
    else -> ProposedChange.OutOfDate(proposal.subject)
}

private fun Reader.newTargets(new: NewTargets, today: LocalDate) = ProposedChange.SetTargets(
    targets = new.from(today),
    now = inForce(TARGETS, today)?.data,
    planned = all(TARGETS).firstOrNull { it.data.effectiveFrom > today }?.data,
)

/** The change in its own type, or `null` if this version of the app can't read or save it. */
private fun Proposal.read(): Any? = orNull {
    when (type) {
        FOOD_ENTRY.name -> LabJson.decodeFromJsonElement<FoodEntry>(change).also(FoodEntry::check)
        MEAL -> LabJson.decodeFromJsonElement<NewMeal>(change).also(NewMeal::check)
        PLANNED_MEAL -> LabJson.decodeFromJsonElement<NewPlan>(change).also(NewPlan::check)
        WATER_ENTRY.name -> LabJson.decodeFromJsonElement<WaterEntry>(change).also(WaterEntry::check)
        WATER_GOAL.name -> LabJson.decodeFromJsonElement<NewWaterGoal>(change).also { WaterGoal(at.toLocalDate(), it.volumeUl).check() }
        RECIPE.name -> LabJson.decodeFromJsonElement<Recipe>(change).also(Recipe::check)
        TARGETS.name -> LabJson.decodeFromJsonElement<NewTargets>(change).also { it.from(at.toLocalDate()).check() }
        HABIT.name -> LabJson.decodeFromJsonElement<NewHabit>(change).also {
            require((it.habitId == null) == (baseRev == null)) { "only a new habit is based on nothing" }
            it.from(at.toLocalDate(), newId("checked")).check()
        }
        PROGRAM.name -> LabJson.decodeFromJsonElement<NewProgram>(change).also {
            require((it.programId == null) == (baseRev == null)) { "only a new program is based on nothing" }
            require(it.weekNow == null || it.weekNow in 1..it.cycleWeeks) { "that week isn't in the cycle" }
            it.from(at.toLocalDate(), null, newId(PLACEHOLDER), MadeUpExercises(emptyList(), newId(PLACEHOLDER)), WeekStart.MONDAY, Standstill.NONE).check()
        }
        PLANNED_WORKOUT.name -> LabJson.decodeFromJsonElement<NewWorkout>(change).also {
            require((it.plannedId == null) == (baseRev == null)) { "only a new workout is based on nothing" }
            it.from(newId(PLACEHOLDER), MadeUpExercises(emptyList(), newId(PLACEHOLDER))).check()
        }
        ACTIVE_PROGRAM.name -> LabJson.decodeFromJsonElement<NewFollow>(change).also { it.programId?.let(::checkId) }
        EXERCISE_SETTINGS.name -> LabJson.decodeFromJsonElement<NewSettings>(change).also(NewSettings::check)
        GOAL.name -> LabJson.decodeFromJsonElement<NewPhase>(change).also {
            it.from(at.toLocalDate()).check()
            it.targets.from(at.toLocalDate()).check()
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
        is ProposedChange.AddFood, is ProposedChange.AddMeal -> foodAddedBy(id, change).forEach { (entryId, entry) -> addOnce(FOOD_ENTRY, entryId, entry) }
        is ProposedChange.PlanMeal -> foodAddedBy(id, change).forEach { (entryId, entry) -> addOnce(PLANNED_FOOD, entryId, entry) }
        is ProposedChange.AddWater -> addOnce(WATER_ENTRY, waterAddedBy(id), change.entry)
        is ProposedChange.SetWaterGoal -> setWaterGoal(now.toLocalDate(), change.volumeUl)
        is ProposedChange.AddRecipe -> addOnce(RECIPE, newId(id), change.recipe)
        is ProposedChange.SetTargets -> addVersion(TARGETS, change.targets)
        is ProposedChange.SetHabit -> saveHabit(change.habit)
        is ProposedChange.SetProgram -> {
            change.newExercises.forEach { (exerciseId, exercise) -> set(EXERCISE, exerciseId, exercise) }
            saveProgram(change.program, now.toLocalDate())
            if (change.follow) follow(change.program.programId, now.toLocalDate())
        }
        is ProposedChange.PlanWorkout -> {
            change.newExercises.forEach { (exerciseId, exercise) -> set(EXERCISE, exerciseId, exercise) }
            if (change.id == null) addOnce(PLANNED_WORKOUT, newId(id), change.workout) else change(PLANNED_WORKOUT, change.id, change.workout)
        }
        is ProposedChange.Follow -> follow(change.program?.programId, now.toLocalDate())
        is ProposedChange.SetExercises -> change.exercises.forEach { set(EXERCISE_SETTINGS, it.id, it.new) }
        is ProposedChange.StartPhase -> startPhase(change.goal, change.targets.targets, now.toLocalDate())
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
