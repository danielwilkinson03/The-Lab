package com.thelab.app.macrofactor

import com.thelab.core.data.EXERCISE
import com.thelab.core.data.Editor
import com.thelab.core.data.EntryKind
import com.thelab.core.data.Equipment
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.NUTRITION_DAY
import com.thelab.core.data.NutritionDay
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.Tracking
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeighIn
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import com.thelab.core.data.accepts
import com.thelab.core.data.usedIds
import com.thelab.workouts.library.LibraryExercise
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId

/*
 * Works out what an import would add, and adds it. What the owner logged in The Lab always goes first: a day that has
 * food, a weigh-in or a workout of its own gets none from MacroFactor, because it would count twice.
 */

/** Every record from MacroFactor has an id that starts with this. It must never change. */
const val IMPORTED = "mf-"

/** The `source` of an imported food entry. */
const val MACROFACTOR = "macrofactor"

private const val WHOLE_DAY = "${IMPORTED}day-"

/** What happens to one kind of record. */
class Part<T : Any>(
    val kind: EntryKind<T>,
    val new: List<Record<T>>,
    /** Imported before and deleted by the owner since. They come back only when asked. */
    val deleted: List<Record<T>>,
    /** How many are already here from an earlier import. */
    val already: Int,
    /** Days that are left alone, because the owner logged something in The Lab. */
    val ownDays: Set<LocalDate>,
    /** How many have a number so large that the app refuses it. */
    val refused: Int,
)

class ImportPlan(val foods: Part<FoodEntry>, val weights: Part<WeighIn>, val workouts: Part<Workout>, val partialDays: Set<LocalDate>) {
    /** The owner's exercises that these workouts need. */
    val ownExercises = (workouts.new + workouts.deleted).flatMap { it.data.exercises }.filter { it.exerciseId.startsWith(IMPORTED) }
        .associate { it.exerciseId to it.exercise }
    val parts = listOf(foods, weights, workouts)
}

/**
 * @param exercises which of the app's exercises each of MacroFactor's is. Workouts with one that is missing are left out of the plan.
 * @param halved MacroFactor's names of the exercises whose weights are for both hands together. See [isForBothHands].
 */
fun Reader.planImport(
    past: PastHistory, exercises: Map<String, LibraryExercise>, zone: ZoneId, halved: Set<String> = exercises.keys.filter { isForBothHands(it) == true }.toSet(),
): ImportPlan {
    val days = past.foods.map { it.day }.toSet()
    val totals = past.days.filter { it.day !in days }.map { WHOLE_DAY + it.day to it.toEntry(zone) }
    val workouts = past.workouts.filter { workout -> workout.exercises.all { it.name in exercises } }
    return ImportPlan(
        foods = part(FOOD_ENTRY, past.foods.withIds("food", { listOf(it.day, it.time, it.name) }) { it.toEntry(zone) } + totals, { it.day }) { used, day, id ->
            // The total of a day that has its separate foods already would count them twice.
            id.startsWith(WHOLE_DAY) && day in used
        },
        weights = part(WEIGH_IN, past.weights.map { "${IMPORTED}weight-${it.day}" to WeighIn(it.day, it.day.at(it.time ?: MORNING, zone), it.weightG) }, { it.day }),
        workouts = part(WORKOUT, workouts.withIds("workout", { listOf(it.day, it.name) }) { it.toWorkout(exercises, halved, zone) }, { it.day }),
        partialDays = past.partialDays,
    )
}

private fun <T : Any> Reader.part(
    kind: EntryKind<T>, items: List<Pair<String, T>>, dayOf: (T) -> LocalDate, isDouble: (Set<LocalDate>, LocalDate, String) -> Boolean = { _, _, _ -> false },
): Part<T> {
    val used = usedIds(kind)
    val (imported, own) = all(kind).partition { it.id.startsWith(IMPORTED) }
    val ownDays = own.map { dayOf(it.data) }.toSet()
    val separateDays = imported.filter { !it.id.startsWith(WHOLE_DAY) }.map { dayOf(it.data) }.toSet()
    val (accepted, refused) = items.partition { kind.accepts(it.second) }
    val possible = accepted.filter { (id, data) -> dayOf(data) !in ownDays && !isDouble(separateDays, dayOf(data), id) }
    fun records(state: Boolean?) = possible.filter { used[it.first] == state }.map { (id, data) -> Record(id, 0, data) }
    return Part(
        kind, new = records(null), deleted = records(false), already = accepted.count { used[it.first] == true },
        ownDays = accepted.filter { used[it.first] != true }.map { dayOf(it.second) }.filter { it in ownDays }.toSet(), refused = refused.size,
    )
}

/** Adds everything in [parts], which are the ones of [plan] that the owner wants. The owner's own entries are never touched. */
fun Editor.runImport(plan: ImportPlan, bringBackDeleted: Boolean, parts: List<Part<*>> = plan.parts): Int {
    val added = parts.sumOf { run(it, bringBackDeleted) }
    if (plan.foods in parts) markPartialDays(plan, bringBackDeleted)
    if (plan.workouts in parts) {
        val here = usedIds(EXERCISE)
        // One the owner changed or deleted in The Lab stays that way.
        for ((id, exercise) in plan.ownExercises) if (id !in here) set(EXERCISE, id, exercise)
    }
    return added
}

/** A mark the owner made or took away in The Lab stays that way, unless the day only now gets its food. */
private fun Editor.markPartialDays(plan: ImportPlan, bringBackDeleted: Boolean) {
    val getsFood = (plan.foods.new + if (bringBackDeleted) plan.foods.deleted else emptyList()).map { it.data.day }.toSet()
    val marks = usedIds(NUTRITION_DAY)
    for (day in importedFoodDays() intersect plan.partialDays) {
        val mark = marks["day-$day"]
        if (mark == null || !mark && day in getsFood) set(NUTRITION_DAY, NutritionDay(day, NutritionDay.Status.PARTIAL))
    }
}

/** Days whose food all came from MacroFactor. */
private fun Reader.importedFoodDays(): Set<LocalDate> {
    val (imported, own) = all(FOOD_ENTRY).partition { it.id.startsWith(IMPORTED) }
    return imported.map { it.data.day }.toSet() - own.map { it.data.day }.toSet()
}

private fun <T : Any> Editor.run(part: Part<T>, bringBackDeleted: Boolean): Int {
    val back = if (bringBackDeleted) part.deleted else emptyList()
    val added = part.new.count { addOnce(part.kind, it.id, it.data) }
    back.forEach { undoDelete(part.kind, it) }
    // Now that a day has its separate foods, the total that stood in for them has to go.
    if (part.kind == FOOD_ENTRY) (part.new + back).filter { !it.id.startsWith(WHOLE_DAY) }.map { (it.data as FoodEntry).day }.toSet().forEach { delete(FOOD_ENTRY, WHOLE_DAY + it) }
    return added + back.size
}

private val KINDS = listOf(FOOD_ENTRY, WEIGH_IN, WORKOUT)

/** How many imported records there are of food, weigh-ins and workouts. */
fun Reader.importedCounts(): List<Int> = KINDS.map { kind -> usedIds(kind).count { (id, isHere) -> isHere && id.startsWith(IMPORTED) } }

/** Takes out everything that was imported, and nothing else. A day left without food has no use for its mark. */
fun Editor.removeImported() {
    importedFoodDays().forEach { clear(NUTRITION_DAY, it) }
    KINDS.forEach { kind -> usedIds(kind).filter { (id, isHere) -> isHere && id.startsWith(IMPORTED) }.keys.forEach { delete(kind, it) } }
}

/**
 * Gives each item an id made from what it is, so that the same row of a later export has the same id. Two that are
 * the same, such as two coffees at once, are told apart by their order.
 */
private fun <P, T> List<P>.withIds(name: String, identity: (P) -> List<Any?>, convert: (P) -> T): List<Pair<String, T>> {
    val seen = mutableMapOf<List<Any?>, Int>()
    return map { item ->
        val same = identity(item)
        val nth = seen.merge(same, 1, Int::plus)
        val hash = MessageDigest.getInstance("SHA-256").digest((same + nth).joinToString("\u0000").toByteArray())
        "$IMPORTED$name-" + hash.take(16).joinToString("") { "%02x".format(it) } to convert(item)
    }
}

private fun LocalDate.at(time: LocalTime, zone: ZoneId): OffsetDateTime = atTime(time).atZone(zone).toOffsetDateTime()

private val MORNING = LocalTime.of(7, 0)

private fun PastFood.toEntry(zone: ZoneId) = FoodEntry(
    day, day.at(time ?: LocalTime.NOON, zone), name, null, MACROFACTOR,
    // Without a serving, the amount says nothing. The export's weight isn't used: for many foods it is made up, such as 100 g for a pill.
    amount.takeIf { serving != null }?.toDouble(), serving.takeIf { amount != null }, null, nutrients,
)

private fun PastDay.toEntry(zone: ZoneId) = FoodEntry(
    day, day.at(LocalTime.NOON, zone), "Whole day in MacroFactor", null, MACROFACTOR, null, null, null, nutrients,
)

/**
 * MacroFactor gives no time for a set, so they are spread evenly over the workout. Without a length, it ends when it
 * starts. One written down afterwards has a length of a few seconds, but took at least as long as its timed sets.
 */
private fun PastWorkout.toWorkout(library: Map<String, LibraryExercise>, halved: Set<String>, zone: ZoneId): Workout {
    val start = day.at(time ?: LocalTime.NOON, zone)
    val length = (lengthS?.let { maxOf(it, exercises.sumOf { exercise -> exercise.sets.sumOf { set -> set.seconds ?: 0 } }) } ?: 0).coerceIn(0, 86_400)
    val count = exercises.sumOf { it.sets.size }
    var done = 0
    return Workout(
        day = day, at = start, endedAt = start.plusSeconds(length), name = name, programId = null, routineId = null, gymId = null, note = null,
        exercises = exercises.mapIndexed { i, exercise ->
            val item = library.getValue(exercise.name)
            WorkoutExercise(
                id = "${IMPORTED}exercise-$i", planId = null, exerciseId = item.id,
                exercise = item.exercise.copy(tracking = exercise.trackingAs(item.exercise.tracking, item.exercise.equipment)),
                superset = null, restS = null,
                note = "In MacroFactor: ${exercise.name}".takeIf { !exercise.name.equals(item.exercise.name, ignoreCase = true) },
                sets = exercise.sets.mapIndexed { n, set ->
                    WorkoutSet("${IMPORTED}set-$i-$n", set.type, null, start.plusSeconds(length * ++done / count), if (exercise.name in halved) set.halfG else set.weightG, set.reps, set.rirTenths, set.seconds, set.distanceCm)
                },
            )
        },
    )
}

/** What was written down for the sets, if the app usually writes down something else for this exercise. */
private fun PastExercise.trackingAs(usual: Tracking, equipment: Equipment): Tracking {
    val hasReps = sets.any { it.reps != null }
    val hasTime = sets.any { it.seconds != null }
    val hasDistance = sets.any { it.distanceCm != null }
    return when (usual) {
        Tracking.WEIGHT_REPS, Tracking.BODYWEIGHT_REPS -> if (hasReps) usual else if (hasDistance) Tracking.DISTANCE_TIME else Tracking.TIME
        Tracking.TIME, Tracking.DISTANCE_TIME -> when {
            hasDistance -> Tracking.DISTANCE_TIME
            hasTime -> Tracking.TIME
            equipment == Equipment.BODYWEIGHT -> Tracking.BODYWEIGHT_REPS
            else -> Tracking.WEIGHT_REPS
        }
    }
}
