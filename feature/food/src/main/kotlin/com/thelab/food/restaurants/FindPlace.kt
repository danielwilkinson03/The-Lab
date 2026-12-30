package com.thelab.food.restaurants

import com.thelab.food.library.plainWords

/** The [places] whose name is like what was typed, best first. "example gril" finds "Example Grill", and so does a small slip. */
internal fun <T> List<T>.placesLike(typed: String, name: (T) -> String): List<T> {
    val query = typed.letters()
    if (query.isEmpty()) return this
    return mapNotNull { place ->
        val own = name(place).letters()
        val slips = if (query.length < 5) 0 else if (query.length < 9) 1 else 2
        val rank = when {
            own.startsWith(query) -> 0
            plainWords(name(place)).any { it.startsWith(query) } -> 1
            query.length >= 3 && query in own -> 2
            // Someone may type more than the name on the menu, such as "Example Grill downtown".
            own.length >= 5 && query.startsWith(own) -> 2
            slips > 0 && (-slips..slips).any { more -> own.take(query.length + more).isWithin(slips, query) } -> 3
            else -> return@mapNotNull null
        }
        place to rank
    }.sortedBy { it.second }.map { it.first }
}

private fun String.letters() = lowercase().filter(Char::isLetterOrDigit)

/** Whether at most [most] letters have to be changed, added or left out to turn this into [other]. */
private fun String.isWithin(most: Int, other: String): Boolean {
    var row = IntArray(other.length + 1) { it }
    for (i in indices) {
        val next = IntArray(other.length + 1)
        next[0] = i + 1
        for (j in other.indices) next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (this[i] == other[j]) 0 else 1)
        row = next
    }
    return row.last() <= most
}
