package com.thelab.food.custom

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.thelab.core.data.CUSTOM_FOOD
import com.thelab.core.data.CustomFood
import com.thelab.core.data.Nutrients
import com.thelab.core.data.withoutLeadingZeros
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.NumberEntry
import com.thelab.core.ui.rememberNumberEntry
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Adds a food, or changes the one with this [id]. The numbers are in the order of a US label, for one serving.
 *
 * @param barcode for a new food, the code that was scanned and not found.
 */
@Composable
fun EditFoodScreen(id: String?, barcode: String?, onBack: () -> Unit, onSaved: (id: String) -> Unit) {
    EditRecord(CUSTOM_FOOD, id, "food", onBack, onSaved) { saved, editor ->
        FoodForm(saved, saved?.barcode ?: barcode?.let(::withoutLeadingZeros), editor, onBack)
    }
}

@Composable
private fun FoodForm(saved: CustomFood?, barcode: String?, editor: Editor<CustomFood>, onBack: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(saved?.name.orEmpty()) }
    var brand by rememberSaveable { mutableStateOf(saved?.brand.orEmpty()) }
    var serving by rememberSaveable { mutableStateOf(saved?.servingName ?: "1 serving") }
    var inMilliliters by rememberSaveable { mutableStateOf(saved?.servingVolumeUl != null) }

    val size = FormNumber("One serving is", if (inMilliliters) "ml" else "g", entry(saved?.servingWeightMg ?: saved?.servingVolumeUl))
    val calories = FormNumber("Calories", "kcal", entry(saved?.nutrients?.energyCal))
    val fat = FormNumber("Fat", "g", entry(saved?.nutrients?.fatMg))
    val carbs = FormNumber("Carbs", "g", entry(saved?.nutrients?.carbsMg))
    val fiber = FormNumber("Fiber", "g", entry(saved?.nutrients?.fiberMg))
    val protein = FormNumber("Protein", "g", entry(saved?.nutrients?.proteinMg))
    val numbers = rememberFormNumbers(size, calories, fat, carbs, fiber, protein)

    val leave = confirmLeaving(listOf(name, brand, serving, "$inMilliliters") + numbers.all.map { it.entry.text }, onBack)
    val missing = listOfNotNull(
        "a name".takeIf { name.isBlank() },
        "a serving".takeIf { serving.isBlank() },
        "calories".takeIf { calories.entry.value == null },
    )

    LabScreen(
        title = if (saved == null) "New food" else "Edit food",
        onBack = leave,
        bottom = {
            FormPad(numbers)
            if (missing.isNotEmpty() && numbers.selected == null) LabHint("Still needs ${missing.joinToString(" and ")}.")
            editor.problem?.let { Text(it) }
            LabButton(
                "Save food",
                enabled = missing.isEmpty(),
                onClick = {
                    // A serving of zero grams means nobody typed a weight.
                    val servingSize = size.entry.thousandths()?.takeIf { it > 0 }
                    editor.save(
                        CustomFood(
                            name = name.trim(),
                            brand = brand.trim().ifEmpty { null },
                            barcode = barcode,
                            servingName = serving.trim(),
                            servingWeightMg = servingSize.takeIf { !inMilliliters },
                            servingVolumeUl = servingSize.takeIf { inMilliliters },
                            nutrients = Nutrients(
                                energyCal = calories.entry.thousandths(),
                                proteinMg = protein.entry.thousandths(),
                                carbsMg = carbs.entry.thousandths(),
                                fatMg = fat.entry.thousandths(),
                                fiberMg = fiber.entry.thousandths(),
                            ),
                        ),
                    )
                },
            )
        },
    ) {
        if (saved == null && barcode != null) {
            LabHint("No food found for barcode $barcode. Add it once from the label, and the next scan finds it.")
        } else if (barcode != null) {
            LabHint("Barcode $barcode")
        }
        NameField("Name", name, { name = it }, numbers)
        NameField("Brand (optional)", brand, { brand = it }, numbers, capitals = KeyboardCapitalization.Words)
        NameField("Serving", serving, { serving = it }, numbers, hint = "As on the label, such as 1 bar or 2/3 cup")
        LabHint("Numbers for one serving. Leave one empty if you don't know it.")
        NumberRow(numbers, size, calories)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = !inMilliliters, onClick = { inMilliliters = false }, label = { Text("Grams") })
            FilterChip(selected = inMilliliters, onClick = { inMilliliters = true }, label = { Text("Milliliters") })
        }
        NumberRow(numbers, fat, carbs)
        NumberRow(numbers, fiber, protein)
        mismatch(calories.entry.value, protein.entry.value, carbs.entry.value, fat.entry.value)?.let { LabHint(it) }
        if (saved != null) {
            LabSecondaryButton("Delete food", editor::delete)
            LabHint("Changing or deleting this food never changes what you already logged.")
        }
    }
}

@Composable
private fun entry(thousandths: Long?): NumberEntry = rememberNumberEntry(thousandths?.let { BigDecimal.valueOf(it, 3) }, maxDecimals = 2)

internal fun NumberEntry.thousandths(): Long? = value?.movePointRight(3)?.toLong()

/** Points out calories that don't fit the macros, which is usually a slip of the finger. Alcohol and fiber can explain it too. */
internal fun mismatch(calories: BigDecimal?, protein: BigDecimal?, carbs: BigDecimal?, fat: BigDecimal?): String? {
    if (calories == null || protein == null || carbs == null || fat == null) return null
    val expected = (protein + carbs) * BigDecimal(4) + fat * BigDecimal(9)
    val apart = (calories - expected).abs()
    if (apart <= BigDecimal(30) || apart * BigDecimal(5) <= calories.max(expected)) return null
    return "Worth a second look: these macros add up to about ${expected.setScale(0, RoundingMode.HALF_UP).toPlainString()} kcal."
}
