package com.thelab.workouts.gym

/** A lighter set before the first working set. */
data class WarmUpSet(val weightG: Long, val reps: Long)

/** Lighter than this, the first working set is a warm-up itself. */
private const val LIGHT_G = 7_500L

/** From here on, one heavy single makes the last jump smaller. */
private const val HEAVY_G = 80_000L

/**
 * Warm-up sets for a first working set of [workingG], with weights that [loads] has: the empty bar, then about 50%
 * and 70%, and 85% when it is heavy. Steps that would be nearly the same are left out.
 *
 * @param alreadyWarm true when an earlier exercise trained the same muscle, and one lighter set is enough.
 */
fun warmUps(workingG: Long, loads: Loads, alreadyWarm: Boolean = false): List<WarmUpSet> {
    if (workingG < LIGHT_G) return emptyList()
    val plates = loads.source as? Plates
    val steps = buildList {
        if (plates?.belt == true) {
            add(WarmUpSet(0, 5))
            if (workingG >= 20_000) add(WarmUpSet(workingG / 2, 3))
            return@buildList
        }
        val startsEmpty = plates != null && plates.empty > 0
        if (startsEmpty) add(WarmUpSet(loads.unit.grams(plates.empty), 10))
        add(WarmUpSet(workingG * 50 / 100, if (startsEmpty) 5 else 8))
        add(WarmUpSet(workingG * 70 / 100, if (startsEmpty) 3 else 4))
        if (workingG >= HEAVY_G) add(WarmUpSet(workingG * 85 / 100, 1))
    }
    val sets = mutableListOf<WarmUpSet>()
    for (step in steps) {
        val weight = loads.nearest(step.weightG)
        val last = sets.lastOrNull()?.weightG
        val farEnough = last == null || weight - last >= workingG / 10
        if (farEnough && weight <= workingG * 9 / 10 && weight >= 0) sets += step.copy(weightG = weight)
    }
    return if (alreadyWarm) listOfNotNull(sets.lastOrNull { it.reps > 1 }) else sets
}
