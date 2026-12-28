package com.thelab.food.custom

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.thelab.core.isShown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.NumberEntry
import com.thelab.core.ui.labChipColors
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.food.label.LabelCamera
import com.thelab.food.label.LabelCameraView
import com.thelab.food.label.LabelReading
import com.thelab.food.label.ReadLabelScreen
import com.thelab.food.looksWrong
import java.math.BigDecimal

/**
 * Adds a food, or changes the one with this [id]. The numbers are in the order of a US label, for one serving.
 *
 * @param barcode for a new food, the code that was scanned and not found.
 * @param start what a new food's form begins with, when it corrects one from the food database or, with a [barcode], was found online.
 */
@Composable
fun EditFoodScreen(id: String?, barcode: String?, onBack: () -> Unit, onSaved: (id: String) -> Unit, start: CustomFood? = null) =
    EditFoodScreen(id, barcode, onBack, onSaved, start) { isLit, onSee, onFail, modifier -> LabelCamera(isLit, onSee, onFail, modifier) }

@Composable
internal fun EditFoodScreen(id: String?, barcode: String?, onBack: () -> Unit, onSaved: (id: String) -> Unit, start: CustomFood?, camera: LabelCameraView) {
    EditRecord(CUSTOM_FOOD, id, "food", onBack, onSaved) { saved, editor ->
        FoodForm(saved, start, barcode?.let(::withoutLeadingZeros), editor, onBack, camera)
    }
}

@Composable
private fun FoodForm(saved: CustomFood?, start: CustomFood?, scanned: String?, editor: Editor<CustomFood>, onBack: () -> Unit, camera: LabelCameraView) {
    val before = saved ?: start
    val barcode = before?.barcode ?: scanned
    var name by rememberSaveable { mutableStateOf(before?.name.orEmpty()) }
    var brand by rememberSaveable { mutableStateOf(before?.brand.orEmpty()) }
    var serving by rememberSaveable { mutableStateOf(before?.servingName ?: "1 serving") }
    var inMilliliters by rememberSaveable { mutableStateOf(before?.servingVolumeUl != null) }

    // What the form's numbers start from after the camera read a label, and which of them it couldn't read.
    var filled by rememberSaveable { mutableStateOf<HashMap<String, String>?>(null) }
    var readings by rememberSaveable { mutableIntStateOf(0) }
    var unread by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var isReading by rememberSaveable { mutableStateOf(false) }

    @Composable
    fun number(label: String, unit: String, first: Long?) = FormNumber(
        label,
        unit,
        rememberNumberEntry(filled.let { if (it == null) first?.let { n -> BigDecimal.valueOf(n, 3) } else it[label]?.toBigDecimalOrNull() }, maxDecimals = 2, key = readings),
    )
    val size = number("One serving is", if (inMilliliters) "ml" else "g", before?.servingWeightMg ?: before?.servingVolumeUl)
    val calories = number("Calories", "kcal", before?.nutrients?.energyCal)
    val fat = number("Fat", "g", before?.nutrients?.fatMg)
    val carbs = number("Carbs", "g", before?.nutrients?.carbsMg)
    val fiber = number("Fiber", "g", before?.nutrients?.fiberMg)
    val protein = number("Protein", "g", before?.nutrients?.proteinMg)
    val numbers = rememberFormNumbers(size, calories, fat, carbs, fiber, protein)

    val nutrients = Nutrients(
        energyCal = calories.entry.thousandths(),
        proteinMg = protein.entry.thousandths(),
        carbsMg = carbs.entry.thousandths(),
        fatMg = fat.entry.thousandths(),
        fiberMg = fiber.entry.thousandths(),
    )

    val leave = confirmLeaving(listOf(name, brand, serving, "$inMilliliters") + numbers.all.map { it.entry.text }, onBack)
    if (isReading) {
        ReadLabelScreen(
            onBack = { isReading = false },
            onRead = { label ->
                val read = listOf(size to label.serving?.size, calories to label.calories, fat to label.fat, carbs to label.carbs, fiber to label.fiber, protein to label.protein)
                // A number that couldn't be read keeps what was typed.
                filled = HashMap(read.mapNotNull { (number, value) -> (value?.toPlainString() ?: number.entry.text).ifEmpty { null }?.let { number.label to it } }.toMap())
                readings++
                unread = ArrayList(read.filter { it.second == null }.map { (number, _) -> if (number === size) "the serving size" else number.label.lowercase() })
                label.serving?.let {
                    inMilliliters = it.inMilliliters
                    if (it.name != null) serving = it.name
                }
                isReading = false
            },
            camera = camera,
        )
        return
    }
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
        if (filled != null) {
            LabHint(
                "Read from the label. Check every number before saving." +
                    if (unread.isEmpty()) "" else " It couldn't read ${unread.joinToString(", ")}.",
            )
        } else if (saved == null && start != null && scanned != null) {
            LabHint("Filled in from Open Food Facts, which anyone can edit. Check every number against your label before saving.")
        } else if (start != null) {
            LabHint("Change what doesn't match your label. From then on your version is used, and past entries stay as they are.")
        } else if (saved == null && barcode != null) {
            LabHint("No food found for barcode $barcode. Add it once from the label, and the next scan finds it.")
        } else if (barcode != null) {
            LabHint("Barcode $barcode")
        }
        if (isShown(LabelReading)) {
            LabSecondaryButton("Read the label with the camera", {
                numbers.select(null)
                isReading = true
            }, icon = LabIcons.camera)
        }
        NameField("Name", name, { name = it }, numbers)
        NameField("Brand (optional)", brand, { brand = it }, numbers, capitals = KeyboardCapitalization.Words)
        NameField("Serving", serving, { serving = it }, numbers, hint = "As on the label, such as 1 bar or 2/3 cup")
        LabHint("Numbers for one serving. Leave one empty if you don't know it.")
        NumberRow(numbers, size, calories)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = !inMilliliters, onClick = { inMilliliters = false }, label = { Text("Grams") }, colors = labChipColors(!inMilliliters))
            FilterChip(selected = inMilliliters, onClick = { inMilliliters = true }, label = { Text("Milliliters") }, colors = labChipColors(inMilliliters))
        }
        NumberRow(numbers, fat, carbs)
        NumberRow(numbers, fiber, protein)
        if (nutrients.looksWrong()) {
            LabHint("Worth a second look: these calories don't match the protein, carbs and fat. That is normal for alcohol, fiber and sugar-free sweeteners.")
        }
        if (saved != null) {
            LabSecondaryButton("Delete food", editor::delete, icon = LabIcons.delete)
            LabHint("Changing or deleting this food never changes what you already logged.")
        }
    }
}

internal fun NumberEntry.thousandths(): Long? = value?.movePointRight(3)?.toLong()
