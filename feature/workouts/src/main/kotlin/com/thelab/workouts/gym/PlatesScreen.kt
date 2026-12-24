package com.thelab.workouts.gym

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thelab.core.Navigator
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.GYM
import com.thelab.core.data.Gym
import com.thelab.core.data.Muscle
import com.thelab.core.data.Record
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.gyms
import com.thelab.core.data.preferences
import com.thelab.core.data.shownLoad
import com.thelab.core.data.toGrams
import com.thelab.core.data.usualGym
import com.thelab.core.isShown
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.core.ui.rememberSaved
import com.thelab.workouts.Plates
import com.thelab.workouts.library.ExerciseLibrary

private class PlatesInfo(val gyms: List<Record<Gym>>, val usual: String?, val exercise: Exercise?, val unit: WeightUnit)

/** Plates and warm-ups for a weight that is typed here. */
@Composable
internal fun PlatesScreen(key: Plates, navigator: Navigator) {
    val library = ExerciseLibrary.of(LocalContext.current)
    val saved = rememberSaved(key) {
        PlatesInfo(gyms(), usualGym()?.id, key.exerciseId?.let { library.find(this, it)?.exercise }, preferences().weightUnit)
    }
    val info = saved.value
    var pickedGym by rememberSaveable { mutableStateOf(key.gymId) }
    var pickedBar by rememberSaveable { mutableIntStateOf(0) }
    val record = info?.gyms?.run { firstOrNull { it.id == pickedGym } ?: firstOrNull { it.id == info.usual } }
    if (info == null || record == null) {
        LabScreen("Work out plates", onBack = navigator::back) {
            if (saved.unreadable) LabUnreadable()
            if (info != null) {
                LabHint("Add your gym first, with its bars and plates.")
                LabButton("Add your gym", onClick = { navigator.open(NameGym()) })
            }
        }
        return
    }
    val gym = record.data
    val bar = gym.bars.getOrNull(pickedBar) ?: gym.bars.firstOrNull()
    val loads = remember(record, info.exercise, bar) {
        if (info.exercise != null) loadsFor(gym, key.exerciseId!!, info.exercise, info.unit)
        else bar?.let { loadsFor(gym.copy(bars = listOf(it), machines = emptyList()), "", example(it.equipment), info.unit) }
    }
    val unit = loads?.unit ?: gym.weightUnit
    val weight = rememberNumberEntry(key.weightG?.let(unit::shownLoad), maxDigits = 4, key = unit)

    LabScreen(
        title = info.exercise?.name ?: "Work out plates",
        onBack = navigator::back,
        bottom = {
            LabNumberField("Weight in all", weight, selected = true, onSelect = {}, Modifier.fillMaxWidth(), unit.label)
            LabNumberPad(weight, "Done", onAction = navigator::back, step = (if (unit == WeightUnit.LB) "5" else "2.5").toBigDecimal())
        },
    ) {
        if (info.gyms.size > 1) {
            LabChips(info.gyms.map { it.id }, listOf(record.id), { id -> info.gyms.first { it.id == id }.data.name }, {
                pickedGym = it
                pickedBar = 0
            }, inOneRow = true)
        }
        if (info.exercise == null && gym.bars.size > 1) {
            LabChips(gym.bars.indices.toList(), listOf(gym.bars.indexOf(bar)), { gym.bars[it].name }, { pickedBar = it }, inOneRow = true)
        }
        if (loads == null) {
            LabHint("This gym has no bars yet.")
            LabButton("Add a bar", onClick = { navigator.open(EditBar(record.id)) })
            return@LabScreen
        }
        val typed = weight.value?.let(unit::toGrams)
        if (typed == null) {
            LabHint("Type a weight to see what to put on.")
            return@LabScreen
        }
        Setup(typed, loads)
        WarmUps(typed, loads)
    }
}

private fun example(equipment: Equipment) = Exercise("Example", Muscle.CHEST, emptyList(), equipment, Tracking.WEIGHT_REPS)

@Composable
private fun Setup(typed: Long, loads: Loads) {
    val setup = loads.plates(typed)
    val closest = loads.nearest(typed)
    LabCard(title = if (loads.has(typed)) loads.unit.text(typed) else "Closest here: ${loads.unit.text(closest)}") {
        if (setup != null) {
            Text(setup.text, style = MaterialTheme.typography.headlineSmall)
            if (setup.plates.isNotEmpty()) PlatePicture(setup)
            if (setup.emptyG > 0) LabHint("${if (setup.hasBar) "Bar" else "Empty"}: ${loads.unit.text(setup.emptyG)}")
        } else if (!loads.known) {
            LabHint("Your gym doesn't say what this can be set to, so this goes by steps of ${if (loads.unit == WeightUnit.LB) "5 lb" else "2.5 kg"}.")
        }
    }
}

@Composable
private fun WarmUps(typed: Long, loads: Loads) {
    val sets = remember(typed, loads) { warmUps(loads.nearest(typed), loads) }
    LabCard(title = "Warm-up") {
        if (sets.isEmpty()) LabHint("Light enough to start right away.")
        for (set in sets) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(12.dp)) {
                Text("${loads.unit.text(set.weightG)} × ${set.reps}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                loads.plates(set.weightG)?.let {
                    Text(it.text, Modifier.weight(1.4f), MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** One side of the bar, from the inside out. Screen readers skip it, because the same is in words above it. */
@Composable
private fun PlatePicture(setup: PlateSetup) {
    val heaviest = setup.plates.maxOf { it.weightG }
    val each = setup.plates.flatMap { (size, count) -> List(count) { size } }
    Row(
        Modifier.fillMaxWidth().height(112.dp).clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val metal = MaterialTheme.colorScheme.outline
        Box(Modifier.width(28.dp).height(10.dp).background(metal, MaterialTheme.shapes.extraSmall))
        for (size in each) {
            val share = size.toFloat() / heaviest
            Box(
                Modifier.weight(1f, fill = false).widthIn(max = 40.dp).fillMaxWidth().height((44 + 68 * share).dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.extraSmall),
                contentAlignment = Alignment.Center,
            ) {
                // With too many plates for numbers to fit, the words above still say it all.
                if (each.size <= 7) {
                    Text(
                        setup.unit.shownLoad(size).toPlainString(),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Visible,
                        softWrap = false,
                    )
                }
            }
        }
        Box(Modifier.width(16.dp).height(10.dp).background(metal, MaterialTheme.shapes.extraSmall))
    }
}

/** What to put on for a set of a workout, on one line. Shows nothing for an exercise without plates. */
@Composable
internal fun PlatesLine(exercise: WorkoutExercise, weightG: Long?, gymId: String?) {
    if (weightG == null || !isShown(PLATES_PART)) return
    val read = rememberSaved(gymId) { listOfNotNull(gymId?.let { get(GYM, it)?.data }) to preferences().weightUnit }.value ?: return
    val (gyms, own) = read
    val setup = remember(read, exercise.exerciseId, exercise.exercise, weightG) {
        val loads = loadsFor(gyms.firstOrNull(), exercise.exerciseId, exercise.exercise, own)
        loads.plates(weightG)?.let { it to loads.has(weightG) }
    } ?: return
    val (plates, exact) = setup
    LabHint(if (exact) plates.text else "${plates.text}, for ${plates.unit.text(plates.weightG)}")
}
