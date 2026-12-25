package com.thelab.core

import androidx.compose.runtime.Composable
import java.time.LocalTime

/**
 * One thing the owner could do now, for the card at the top of Today.
 *
 * @property id the same for as long as it is the same step, so that "Not now" keeps it away for the rest of the day.
 * @property details what is in it and when it is usually done, one line each.
 * @property action the button, such as "Log it".
 * @property fit how likely it is what the owner does now, from 0 to 1. Work it out with `usualTime`, so that the
 * features can be compared. [UNDER_WAY] goes before everything else.
 * @property at when it is usually done or planned. Of the likely steps, the earliest comes first.
 * @property act saves it with an Undo in [NextSteps.justDone], or opens the page where it is done.
 */
class NextStep(
    val id: String,
    val title: String,
    val details: List<String>,
    val action: String,
    val fit: Double,
    val at: LocalTime,
    val act: () -> Unit,
) {
    companion object {
        /** The [fit] of something that was started and isn't finished. */
        const val UNDER_WAY = 10.0
    }
}

/**
 * What a feature has for the card at the top of Today.
 *
 * @property steps `null` while loading.
 * @property justDone a line with what was just saved and Undo, or why it wasn't saved. `null` when there is neither.
 */
class NextSteps(val steps: List<NextStep>?, val justDone: (@Composable () -> Unit)? = null) {
    companion object {
        val NONE = NextSteps(emptyList())
    }
}
