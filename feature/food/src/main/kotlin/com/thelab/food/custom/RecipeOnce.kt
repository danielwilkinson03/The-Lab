package com.thelab.food.custom

import com.thelab.core.data.Ingredient
import com.thelab.core.data.Recipe
import com.thelab.core.data.Record
import com.thelab.food.library.Food
import kotlinx.serialization.Serializable
import java.math.BigDecimal

/**
 * A recipe as it was made one time. Only what is logged from it is saved: [saved] is a copy, and the recipe itself never changes.
 *
 * @property ingredients in the order of [saved]'s own. `null` was left out.
 */
@Serializable
internal data class RecipeOnce(
    val saved: Recipe,
    val ingredients: List<Ingredient?> = saved.ingredients,
    val cookedWeightMg: Long? = saved.cookedWeightMg,
) {
    val isChanged get() = ingredients != saved.ingredients || cookedWeightMg != saved.cookedWeightMg

    /** Its name says what was different, so the log still does long after. `null` while everything is left out. */
    fun recipe(): Recipe? {
        val used = ingredients.filterNotNull().ifEmpty { return null }
        val changes = changes()
        val name = if (changes.isEmpty()) saved.name else "${saved.name} (${changes.shortened()})"
        return saved.copy(name = name, ingredients = used, cookedWeightMg = cookedWeightMg)
    }

    /** Has no id that finds it again, so an entry logged from it must not have one either. */
    fun asFood(): Food? = recipe()?.let { Record("once", 0, it).asFood() }

    /** Such as "Beef instead of Turkey", "no Cheese" or "less Rice". */
    fun changes(): List<String> {
        val names = (saved.ingredients + ingredients.filterNotNull()).map { it.name }.distinct()
        // USDA names start with the food itself: "Turkey, ground, raw". That is enough unless two of them start the same.
        fun Ingredient.short() = name.firstPart().takeIf { part -> names.count { it.firstPart().equals(part, ignoreCase = true) } == 1 } ?: name
        return saved.ingredients.zip(ingredients).mapNotNull { (old, new) ->
            when {
                new == null -> "no ${old.short()}"
                !new.isSameFoodAs(old) -> if (new.name == old.name) "another ${new.short()}" else "${new.short()} instead of ${old.short()}"
                else -> when (new.size.compareTo(old.size)) {
                    0 -> null
                    1 -> "more ${old.short()}"
                    else -> "less ${old.short()}"
                }
            }
        }
    }
}

/** Whether only the amount can differ. */
internal fun Ingredient.isSameFoodAs(other: Ingredient) =
    name == other.name && brand == other.brand && source == other.source && measure == other.measure && per == other.per && nutrients == other.nutrients

/** How much goes into the dish, in its [Ingredient.measure]. */
internal val Ingredient.size: BigDecimal get() = BigDecimal.valueOf(amount) * BigDecimal.valueOf(unitSize)

private fun String.firstPart() = substringBefore(',').trim()

private fun List<String>.shortened() = if (size <= 3) joinToString() else take(2).joinToString() + " and ${size - 2} more changes"
