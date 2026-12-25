package com.thelab.core.data

import java.time.LocalDate

/*
 * Goals for how many sets a week each muscle gets. Sets count by the rule of [muscleSets]: once, for the main muscle.
 */

/** The goals that apply on [day], or `null` when none were ever set. For a week, ask for its last day. */
fun Reader.setGoals(day: LocalDate): SetGoals? = inForce(SET_GOALS, day)?.data

/**
 * Applies from [today]. Weeks before this one keep the goals they had. Does nothing when nothing changed. Without
 * [extraSets], what the app changed about the number of sets stays as it is.
 */
fun Editor.saveSetGoals(goals: List<SetGoal>, workoutsAWeek: Int?, today: LocalDate, extraSets: List<ExtraSets>? = null) {
    val latest = all(SET_GOALS).lastOrNull()?.data
    val extra = extraSets ?: latest?.extraSets.orEmpty()
    if (goals == latest?.goals.orEmpty() && workoutsAWeek == latest?.workoutsAWeek && extra == latest?.extraSets.orEmpty()) return
    // Never before the last version, or that one would win after flying to an earlier time zone.
    addVersion(SET_GOALS, SetGoals(maxOf(today, latest?.effectiveFrom ?: today), goals, workoutsAWeek, extra))
}

/** A goal with the [sets] that were done, or that a program has. */
data class SetProgress(val goal: SetGoal, val sets: Int) {
    val short: Int get() = maxOf(goal.sets - sets, 0)
    val over: Int get() = maxOf(sets - goal.sets, 0)
}

/** Compares each goal with the sets where one of its muscles was the main one. */
fun List<SetGoal>.progress(sets: Map<Muscle, MuscleSets>): List<SetProgress> =
    map { goal -> SetProgress(goal, goal.muscles.sumOf { sets[it]?.main ?: 0 }) }
