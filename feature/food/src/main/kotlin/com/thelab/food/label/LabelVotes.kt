package com.thelab.food.label

import java.math.BigDecimal

/**
 * Compares what several pictures of the same label say. A number counts once two pictures agree on it, and only while
 * no other number comes close, because a wrong one is worse than a missing one.
 */
internal class LabelVotes {
    private val seen = ArrayList<LabelNumbers>()
    private var extra = 0

    /** What the pictures agree on so far. */
    var agreed = LabelNumbers()
        private set

    /** True when there is nothing left to wait for. */
    var isDone = false
        private set

    fun add(numbers: LabelNumbers) {
        if (numbers == LabelNumbers()) return
        seen += numbers
        agreed = LabelNumbers(
            serving = agree { it.serving?.let { size -> ServingSize(null, size.size.simplest(), size.inMilliliters) } }?.let { size -> size.copy(name = nameOf(size)) },
            calories = agree { it.calories?.simplest() },
            fat = agree { it.fat?.simplest() },
            carbs = agree { it.carbs?.simplest() },
            fiber = agree { it.fiber?.simplest() },
            protein = agree { it.protein?.simplest() },
        )
        val hasMost = with(agreed) { serving != null && calories != null && fat != null && carbs != null && protein != null }
        // Many labels leave fiber out, so don't wait for it forever.
        if (hasMost) extra++ else extra = 0
        isDone = hasMost && (agreed.fiber != null || extra > WAIT_FOR_FIBER)
    }

    private fun <T : Any> agree(value: (LabelNumbers) -> T?): T? {
        val counts = seen.mapNotNull(value).groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        val first = counts.firstOrNull() ?: return null
        val second = counts.getOrNull(1)?.value ?: 0
        return first.key.takeIf { first.value >= 2 && first.value >= 2 * second }
    }

    private fun nameOf(size: ServingSize) =
        seen.mapNotNull { it.serving }.filter { it.size.compareTo(size.size) == 0 && it.inMilliliters == size.inMilliliters }.mapNotNull { it.name }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

    private companion object {
        const val WAIT_FOR_FIBER = 3
    }
}

/** Makes 9.0 and 9 the same. */
private fun BigDecimal.simplest() = stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }
