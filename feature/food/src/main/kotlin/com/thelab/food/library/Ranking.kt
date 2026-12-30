package com.thelab.food.library

import java.text.Normalizer

/** What was typed, as separate plain words. The search index holds words made plain in the same way. */
internal fun searchWords(text: String): List<String> =
    plainWords(text).filter { it !in FILLER }.distinct().take(8)

/** Lower case, no accents or apostrophes. `plain` in food-data/build_food_database.py must do the same. */
internal fun plainWords(text: String): List<String> =
    Normalizer.normalize(text.lowercase(), Normalizer.Form.NFKD)
        .replace(DROPPED, "").replace(LONE_LETTER, "$1").split(NOT_A_WORD).filter(String::isNotEmpty)

/** The foods that match everything in [query], best first, for foods that don't come from the USDA's index. */
fun List<Food>.matching(query: String): List<Food> {
    val words = searchWords(query)
    if (words.isEmpty()) return emptyList()
    return filter { food ->
        val own = plainWords("${food.name} ${food.brand.orEmpty()}")
        words.all { typed -> own.any { likeness(it, typed) > 0 } }
    }.sortedByDescending { it.score(words) }
}

/** Whether one of the typed [words] is a whole word of this name, or the start of one with at least three letters. */
internal fun String.hasWordFrom(words: List<String>): Boolean =
    searchWords(this).any { own -> words.any { likeness(own, it) > if (it.length < 3) 0.4 else 0.0 } }

/**
 * The foods that a whole typed meal may be about, such as "Protein shake" in "two eggs and my protein shake", in the order
 * they were typed. It is meant for the owner's own foods, and rather finds one too many than none.
 */
internal fun List<Food>.mentionedIn(meal: String, most: Int = 8): List<Food> {
    val byName = map { it to nameWords(it.name) }.filter { it.second.isNotEmpty() }
    fun List<String>.has(word: String) = any { likeness(word, it) > 0.9 }
    return meal.split(BETWEEN_FOODS).flatMap { part ->
        val typed = nameWords(part).filter { it !in AMOUNTS && it.none(Char::isDigit) }
        byName.filter { (food, name) ->
            val own = name + plainWords(food.brand.orEmpty())
            val found = name.count { typed.has(it) }
            // The whole name, or at least half of it when nothing else was typed.
            found == name.size || typed.isNotEmpty() && found * 2 >= name.size && typed.all { word -> own.any { likeness(it, word) > 0.9 } }
        }.sortedByDescending { (food) -> food.score(typed) }.take(2).map { it.first }
    }.distinctBy { it.id }.take(most)
}

/** How many foods [text] seems to list. "Chicken and rice" counts as two, although it can be one dish. */
internal fun foodsListedIn(text: String): Int = text.split(BETWEEN_FOODS).count { part -> part.any(Char::isLetter) }

private fun nameWords(text: String) = plainWords(text).filter { it !in FILLER }

/**
 * How well a food fits the typed [words]. The USDA writes names as "Cheese, cheddar, sharp", most important part
 * first, so words found early count more and every word nobody asked for counts a little against it.
 */
internal fun Food.score(words: List<String>, standing: Int = 0): Double {
    val parts = (listOfNotNull(brand) + name.split(',')).map { part -> plainWords(part).filter { it !in FILLER } }.filter { it.isNotEmpty() }
    val own = parts.flatMapIndexed { place, part -> part.map { it to place } }
    val used = mutableSetOf<Int>()
    var score = 0.0
    for (typed in words) {
        val fit = own.map { (word, place) -> likeness(word, typed) * if (place == 0) 10 else if (place < 3) 8 else 6 }
        val best = fit.indices.maxByOrNull { fit[it] }?.takeIf { fit[it] > 0 }
        // Found only by another name, such as "chickpea" for garbanzo beans.
        score += best?.let { fit[it] } ?: 2.0
        if (best != null) used += best
    }
    if (own.isNotEmpty() && words.any { likeness(own[0].first, it) > 0.9 }) score += 4
    if (parts.isNotEmpty() && parts[0].all { word -> words.any { likeness(word, it) > 0.9 } }) score += 3
    score -= own.indices.filter { it !in used }.sumOf { if (own[it].first in ORDINARY) 0.15 else 0.7 }
    score += when (origin) {
        FoodOrigin.LAB -> 1.5
        FoodOrigin.REFERENCE -> 1.0
        FoodOrigin.ESTIMATE -> 0.5
        else -> 0.0
    }
    return score + if (standing > 0) 7 else if (standing < 0) -5 else 0
}

/** 1 for the same word, almost that for its plural, and less when [typed] is only the start of it. */
private fun likeness(word: String, typed: String): Double = when {
    word == typed -> 1.0
    word.startsWith(typed) -> if (word.substring(typed.length) in PLURALS) 0.95 else 0.4
    typed.startsWith(word) && typed.substring(word.length) in PLURALS -> 0.95
    word.endsWith("ies") && typed == word.dropLast(3) + "y" -> 0.95
    typed.endsWith("ies") && word == typed.dropLast(3) + "y" -> 0.95
    else -> 0.0
}

private val DROPPED = Regex("['’`\\u0300-\\u036f]")

/** Makes one word of "M&M's" and "H-E-B". */
private val LONE_LETTER = Regex("(?<![a-z0-9])([a-z0-9])(?:\\s*&\\s*|[.-])(?=[a-z]{1,2}(?![a-z0-9]))")
private val NOT_A_WORD = Regex("[^a-z0-9]+")
private val BETWEEN_FOODS = Regex("[,;\\n+&]|\\.\\s|\\b(?:and|with|plus|then)\\b", RegexOption.IGNORE_CASE)
private val AMOUNTS = (
    "one two three four five six seven eight nine ten half quarter couple few some my big small large medium little extra more " +
        "cup cups glass glasses bowl plate slice slices piece pieces scoop scoops serving servings handful bottle can tbsp tsp tablespoon teaspoon " +
        "tablespoons teaspoons g gram grams kg oz ounce ounces lb ml i had ate for on breakfast lunch dinner snack"
    ).split(' ').toSet()
private val PLURALS = setOf("s", "es")
private val FILLER = setOf("of", "with", "and", "the", "a", "an", "in", "or")
private val ORDINARY = setOf("raw", "whole", "plain", "fresh", "cooked")
