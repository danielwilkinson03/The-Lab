package com.thelab.workouts.setgoals

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.ExtraSets
import com.thelab.core.data.Muscle
import com.thelab.core.data.Program
import com.thelab.core.data.SetGoal
import com.thelab.core.data.SetProgress
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.countsForMuscles
import com.thelab.workouts.library.MuscleGroup
import com.thelab.workouts.library.label
import com.thelab.workouts.program.weekOfBlock
import com.thelab.workouts.program.weeks

val SET_GOALS_PART = FeaturePart("workouts.set_goals", "Weekly set goals", "How many sets you want for each muscle, and what's short or over")

/** Goals for weekly sets. The weekly sets page and the program editor compare with them. See docs/WORKOUTS.md. */
internal fun EntryProviderScope<NavKey>.setGoalScreens(navigator: Navigator) {
    entry<EditSetGoals> { EditSetGoalsScreen(navigator) }
}

/** A card of the form, with the goals that can be set on it. Every muscle is in one, and some areas also as a whole. */
internal enum class Section(val title: String, val areas: List<List<Muscle>>) {
    CHEST("Chest", single(Muscle.CHEST)),
    BACK("Back", whole(MuscleGroup.BACK)),
    SHOULDERS("Shoulders", whole(MuscleGroup.SHOULDERS)),
    ARMS("Arms", single(Muscle.BICEPS, Muscle.TRICEPS, Muscle.FOREARMS)),
    LEGS("Legs", single(Muscle.QUADS, Muscle.HAMSTRINGS, Muscle.GLUTES, Muscle.CALVES)),
    CORE("Core", whole(MuscleGroup.CORE)),
    OTHERS("Others", single(Muscle.ADDUCTORS, Muscle.ABDUCTORS, Muscle.HIP_FLEXORS, Muscle.SHINS, Muscle.NECK)),
}

private fun single(vararg muscles: Muscle) = muscles.map { listOf(it) }

private fun whole(group: MuscleGroup) = listOf(group.muscles.toList()) + single(*group.muscles)

/** Every goal there can be, in the order they are shown. */
internal val AREAS: List<List<Muscle>> = Section.entries.flatMap { it.areas }

/** "Back", "Side delts" */
val SetGoal.label: String
    get() = MuscleGroup.entries.firstOrNull { it.muscles.toSet() == muscles.toSet() && muscles.size > 1 }?.label
        ?: muscles.joinToString { it.label }

/** "14 of 16 sets" */
internal val SetProgress.text: String get() = "$sets of ${if (goal.sets == 1) "1 set" else "${goal.sets} sets"}"

/** What's short or over. [going] is for a week that isn't over yet, where nothing is short so far. */
internal fun SetProgress.verdict(going: Boolean = false): String = when {
    short > 0 -> if (going) "$short to go" else "$short short"
    over > 0 -> "$over over"
    else -> "Goal reached"
}

internal val SetProgress.share: Float get() = sets.toFloat() / goal.sets

/** For one line in the weekly review, such as "Short of your goal: Side delts 6 of 12". `null` without goals. */
fun List<SetProgress>.summary(going: Boolean): String? {
    if (isEmpty()) return null
    fun list(title: String, goals: List<SetProgress>) =
        goals.takeIf { it.isNotEmpty() }?.joinToString(", ", "$title: ") { "${it.goal.label} ${it.sets} of ${it.goal.sets}" }
    val lines = listOfNotNull(
        list(if (going) "Still to go" else "Short of your goal", filter { it.short > 0 }),
        list("Over your goal", filter { it.over > 0 }),
    )
    return lines.joinToString("\n").ifEmpty { "You reached every goal for weekly sets." }
}

/**
 * The working sets a program has in one week, by the same rule as the sets that were done.
 *
 * @property basis how a week was counted, in words.
 */
internal class PlannedWeek(
    private val sets: Map<Muscle, Int>, private val extra: Map<Muscle, Int>, private val times: Int, private val per: Int, val basis: String,
) {
    /** To the nearest whole set. Muscles are added up first, so that rounding can't add up. */
    fun of(muscles: Collection<Muscle>): Int = maxOf((2 * muscles.sumOf { sets[it] ?: 0 } * times + per) / (2 * per) + extra(muscles), 0)

    /** How many of them the app added, beside what the program says. Negative when it took some away. */
    fun extra(muscles: Collection<Muscle>): Int = muscles.sumOf { extra[it] ?: 0 }

    val muscles: List<Muscle> get() = MuscleGroup.entries.flatMap { it.muscles.toList() }.filter { of(listOf(it)) > 0 }
}

/**
 * Week [week] of the program. One that is next in line has no days, so there [workoutsAWeek] says how fast it goes. A
 * block that is written out week by week is counted as written. [extraSets] are what the app changed beside the program.
 */
internal fun Program.plannedWeek(week: Int, workoutsAWeek: Int?, extraSets: List<ExtraSets> = emptyList()): PlannedWeek {
    val fixedDays = order == Program.Order.WEEKDAYS
    val inWeek = routines.filter { if (fixedDays) it.week == null || it.week == week else it.weekOfBlock() == week }
    val sets = mutableMapOf<Muscle, Int>()
    val extra = mutableMapOf<Muscle, Int>()
    for (routine in inWeek) {
        val times = if (fixedDays) routine.weekdays.size else 1
        for (planned in routine.exercises) {
            if (!planned.countsForMuscles) continue
            sets.merge(planned.exercise.mainMuscle, planned.sets.count { it.type == SetType.WORKING } * times, Int::plus)
            if (times > 0) extra.merge(planned.exercise.mainMuscle, extraSets.of(planned), Int::plus)
        }
    }
    return when {
        fixedDays -> PlannedWeek(sets, extra, 1, 1, "Counted from the days you picked for each workout.")
        weeks > 1 -> PlannedWeek(sets, extra, 1, 1, "Counted as doing one week of the block each week.")
        workoutsAWeek == null || inWeek.isEmpty() -> PlannedWeek(sets, extra, 1, 1, "Counted as doing each workout once a week.")
        else -> PlannedWeek(sets, extra, workoutsAWeek, inWeek.size, "Counted as ${if (workoutsAWeek == 1) "1 workout" else "$workoutsAWeek workouts"} a week, to the nearest set.")
    }
}
