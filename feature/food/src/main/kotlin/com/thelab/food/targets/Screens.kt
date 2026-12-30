package com.thelab.food.targets

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.Goal
import kotlinx.serialization.Serializable

/** Lets the owner hide phases and targets without losing them. */
val TARGETS_PART = FeaturePart("food.targets", "Bulk and cut targets", "Phases, daily targets and the weekly update")

/** The whole cycle in one place, and a lifting program for each block. */
val SEASON_PART = FeaturePart("food.season", "Bulk and cut planner", "Every planned phase on one timeline, with the weight to expect and a lifting program for each")

/** Hides only the page for typing them. Separate targets that are already set stay in use. */
val DAY_TARGETS_PART = FeaturePart("food.day-targets", "Training and rest day targets", "Set different calories and macros for days you lift")

/** Hides only the page for planning one. A big day that is already planned stays. */
val BIG_DAY_PART = FeaturePart("food.big-day", "Save for a big day", "Eat a little less on some days to make room for a dinner out")

/** Hides only the page for trying other calories. What was used from it stays. */
val WHAT_IF_PART = FeaturePart("food.what-if", "What if I ate more?", "Slide your calories and see when you'd reach your goal weight")

@Serializable
data object TargetsHome : NavKey

@Serializable
data object ChoosePhase : NavKey

@Serializable
data object SeasonHome : NavKey

/** Tries other calories. Saves nothing until they are used. */
@Serializable
data object WhatIf : NavKey

/** Plans the next block, or changes the planned one that starts on [replaces], a day such as 2031-04-05. */
@Serializable
data class PlanBlock(val replaces: String? = null) : NavKey

/** Changes the daily targets by hand, or finishes setting up [phase]. */
@Serializable
data class EditTargets(val phase: NewPhase? = null) : NavKey

/** Types separate targets for training and rest days. */
@Serializable
data object EditDayTargets : NavKey

/** Saves calories for a big day. [day] is the one to start with, such as 2031-04-05, or `null` for the next Saturday. */
@Serializable
data class PlanBigDay(val day: String? = null) : NavKey

/**
 * A phase that isn't saved yet. [from] is a day such as 2031-04-05, or `null` for today.
 *
 * @property programId the lifting program to switch to, or `null` to go on with the same one.
 * @property replaces the day of the planned phase that this is a change of.
 */
@Serializable
data class NewPhase(
    val phase: Goal.Phase,
    val from: String?,
    val weeklyChangeG: Long,
    val goalWeightG: Long?,
    val burnedCal: Long,
    val programId: String? = null,
    val replaces: String? = null,
)

/** Small calories a day for each gram a week: 7,700 kcal per kg over 7 days. */
internal const val CAL_PER_WEEKLY_GRAM = 1_100L

fun EntryProviderScope<NavKey>.targetScreens(navigator: Navigator) {
    entry<TargetsHome> { TargetsScreen(navigator) }
    entry<ChoosePhase> { ChoosePhaseScreen(navigator) }
    entry<SeasonHome> { SeasonScreen(navigator) }
    entry<WhatIf> { WhatIfScreen(navigator) }
    entry<PlanBlock> { ChoosePhaseScreen(navigator, it) }
    entry<EditTargets> { EditTargetsScreen(it, navigator) }
    entry<PlanBigDay> { BigDayScreen(it, navigator) }
    entry<EditDayTargets> { EditDayTargetsScreen(navigator) }
}
