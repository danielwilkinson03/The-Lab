package com.thelab.core.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.DayOfWeek
import java.time.LocalDate

/*
 * What the app saves for lifting. docs/WORKOUTS.md explains how the pieces fit together, and docs/SAVED_DATA.md
 * has the steps for changing a class here.
 *
 * Weights are whole grams, as read off the equipment: one dumbbell, a bar with its plates, or a machine's stack.
 */

/** The owner's own exercises, and changed versions of the app's, saved under the id of the exercise they replace. */
val EXERCISE = KeyedKind("exercise", Exercise.serializer(), Exercise::check)
val EXERCISE_SETTINGS = KeyedKind("exercise_settings", ExerciseSettings.serializer(), ExerciseSettings::check)
val GYM = EntryKind("gym", Gym.serializer(), Gym::check)

/** Versions of every program. [Reader.programs] picks the current one of each. */
val PROGRAM = VersionedKind("program", Program.serializer(), Program::check)
val ACTIVE_PROGRAM = VersionedKind("active_program", ActiveProgram.serializer(), ActiveProgram::check)

/** How many sets a week the owner wants for each muscle. Save with [saveSetGoals]. */
val SET_GOALS = VersionedKind("set_goals", SetGoals.serializer(), SetGoals::check)

/** Workouts for one day, beside the program. [Reader.oneTimeWorkouts] gives those still to do. */
val PLANNED_WORKOUT = EntryKind("planned_workout", PlannedWorkout.serializer(), PlannedWorkout::check)

/** Holds its sets, so that a workout is always saved, changed and undone as a whole. */
val WORKOUT = EntryKind("workout", Workout.serializer(), Workout::check)

/** The lighter weeks the owner took or planned. Never two at the same time: see [planLighterWeek]. */
val LIGHTER_WEEK = EntryKind("lighter_week", LighterWeek.serializer(), LighterWeek::check)

/** Times the owner came back after a break. Save them with the functions in `EaseBack.kt`. */
val EASE_BACK = EntryKind("ease_back", EaseBack.serializer(), EaseBack::check)

@Serializable
enum class Muscle {
    @SerialName("chest") CHEST,
    @SerialName("front_delts") FRONT_DELTS,
    @SerialName("side_delts") SIDE_DELTS,
    @SerialName("rear_delts") REAR_DELTS,
    @SerialName("triceps") TRICEPS,
    @SerialName("biceps") BICEPS,
    @SerialName("forearms") FOREARMS,
    @SerialName("lats") LATS,
    @SerialName("upper_back") UPPER_BACK,
    @SerialName("traps") TRAPS,
    @SerialName("lower_back") LOWER_BACK,
    @SerialName("abs") ABS,
    @SerialName("obliques") OBLIQUES,
    @SerialName("hip_flexors") HIP_FLEXORS,
    @SerialName("quads") QUADS,
    @SerialName("hamstrings") HAMSTRINGS,
    @SerialName("glutes") GLUTES,
    @SerialName("adductors") ADDUCTORS,
    @SerialName("abductors") ABDUCTORS,
    @SerialName("calves") CALVES,
    @SerialName("shins") SHINS,
    @SerialName("neck") NECK,
}

@Serializable
enum class Equipment {
    @SerialName("barbell") BARBELL,
    @SerialName("dumbbell") DUMBBELL,
    @SerialName("cable") CABLE,
    /** Has a weight stack. */
    @SerialName("machine") MACHINE,
    /** A machine that takes loose plates. */
    @SerialName("plate_loaded") PLATE_LOADED,
    @SerialName("smith_machine") SMITH_MACHINE,
    @SerialName("bodyweight") BODYWEIGHT,
    @SerialName("kettlebell") KETTLEBELL,
    @SerialName("ez_bar") EZ_BAR,
    @SerialName("trap_bar") TRAP_BAR,
    @SerialName("band") BAND,
    @SerialName("other") OTHER,
}

/** What to write down for a set. */
@Serializable
enum class Tracking {
    /** The weight can stay empty, such as for a band. */
    @SerialName("weight_reps") WEIGHT_REPS,
    /** The weight is what was added to the body, negative when a machine or band helped, and usually empty. */
    @SerialName("bodyweight_reps") BODYWEIGHT_REPS,
    /** Seconds, with an optional weight. */
    @SerialName("time") TIME,
    /** Distance, seconds or both, with an optional weight. */
    @SerialName("distance_time") DISTANCE_TIME,
}

@Serializable
data class Exercise(
    val name: String,
    @SerialName("main_muscle") val mainMuscle: Muscle,
    @SerialName("other_muscles") val otherMuscles: List<Muscle>,
    val equipment: Equipment,
    val tracking: Tracking,
    /** Counts as time and distance, never as sets for a muscle. Ask [isCardio] instead: older workouts don't have this. */
    val cardio: Boolean = false,
) {
    internal fun check() {
        checkName(name)
        require(mainMuscle !in otherMuscles && otherMuscles.distinct() == otherMuscles) { "a muscle is listed twice" }
    }
}

/** What the owner set for one exercise everywhere, saved under the exercise's id. `null` leaves it to the app. */
@Serializable
data class ExerciseSettings(
    /** Such as "seat on 4". Shown each time the exercise comes up. */
    val note: String? = null,
    /** Used where the program doesn't say how long to rest. */
    @SerialName("rest_s") val restS: Long? = null,
    /** What percentages in a program are taken of. */
    @SerialName("max_g") val maxG: Long? = null,
    /** False when the owner doesn't want suggested weights here. */
    val suggest: Boolean = true,
    /** When to add weight, where the program doesn't have a rule of its own. */
    val progression: Progression? = null,
    /** What the owner wants to lift once. */
    val goal: LiftGoal? = null,
) {
    internal fun check() {
        require(note == null || note.isNotBlank()) { "an empty note is no note" }
        checkSeconds(restS)
        maxG?.let(::checkWeight)
        progression?.check()
        goal?.check()
    }
}

/** @property since the day it was set. Lifting the weight counts from then on, so that a goal can also be to get back to it. */
@Serializable
data class LiftGoal(@SerialName("weight_g") val weightG: Long, val since: Day) {
    internal fun check() {
        checkWeight(weightG)
        checkDay(since)
    }
}

/** The owner's rule for the next weight. The app only suggests with it, and never changes a program. */
@Serializable
data class Progression(
    val method: Method = Method.REPS_THEN_WEIGHT,
    /** How much to add. `null` is the usual 2.5 kg or 5 lb. The gym decides which weights near that exist. */
    @SerialName("step_g") val stepG: Long? = null,
    /** How many good workouts in a row it takes to go up. */
    @SerialName("good_workouts") val goodWorkouts: Int = 1,
    /** After how many bad workouts in a row to go down, or `null` for never. */
    @SerialName("bad_workouts") val badWorkouts: Int? = 3,
    /** How much to go down, in tenths of a percent: 100 is 10%. */
    @SerialName("back_off_tenths") val backOffTenths: Long = 100,
) {
    @Serializable
    enum class Method {
        /** First more reps, up to the most the program asks for, and then more weight. */
        @SerialName("reps_then_weight") REPS_THEN_WEIGHT,
        /** More weight as soon as every set has the least reps the program asks for. */
        @SerialName("weight") WEIGHT,
    }

    internal fun check() {
        stepG?.let(::checkWeight)
        require(goodWorkouts in 1..20 && (badWorkouts == null || badWorkouts in 1..20)) { "number of workouts is out of range" }
        require(backOffTenths in 1..900) { "percentage is out of range" }
    }
}

/** What can be loaded at one gym. */
@Serializable
data class Gym(
    val name: String,
    /** What its plates and dumbbells are marked in, which can differ from the owner's own unit. */
    @SerialName("weight_unit") val weightUnit: WeightUnit,
    val bars: List<Bar>,
    val plates: List<Plate>,
    /** Every weight on the rack, for one dumbbell. */
    @SerialName("dumbbells_g") val dumbbellsG: List<Long>,
    val machines: List<Machine>,
    /** Kinds of equipment it doesn't have. Bars and dumbbells aren't in here: those are just not listed. */
    val lacks: List<Equipment> = emptyList(),
    /** Exercises that can't be done here although their kind of equipment is there, such as one machine that is missing. */
    @SerialName("missing_exercises") val missingExercises: List<String> = emptyList(),
) {
    /** The first one that matches an exercise's [equipment] is its usual bar. */
    @Serializable
    data class Bar(val name: String, val equipment: Equipment, @SerialName("weight_g") val weightG: Long)

    /** @property pairs how many can go on each side, or `null` for as many as needed. */
    @Serializable
    data class Plate(@SerialName("weight_g") val weightG: Long, val pairs: Int?)

    /**
     * The weights one exercise can be set to here. A cable or a stack has [weightsG]. A machine that takes plates has
     * [emptyG], and so does an exercise that uses a different bar than usual. This goes before the gym's [bars].
     */
    @Serializable
    data class Machine(
        @SerialName("exercise_id") val exerciseId: String,
        @SerialName("weights_g") val weightsG: List<Long>?,
        @SerialName("empty_g") val emptyG: Long?,
        /** True when plates go on one end only, such as on a T-bar row. */
        @SerialName("one_end") val oneEnd: Boolean = false,
    )

    internal fun check() {
        checkName(name)
        bars.forEach {
            checkName(it.name)
            checkLoad(it.weightG)
        }
        plates.forEach {
            checkWeight(it.weightG)
            require(it.pairs == null || it.pairs in 1..100) { "number of plates is out of range" }
        }
        dumbbellsG.forEach(::checkWeight)
        machines.forEach {
            checkId(it.exerciseId)
            require((it.weightsG == null) != (it.emptyG == null)) { "a machine has a stack or takes plates" }
            it.weightsG?.forEach(::checkWeight)
            it.emptyG?.let(::checkLoad)
        }
        require(machines.distinctBy { it.exerciseId }.size == machines.size) { "an exercise has two machines" }
        missingExercises.forEach(::checkId)
    }

    private fun checkLoad(grams: Long) = require(grams in 0..1_000_000) { "weight is out of range" }
}

/**
 * A training program as the owner wrote it. A change adds a version with the same [programId], so there is always a
 * record of what the plan was. Workouts carry their own copy of the plan and never look back here.
 */
@Serializable
data class Program(
    @SerialName("effective_from") val effectiveFrom: Day,
    @SerialName("program_id") val programId: String,
    val name: String,
    val order: Order,
    /** In the order they are done. A block of several weeks can also simply be a longer list. */
    val routines: List<Routine>,
    /** How many different weeks there are before the first one comes back. Only for [Order.WEEKDAYS]. */
    @SerialName("cycle_weeks") val cycleWeeks: Int = 1,
    /** Any day in a first week. Needed when there is more than one week. */
    @SerialName("cycle_start") val cycleStart: Day? = null,
    /** Put away by the owner. It stays saved, because it is history. */
    val archived: Boolean = false,
) {
    @Serializable
    enum class Order {
        /** Whatever comes after the last one done, whenever that is. */
        @SerialName("next_in_line") NEXT_IN_LINE,
        @SerialName("weekdays") WEEKDAYS,
    }

    internal fun check() {
        checkDay(effectiveFrom)
        checkId(programId)
        checkName(name)
        require(cycleWeeks in 1..52) { "number of weeks is out of range" }
        require(cycleWeeks == 1 || cycleStart != null) { "a cycle of weeks needs a start" }
        cycleStart?.let(::checkDay)
        routines.forEach {
            it.check()
            require(it.week == null || it.week in 1..cycleWeeks) { "a routine is in a week that doesn't exist" }
        }
        checkDifferent(routines.map { it.id } + routines.flatMap { routine -> routine.exercises.map { it.id } })
    }
}

/** One planned workout, such as "Push A". */
@Serializable
data class Routine(
    /** Stays the same in later versions of the program. */
    val id: String,
    val name: String,
    val exercises: List<PlannedExercise>,
    /** Only for [Program.Order.WEEKDAYS]. */
    val weekdays: List<Weekday> = emptyList(),
    /** Which week of the cycle, from 1, or `null` for every week. */
    val week: Int? = null,
    val note: String? = null,
) {
    internal fun check() {
        checkId(id)
        checkName(name)
        require(weekdays.distinct() == weekdays) { "a weekday is listed twice" }
        exercises.forEach(PlannedExercise::check)
    }
}

@Serializable
data class PlannedExercise(
    /** Stays the same in later versions, also when the exercise is swapped. A workout remembers it as `plan_id`. */
    val id: String,
    @SerialName("exercise_id") val exerciseId: String,
    /** A copy, for when the exercise is gone from the library. Show the library's own version when it has one. */
    val exercise: Exercise,
    val sets: List<PlannedSet>,
    /** Neighbors with the same number are done in turns, as a superset or circuit. */
    val superset: Int? = null,
    @SerialName("rest_s") val restS: Long? = null,
    val note: String? = null,
    /** When to add weight, or `null` for the rule in [ExerciseSettings]. */
    val progression: Progression? = null,
    /** In a [PlannedWorkout]: the exercise of the program that this is a copy of. */
    @SerialName("plan_id") val planId: String? = null,
) {
    internal fun check() {
        checkId(id)
        planId?.let(::checkId)
        checkId(exerciseId)
        exercise.check()
        sets.forEach(PlannedSet::check)
        checkSeconds(restS)
        progression?.check()
    }
}

/**
 * One workout for one day, such as at a hotel, or a workout of the program that was moved. Doing it makes a normal
 * [Workout] that remembers it as `planned_id`. That is how the app knows that this one was started, so nothing has to
 * change here.
 */
@Serializable
data class PlannedWorkout(
    val day: Day,
    val name: String,
    /** The routine it takes the place of, so that the program goes on after it. Both are `null` for an extra workout. */
    @SerialName("program_id") val programId: String?,
    @SerialName("routine_id") val routineId: String?,
    val exercises: List<PlannedExercise>,
    /**
     * The day the program had this routine on, which is free now. `null` when nothing makes room, also for a workout
     * that was missed before it was moved: that day is over.
     */
    @SerialName("moved_from") val movedFrom: Day? = null,
    /** The note of the routine it is a copy of. */
    val note: String? = null,
) {
    internal fun check() {
        checkDay(day)
        checkName(name)
        require((programId == null) == (routineId == null)) { "a routine belongs to a program" }
        movedFrom?.let(::checkDay)
        require(movedFrom == null || routineId != null) { "only a routine of a program can move" }
        programId?.let(::checkId)
        routineId?.let(::checkId)
        require(exercises.isNotEmpty()) { "a workout needs an exercise" }
        exercises.forEach(PlannedExercise::check)
        checkDifferent(exercises.map { it.id })
    }
}

/** What to aim for. Everything is optional, so that any way of writing a set fits. */
@Serializable
data class PlannedSet(
    val type: SetType = SetType.WORKING,
    /** 8 to 12 has both. Exactly 5 has the same number twice. "5 or more" has only [repsMin]. */
    @SerialName("reps_min") val repsMin: Long? = null,
    @SerialName("reps_max") val repsMax: Long? = null,
    /** A fixed weight, for a program that names one. */
    @SerialName("weight_g") val weightG: Long? = null,
    /** Tenths of a percent of [ExerciseSettings.maxG]: 825 is 82.5%. */
    @SerialName("percent_tenths") val percentTenths: Long? = null,
    /** Reps in reserve in tenths: 15 is 1.5. */
    @SerialName("rir_tenths") val rirTenths: Long? = null,
    val seconds: Long? = null,
    @SerialName("distance_cm") val distanceCm: Long? = null,
    /** How steep a treadmill is set, in tenths of a percent: 25 is 2.5%. */
    @SerialName("incline_tenths") val inclineTenths: Long? = null,
    /** What a cardio machine is set to, in tenths: 80 is level 8. It only means something on the same machine. */
    @SerialName("level_tenths") val levelTenths: Long? = null,
) {
    internal fun check() {
        checkReps(repsMin)
        checkReps(repsMax)
        require(repsMin == null || repsMax == null || repsMin <= repsMax) { "the least reps are above the most" }
        checkSetWeight(weightG)
        require(percentTenths == null || percentTenths in 1..2_000) { "percentage is out of range" }
        checkRir(rirTenths)
        checkSeconds(seconds)
        checkSmall(distanceCm, "distance")
        checkMachine(inclineTenths, levelTenths)
    }
}

@Serializable
enum class SetType {
    @SerialName("working") WORKING,
    @SerialName("warm_up") WARM_UP,
    /** Goes on from the set before with less weight. */
    @SerialName("drop") DROP,
    /** Goes on from the set before after a few breaths: rest-pause, myo-reps and clusters. */
    @SerialName("rest_pause") REST_PAUSE,
}

/** Which program the owner follows from a day on. `null` is training without one. */
@Serializable
data class ActiveProgram(
    @SerialName("effective_from") val effectiveFrom: Day,
    @SerialName("program_id") val programId: String?,
) {
    internal fun check() {
        checkDay(effectiveFrom)
        programId?.let(::checkId)
    }
}

/**
 * Days on which workouts have half their sets, while the program stays as it is. Every workout on these days counts as
 * a lighter one, so the next weights and the place in the program go on from the workout before.
 */
@Serializable
data class LighterWeek(
    /** The first day. */
    val day: Day,
    /** Seven days in all, or fewer when the owner ended it early. */
    @SerialName("last_day") val lastDay: Day,
) {
    operator fun contains(other: LocalDate) = other in day..lastDay

    internal fun check() {
        checkDay(day)
        checkDay(lastDay)
        require(lastDay in day..day.plusDays(6)) { "a lighter week has one to seven days" }
    }
}

/**
 * How the owner came back after time off: with lighter weights that go up a step each time a lift is done, until it is
 * back at its usual weight.
 */
@Serializable
data class EaseBack(
    /** The first day back. */
    val day: Day,
    /** No lift is held back after this day. */
    @SerialName("last_day") val lastDay: Day,
    /** The day of the last workout before the break. */
    @SerialName("off_since") val offSince: Day,
    /** How many steps of 5% below the usual weight each lift starts. 0 when the owner chose the usual weights right away. */
    val steps: Int,
) {
    operator fun contains(other: LocalDate) = steps > 0 && other in day..lastDay

    internal fun check() {
        checkDay(day)
        checkDay(lastDay)
        checkDay(offSince)
        require(offSince < day && lastDay >= day) { "the days are out of order" }
        require(steps in 0..10) { "steps is out of range" }
    }
}

/** Everything the owner wants from [effectiveFrom] on. A muscle that isn't in [goals] has no goal. */
@Serializable
data class SetGoals(
    @SerialName("effective_from") val effectiveFrom: Day,
    val goals: List<SetGoal>,
    /** For a program without fixed days, which doesn't say itself. `null` counts each of its workouts once a week. */
    @SerialName("workouts_a_week") val workoutsAWeek: Int? = null,
    /** What the app changed about the number of sets, beside the program. The program itself stays as the owner wrote it. */
    @SerialName("extra_sets") val extraSets: List<ExtraSets> = emptyList(),
) {
    internal fun check() {
        checkDay(effectiveFrom)
        goals.forEach(SetGoal::check)
        extraSets.forEach(ExtraSets::check)
        require(extraSets.distinctBy { it.planId }.size == extraSets.size) { "an exercise has extra sets twice" }
        require(goals.distinctBy { it.muscles.toSet() }.size == goals.size) { "a muscle has two goals" }
        require(workoutsAWeek == null || workoutsAWeek in 1..14) { "number of workouts is out of range" }
    }
}

/** Working [sets] a week for these [muscles] together: one, or all of a larger area such as the back. */
@Serializable
data class SetGoal(val muscles: List<Muscle>, val sets: Int) {
    internal fun check() {
        require(muscles.isNotEmpty() && muscles.distinct() == muscles) { "a goal needs a muscle, and each only once" }
        require(sets in 1..100) { "number of sets is out of range" }
    }
}

/**
 * Working sets a week that one [PlannedExercise] gets beside what the program says.
 *
 * @property sets how many more, or fewer when negative.
 * @property plannedSets how many working sets the program had for it in one workout. Once that number or the exercise
 * is changed in the program, this no longer counts: what the owner writes goes first.
 */
@Serializable
data class ExtraSets(
    @SerialName("plan_id") val planId: String,
    @SerialName("exercise_id") val exerciseId: String,
    val sets: Int,
    @SerialName("planned_sets") val plannedSets: Int,
) {
    internal fun check() {
        checkId(planId)
        checkId(exerciseId)
        require(sets != 0 && sets in -100..100) { "number of extra sets is out of range" }
        require(plannedSets in 1..100) { "number of sets is out of range" }
    }
}

/** A workout from its first moment on: it is saved when it starts, and again after every tap. */
@Serializable
data class Workout(
    /** The day it counts toward. */
    val day: Day,
    /** When it started. */
    val at: Moment,
    /** `null` while it is going on. See [Reader.workoutInProgress]. */
    @SerialName("ended_at") val endedAt: Moment?,
    val name: String,
    @SerialName("program_id") val programId: String?,
    @SerialName("routine_id") val routineId: String?,
    @SerialName("gym_id") val gymId: String?,
    val note: String?,
    val exercises: List<WorkoutExercise>,
    /** The owner didn't feel up to all of it, so it was made easier. It says nothing about how strong they are: see [withoutEasier]. */
    val easier: Boolean = false,
    /** The [PlannedWorkout] it was started from. */
    @SerialName("planned_id") val plannedId: String? = null,
) {
    internal fun check() {
        checkDay(day)
        checkMoment(at)
        endedAt?.let(::checkMoment)
        checkName(name)
        listOfNotNull(programId, routineId, gymId, plannedId).forEach(::checkId)
        exercises.forEach(WorkoutExercise::check)
        checkDifferent(exercises.map { it.id } + exercises.flatMap { exercise -> exercise.sets.map { it.id } })
    }
}

@Serializable
data class WorkoutExercise(
    /** Its own id within the workout, because one exercise can come up twice. */
    val id: String,
    /** The [PlannedExercise] it came from, to change the program from here. `null` when it was added on the spot. */
    @SerialName("plan_id") val planId: String?,
    @SerialName("exercise_id") val exerciseId: String,
    /** The exercise as it was that day, so that changing or deleting it later can't change history. */
    val exercise: Exercise,
    val superset: Int?,
    @SerialName("rest_s") val restS: Long?,
    val note: String?,
    val sets: List<WorkoutSet>,
) {
    internal fun check() {
        checkId(id)
        planId?.let(::checkId)
        checkId(exerciseId)
        exercise.check()
        checkSeconds(restS)
        sets.forEach(WorkoutSet::check)
    }
}

/**
 * A set that was done, or one still to do. Until [doneAt] is filled in, the numbers are only what the screen
 * suggests: never count them. Use [Workout.doneSets].
 */
@Serializable
data class WorkoutSet(
    val id: String,
    val type: SetType,
    /** What the program asked for. `null` for a set added on the spot. */
    val plan: PlannedSet?,
    @SerialName("done_at") val doneAt: Moment?,
    @SerialName("weight_g") val weightG: Long?,
    val reps: Long?,
    @SerialName("rir_tenths") val rirTenths: Long?,
    val seconds: Long?,
    @SerialName("distance_cm") val distanceCm: Long?,
    /** Like in [PlannedSet]. */
    @SerialName("incline_tenths") val inclineTenths: Long? = null,
    @SerialName("level_tenths") val levelTenths: Long? = null,
) {
    internal fun check() {
        checkId(id)
        plan?.check()
        doneAt?.let(::checkMoment)
        checkSetWeight(weightG)
        checkReps(reps)
        checkRir(rirTenths)
        checkSeconds(seconds)
        checkSmall(distanceCm, "distance")
        checkMachine(inclineTenths, levelTenths)
        require(doneAt == null || reps != null || seconds != null || distanceCm != null) { "a set that was done needs a number" }
    }
}

/** A day of the week, saved like "monday". */
typealias Weekday = @Serializable(WeekdaySerializer::class) DayOfWeek

object WeekdaySerializer : KSerializer<DayOfWeek> {
    override val descriptor = PrimitiveSerialDescriptor("Weekday", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: DayOfWeek) = encoder.encodeString(value.name.lowercase())
    override fun deserialize(decoder: Decoder): DayOfWeek = DayOfWeek.valueOf(decoder.decodeString().uppercase())
}

internal fun checkName(name: String) = require(name.isNotBlank()) { "a name is missing" }

internal fun checkId(id: String) = require(ID.matches(id)) { "an id needs 8 to 64 letters, digits, - or _" }

private fun checkDifferent(ids: List<String>) = require(ids.distinct().size == ids.size) { "an id is used twice" }

private fun checkSetWeight(grams: Long?) = require(grams == null || grams in -1_000_000..1_000_000) { "weight is out of range" }

private fun checkReps(reps: Long?) = require(reps == null || reps in 0..10_000) { "reps are out of range" }

private fun checkRir(tenths: Long?) = require(tenths == null || tenths in 0..200) { "reps in reserve are out of range" }

private fun checkMachine(inclineTenths: Long?, levelTenths: Long?) {
    require(inclineTenths == null || inclineTenths in 0..1_000) { "incline is out of range" }
    require(levelTenths == null || levelTenths in 0..10_000) { "level is out of range" }
}

private fun checkSeconds(seconds: Long?) = require(seconds == null || seconds in 0..86_400) { "time is out of range" }
