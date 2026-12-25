package com.thelab.workouts.setgoals

import com.thelab.core.data.ExtraSets
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.SetGoals
import com.thelab.core.data.SetType
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.doneSets
import com.thelab.core.data.preferences
import com.thelab.core.data.programs
import com.thelab.core.data.setGoals
import com.thelab.core.data.weekStart
import com.thelab.workouts.history.setsText
import java.time.OffsetDateTime
import kotlin.math.abs
import kotlin.math.sign

/*
 * The sets that the app added or took away beside the program. They count per week, so that one more set is one more
 * set, also for a routine that is done three times a week.
 */

internal val PlannedExercise.workingSets get() = sets.count { it.type == SetType.WORKING }

/** What the app changed about [planned] in a week. 0 once the owner changed the exercise or its number of sets. */
internal fun List<ExtraSets>.of(planned: PlannedExercise): Int =
    firstOrNull { it.planId == planned.id && it.exerciseId == planned.exerciseId && it.plannedSets == planned.workingSets }?.sets ?: 0

/** How often a week a routine is done: by its days, or as often as the owner trains. */
internal fun Program.timesAWeek(routine: Routine, workoutsAWeek: Int?): Int = when {
    order == Program.Order.WEEKDAYS -> routine.weekdays.size
    workoutsAWeek == null || routines.isEmpty() -> 1
    else -> (workoutsAWeek + routines.size - 1) / routines.size
}

/** Which part of [extra] sets a week goes to the workout at [place], from 0, of [times] in the week. The first ones get most. */
internal fun shareOf(extra: Int, place: Int, times: Int): Int =
    if (place >= times) 0 else extra.sign * ((abs(extra) + times - 1 - place) / times)

/** What the app adds to or takes from each exercise of [routine], by its id, in the workout at [place] of the week. */
internal fun Program.extraSetsAt(place: Int, routine: Routine, goals: SetGoals?): Map<String, Int> {
    val extra = goals?.extraSets?.ifEmpty { null } ?: return emptyMap()
    val times = timesAWeek(routine, goals.workoutsAWeek)
    return routine.exercises.associate { it.id to shareOf(extra.of(it), place, times) }.filterValues { it != 0 }
}

/** The same for a workout of the program that starts [at]. */
internal fun Reader.extraSetsAt(at: OffsetDateTime, programId: String, routineId: String): Map<String, Int> {
    val day = at.toLocalDate()
    val goals = setGoals(day)?.takeIf { it.extraSets.isNotEmpty() } ?: return emptyMap()
    val program = programs(day).firstOrNull { it.data.programId == programId }?.data
    val routine = program?.routines?.firstOrNull { it.id == routineId } ?: return emptyMap()
    val place = between(WORKOUT, day.weekStart(preferences().weekStartsOn), day).map { it.data }
        .count { it.programId == programId && it.routineId == routineId && it.at.toInstant() < at.toInstant() && it.doneSets.isNotEmpty() }
    return program.extraSetsAt(place, routine, goals)
}

/** With what the app adds or takes away, by the id in the program. A copy that moved to another day still knows that id. */
internal fun List<PlannedExercise>.withMoreSets(counts: Map<String, Int>): List<PlannedExercise> =
    map { it.withMoreSets(counts[it.planId ?: it.id] ?: 0) }

/** Where the set that is added or taken away is one of several that are the same. So a top set always stays the only one. */
internal val PlannedExercise.canChangeSets: Boolean
    get() {
        val last = sets.filter { it.type == SetType.WORKING }.takeLast(2)
        return if (last.size == 2) last[0] == last[1] else last.size == 1 && last[0].percentTenths == null
    }

/** With [count] more working sets like the last one, or fewer when negative. The last one itself stays, with its drop sets. */
internal fun PlannedExercise.withMoreSets(count: Int): PlannedExercise {
    if (count == 0 || !canChangeSets) return this
    fun List<PlannedSet>.working() = indices.filter { this[it].type == SetType.WORKING }
    var new = sets
    repeat(abs(count)) {
        val places = new.working()
        val last = places.last()
        if (count > 0) new = new.take(last) + new[last] + new.drop(last)
        else if (places.size > 1) new = new.take(places[places.size - 2]) + new.drop(last)
    }
    return copy(sets = new)
}

/** "1 set more" or "2 sets fewer" */
internal fun Int.moreOrFewer(): String = "${setsText(abs(this))} ${if (this > 0) "more" else "fewer"}"
