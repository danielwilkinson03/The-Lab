package com.thelab.food

import com.thelab.core.data.CustomFood
import com.thelab.core.data.Nutrients
import com.thelab.core.data.withoutLeadingZeros
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.HttpURLConnection
import java.net.URI

/**
 * Open Food Facts, a free food database that volunteers fill in. It is asked only when the phone doesn't know a
 * barcode. The owner allowed sending the barcode and nothing else, so never add a name, an amount or a contact
 * address to the request.
 *
 * Its numbers are only a start for the owner to check against the label, and never go into the log by themselves.
 */
internal class OpenFoodFacts(private val address: String = "https://world.openfoodfacts.org") {
    /** `null` when it doesn't have the barcode. Throws [IOException] when no usable answer came back. */
    suspend fun find(barcode: String): CustomFood? = withContext(Dispatchers.IO) {
        val request = URI("$address/api/v2/product/$barcode.json?fields=$FIELDS").toURL().openConnection() as HttpURLConnection
        try {
            request.connectTimeout = 5_000
            request.readTimeout = 8_000
            request.useCaches = false
            // Otherwise a redirect could send the barcode to an address the owner never approved.
            request.instanceFollowRedirects = false
            // Android would otherwise send the phone's model here.
            request.setRequestProperty("User-Agent", "TheLab/1.0")
            request.setRequestProperty("Accept", "application/json")
            when (val status = request.responseCode) {
                200 -> parseProduct(request.inputStream.use { String(it.readNBytes(MAX_ANSWER_BYTES)) }, barcode)
                404 -> null
                else -> throw IOException("Open Food Facts answered $status")
            }
        } finally {
            request.disconnect()
        }
    }

    private companion object {
        const val FIELDS = "product_name,product_name_en,brands,serving_size,serving_quantity,serving_quantity_unit,product_quantity_unit,nutriments"
        const val MAX_ANSWER_BYTES = 1024 * 1024
    }
}

/** Reads an answer into one label serving, or 100 g or ml when it has no serving. `null` when it says nothing useful. */
internal fun parseProduct(answer: String, barcode: String): CustomFood? {
    val product = try {
        (Json.parseToJsonElement(answer) as? JsonObject ?: throw IOException("Not an answer from Open Food Facts"))["product"] as? JsonObject
    } catch (e: SerializationException) {
        throw IOException("Not an answer from Open Food Facts", e)
    } ?: return null
    val numbers = product["nutriments"] as? JsonObject ?: JsonObject(emptyMap())

    val servingSize = product.thousandths("serving_quantity")?.takeIf { it > 0 }
    // Without this the numbers are only per 100 g, and the serving can't be trusted to match them.
    val hasServing = servingSize != null && numbers.thousandths("energy-kcal_serving") != null
    val per = if (hasServing) "serving" else "100g"
    val unit = product.unit(hasServing)
    val size = if (hasServing) servingSize else 100_000L

    // No macro can weigh more than the food it is in. Volunteers do sometimes mix up milligrams and grams.
    fun macro(name: String) = numbers.thousandths("${name}_$per")?.takeIf { unit == "ml" || it <= size }
    val food = CustomFood(
        name = product.text("product_name_en") ?: product.text("product_name") ?: "",
        brand = product.text("brands")?.substringBefore(',')?.trim(),
        barcode = withoutLeadingZeros(barcode),
        servingName = product.text("serving_size")?.takeIf { hasServing } ?: if (hasServing) "1 serving" else "100 $unit",
        servingWeightMg = size.takeIf { unit == "g" },
        servingVolumeUl = size.takeIf { unit == "ml" },
        nutrients = Nutrients(
            energyCal = numbers.thousandths("energy-kcal_$per"),
            proteinMg = macro("proteins"),
            carbsMg = macro("carbohydrates"),
            fatMg = macro("fat"),
            fiberMg = macro("fiber"),
        ),
    )
    return food.takeIf { it.name.isNotEmpty() || it.nutrients != Nutrients.UNKNOWN }
}

/** Drinks count in milliliters. Not every product says so in the same place. */
private fun JsonObject.unit(hasServing: Boolean): String {
    val written = MILLILITERS.containsMatchIn(text("serving_size").orEmpty())
    val stated = if (hasServing) {
        text("serving_quantity_unit") ?: if (written) "ml" else text("product_quantity_unit")
    } else {
        text("product_quantity_unit") ?: text("serving_quantity_unit") ?: if (written) "ml" else null
    }
    return if (stated.equals("ml", ignoreCase = true)) "ml" else "g"
}

private val MILLILITERS = Regex("""\d\s*(ml|cl|dl|l|fl\.?\s*oz)\b""", RegexOption.IGNORE_CASE)

private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }?.take(200)

/** Numbers sometimes arrive as text. Anything out of a sensible range counts as unknown. */
private fun JsonObject.thousandths(key: String): Long? =
    text(key)?.toBigDecimalOrNull()?.takeIf { it.scale() in -10..100 && it.signum() >= 0 && it <= MOST }?.movePointRight(3)?.setScale(0, RoundingMode.HALF_UP)?.toLong()

private val MOST = BigDecimal(10_000)
