package com.thelab.food

import androidx.navigation3.runtime.NavKey
import com.thelab.core.data.Day
import com.thelab.food.log.Slot
import kotlinx.serialization.Serializable

/*
 * The keys that open the food log's screens. Android saves them to reopen the app where it was, so never
 * rename one. New fields need a default.
 */

@Serializable
data object FoodHome : NavKey

/**
 * Usual foods and search, for logging into [slot].
 *
 * @property opened tells one visit from another. Without it, a page left open with another day chosen could come back.
 */
@Serializable
data class AddFood(val slot: Slot = Slot(), val opened: Long = 0) : NavKey {
    companion object {
        /** For logging now, from outside the food log. Open it with [com.thelab.core.Navigator.openFresh]. */
        fun now() = AddFood(opened = System.currentTimeMillis())
    }
}

/**
 * Asks how much of a food, then logs it and goes back.
 *
 * @property foodId from `Food.id`.
 * @property entryId an entry of this food to start from. Its own numbers are used when [foodId] isn't found.
 */
@Serializable
data class LogFood(val foodId: String?, val slot: Slot = Slot(), val entryId: String? = null) : NavKey

/**
 * Meals and snacks that land on what is left today.
 *
 * @property opened tells one visit from another, as in [AddFood].
 */
@Serializable
data class FinishDay(val opened: Long = 0) : NavKey {
    companion object {
        /** For opening it with [com.thelab.core.Navigator.openFresh]. */
        fun now() = FinishDay(System.currentTimeMillis())
    }
}

/** Changes or deletes one entry, or one food in the plan when [planned]. */
@Serializable
data class ChangeEntry(val entryId: String, val planned: Boolean = false) : NavKey

/** The food log of one day, opened from another page. */
@Serializable
data class FoodOn(val day: Day) : NavKey

/** What is planned for the next week. */
@Serializable
data object WeekPlan : NavKey

/** Logs only numbers, without a food. */
@Serializable
data class QuickAdd(val slot: Slot = Slot()) : NavKey
