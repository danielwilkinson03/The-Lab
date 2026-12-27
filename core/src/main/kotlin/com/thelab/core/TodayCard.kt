package com.thelab.core

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable

/**
 * Something the owner can put on Today, at the place they choose, or take off it.
 *
 * @property id remembers that choice. Never change it once released. When it is the id of [part] too, taking the card off
 * is the same as hiding that part.
 * @property label its name on the page where Today is arranged.
 * @property description what it shows, in a few words.
 * @property icon the same one as on the card itself.
 * @property startsOn whether it is there until the owner decides. Leave it out for something extra.
 * @property part what it belongs to. While that is hidden, so is the card, and putting the card on Today shows it again.
 * @property whenOff what Today still has to show or do without the card, such as a question that waits for an answer.
 */
class TodayCard(
    val id: String,
    val label: String,
    val description: String,
    val type: Type,
    @get:DrawableRes val icon: Int,
    val startsOn: Boolean = false,
    val part: FeaturePart? = null,
    val whenOff: @Composable (Navigator) -> Unit = {},
    val content: @Composable (Navigator) -> Unit,
) {
    enum class Type(val label: String) { TRACKER("Trackers"), CHART("Charts"), TOOL("Tools") }
}
