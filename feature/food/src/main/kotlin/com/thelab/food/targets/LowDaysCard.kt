package com.thelab.food.targets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.LowDay
import com.thelab.core.data.NUTRITION_DAY
import com.thelab.core.data.NutritionDay
import com.thelab.core.data.NutritionDay.Status
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.text
import com.thelab.food.FoodOn
import kotlinx.coroutines.delay
import java.time.LocalDate

/** Such as "Fri, Apr 4: 620 kcal". */
fun LowDay.text(today: LocalDate) = "${day.text(today)}: ${kcal(energyCal)}"

/** What makes it look low, such as "You usually eat about 2,400 kcal." */
fun LowDay.comparison(): String = usualCal?.let { "You usually eat about ${kcal(it)}." } ?: "Your target was ${kcal(targetCal!!)}."

/** Asks about each of [days], and keeps the answers in view for as long as the page is open, to be able to change one. */
@Composable
fun LowDaysCard(days: List<LowDay>, today: LocalDate, navigator: Navigator) {
    // By day, whether everything was logged.
    var answers by rememberSaveable { mutableStateOf(emptyMap<String, Boolean>()) }
    val save = rememberSave()
    // An answer moves the next question up. The second tap of a double tap must not answer that one too, or undo this one.
    var ready by remember(answers) { mutableStateOf(answers.isEmpty()) }
    LaunchedEffect(answers) {
        delay(500)
        ready = true
    }
    val enabled = ready && !save.busy
    val open = days.associateBy { it.day }
    val all = (open.keys + answers.keys.map(LocalDate::parse)).sorted()
    if (all.isEmpty()) return
    LabCard(title = "Did you log everything?", icon = LabIcons.question) {
        save.message?.let { Message(it) }
        for ((n, day) in all.withIndex()) {
            val low = open[day]
            val top = Modifier.padding(top = if (n == 0) 0.dp else 16.dp)
            if (low != null) {
                Text(low.text(today), top, style = MaterialTheme.typography.titleMedium)
                LabHint(low.comparison())
                fun answer(isAll: Boolean) {
                    answers += day.toString() to isAll
                    save { set(NUTRITION_DAY, NutritionDay(day, if (isAll) Status.COMPLETE else Status.PARTIAL)) }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                    LabSecondaryButton("I missed some", { answer(isAll = false) }, Modifier.weight(1f), enabled = enabled)
                    LabSecondaryButton("That was all", { answer(isAll = true) }, Modifier.weight(1f), enabled = enabled)
                }
                TextButton(onClick = { navigator.open(FoodOn(day)) }) { Text("See or add food") }
            } else {
                Text(day.text(today), top, style = MaterialTheme.typography.titleMedium)
                LabHint(if (answers[day.toString()] == true) "It counts as a full day." else "Partially logged, so it's left out of your averages and calories burned.")
                TextButton(
                    onClick = {
                        answers -= day.toString()
                        save { clear(NUTRITION_DAY, day) }
                    },
                    enabled = enabled,
                ) { Text("Change my answer") }
            }
        }
    }
}
