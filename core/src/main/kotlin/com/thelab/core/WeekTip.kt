package com.thelab.core

import androidx.navigation3.runtime.NavKey
import com.thelab.core.data.Editor
import java.time.OffsetDateTime

/**
 * Something to change for the week ahead, for the weekly review and for Claude.
 *
 * @property id the same for as long as it is the same suggestion.
 * @property title what to do, or what the app did, in a few words.
 * @property why the numbers behind it.
 * @property open the page with more about it, or where the owner does it.
 * @property button what one tap does, such as "Use from today". `null` when it can only be done on the page.
 * @property take makes the change after that tap. It has to look again whether the change still fits, and use `doWhenAsked`,
 * so that the review can offer Undo.
 */
class WeekTip(
    val id: String,
    val title: String,
    val why: String,
    val open: NavKey,
    val button: String? = null,
    val take: (Editor.(OffsetDateTime) -> Unit)? = null,
)
