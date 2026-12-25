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
import com.thelab.core.ui.labChipColors
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.food.looksWrong
import java.math.BigDecimal

/**
 * Adds a food, or changes the one with this [id]. The numbers are in the order of a US label, for one serving.
 *
 * @param barcode for a new food, the code that was scanned and not found.
 * @param start what a new food's form begins with, when it corrects one from the food database or, with a [barcode], was found online.
 */
@Composable
fun EditFoodScreen(id: String?, barcode: String?, onBack: () -> Unit, onSaved: (id: String) -> Unit, start: CustomFood? = null) {
    EditRecord(CUSTOM_FOOD, id, "food", onBack, onSaved) { saved, editor ->
        FoodForm(saved, start, barcode?.let(::withoutLeadingZeros), editor, onBack)
    }
}

@Composable
private fun FoodForm(saved: CustomFood?, start: CustomFood?, scanned: String?, editor: Editor<CustomFood>, onBack: () -> Unit) {
    val before = saved ?: start
    val barcode = before?.barcode ?: scanned
    var name by rememberSaveable { mutableStateOf(before?.name.orEmpty()) }
    var brand by rememberSaveable { mutableStateOf(before?.brand.orEmpty()) }
    var serving by rememberSaveable { mutableStateOf(before?.servingName ?: "1 serving") }
    var inMilliliters by rememberSaveable { mutableStateOf(before?.servingVolumeUl != null) }

    val size = FormNumber("One serving is", if (inMilliliters) "ml" else "g", entry(before?.servingWeightMg ?: before?.servingVolumeUl))
    val calories = FormNumber("Calories", "kcal", entry(before?.nutrients?.energyCal))
    val fat = FormNumber("Fat", "g", entry(before?.nutrients?.fatMg))
    val carbs = FormNumber("Carbs", "g", entry(before?.nutrients?.carbsMg))
    val fiber = FormNumber("Fiber", "g", entry(before?.nutrients?.fiberMg))
    val protein = FormNumber("Protein", "g", entry(before?.nutrients?.proteinMg))
    val numbers = rememberFormNumbers(size, calories, fat, carbs, fiber, protein)

    val nutrients = Nutrients(
        energyCal = calories.entry.thousandths(),
        proteinMg = protein.entry.thousandths(),
        carbsMg = carbs.entry.thousandths(),
        fatMg = fat.entry.thousandths(),
        fiberMg = fiber.entry.thousandths(),
    )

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
                            nutrients = nutrients,
                        ),
                    )
                },
            )
        },
    ) {
        if (saved == null && start != null && scanned != null) {
            LabHint("Filled in from Open Food Facts, which anyone can edit. Check every number against your label before saving.")
        } else if (start != null) {
            LabHint("Change what doesn't match your label. From then on your version is used, and past entries stay as they are.")
        } else if (saved == null && barcode != null) {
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
            FilterChip(selected = !inMilliliters, onClick = { inMilliliters = false }, label = { Text("Grams") }, colors = labChipColors())
            FilterChip(selected = inMilliliters, onClick = { inMilliliters = true }, label = { Text("Milliliters") }, colors = labChipColors())
        }
        NumberRow(numbers, fat, carbs)
        NumberRow(numbers, fiber, protein)
        if (nutrients.looksWrong()) {
            LabHint("Worth a second look: these calories don't match the protein, carbs and fat. That is normal for alcohol, fiber and sugar-free sweeteners.")
        }
        if (saved != null) {
            LabSecondaryButton("Delete food", editor::delete)
            LabHint("Changing or deleting this food never changes what you already logged.")
        }
    }
}

@Composable
private fun entry(thousandths: Long?): NumberEntry = rememberNumberEntry(thousandths?.let { BigDecimal.valueOf(it, 3) }, maxDecimals = 2)

internal fun NumberEntry.thousandths(): Long? = value?.movePointRight(3)?.toLong()
