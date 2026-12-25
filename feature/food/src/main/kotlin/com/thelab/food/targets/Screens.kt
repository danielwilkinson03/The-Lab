package com.thelab.food.targets

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.Goal
import kotlinx.serialization.Serializable

/** Lets the owner hide phases and targets without losing them. */
val TARGETS_PART = FeaturePart("food.targets", "Bulk and cut targets", "Phases, daily targets and the weekly update")

/** Hides only the page for typing them. Separate targets that are already set stay in use. */
val DAY_TARGETS_PART = FeaturePart("food.day-targets", "Training and rest day targets", "Set different calories and macros for days you lift")

@Serializable
data object TargetsHome : NavKey

@Serializable
data object ChoosePhase : NavKey

/** Changes the daily targets by hand, or finishes setting up [phase]. */
@Serializable
data class EditTargets(val phase: NewPhase? = null) : NavKey

/** Types separate targets for training and rest days. */
@Serializable
data object EditDayTargets : NavKey

/** A phase that isn't saved yet. [from] is a day such as 2031-04-05, or `null` for today. */
@Serializable
data class NewPhase(val phase: Goal.Phase, val from: String?, val weeklyChangeG: Long, val goalWeightG: Long?, val burnedCal: Long)

/** Small calories a day for each gram a week: 7,700 kcal per kg over 7 days. */
internal const val CAL_PER_WEEKLY_GRAM = 1_100L

fun EntryProviderScope<NavKey>.targetScreens(navigator: Navigator) {
    entry<TargetsHome> { TargetsScreen(navigator) }
    entry<ChoosePhase> { ChoosePhaseScreen(navigator) }
    entry<EditTargets> { EditTargetsScreen(it, navigator) }
    entry<EditDayTargets> { EditDayTargetsScreen(navigator) }
}
