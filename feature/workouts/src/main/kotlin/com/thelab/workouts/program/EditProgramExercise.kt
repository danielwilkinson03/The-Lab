package com.thelab.workouts.program

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.thelab.core.data.Exercise
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Progression
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.isCardio
import com.thelab.core.data.shownLoad
import com.thelab.core.data.tidy
import com.thelab.core.data.toGrams
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabSwitchRow
import com.thelab.workouts.advice.ProgressionEditor
import com.thelab.workouts.session.DistanceUnit
import com.thelab.workouts.session.SetField
import com.thelab.workouts.session.cardioFields
import java.math.BigDecimal
import java.math.RoundingMode

/** One exercise of a workout: its sets, rest, superset and note. */
@Composable
internal fun ExercisePage(page: Page.OneExercise, draft: Draft, onBack: () -> Unit) {
    val routine = draft.routine(page.routineId) ?: return
    val place = routine.exercises.indexOfFirst { it.id == page.planId }
    val exercise = routine.exercises.getOrNull(place) ?: return
    val blocks = exercise.sets.blocks()
    var reordered by rememberSaveable { mutableStateOf(false) }
    val form = rememberNumberForm(
        listOf(
            PlanNumber("rest", "Rest between sets", exercise.restS?.toBigDecimal(), "seconds", step = BigDecimal(15)) {
                draft.change(page.routineId, exercise.copy(restS = it?.toLong()))
            },
        ),
    )
    val open = { block: SetBlock -> draft.page = Page.Sets(page.routineId, page.planId, block.place, block.size) }
    LabScreen(
        title = exercise.exercise.name,
        onBack = {
            form.commit()
            onBack()
        },
        bottom = if (form.isTyping) ({ with(form) { Pad() } }) else null,
    ) {
        LabCard(title = "Sets") {
            if (blocks.isEmpty()) LabHint("None yet")
            blocks.forEachIndexed { i, block ->
                PlanRow(
                    title = block.text(draft.opened.unit),
                    details = emptyList(),
                    onOpen = {
                        form.select(null)
                        open(block)
                    },
                    isFirst = i == 0,
                    isLast = i == blocks.lastIndex,
                    reordered = reordered,
                    onMove = { down -> draft.change(page.routineId, exercise.copy(sets = blocks.moved(i, down).flatMap { it.all })) },
                )
            }
            ReorderButton(blocks.size, reordered) { reordered = it }
            LabSecondaryButton(if (blocks.isEmpty()) "Add sets" else "Add different sets", onClick = {
                form.select(null)
                val new = blocks.lastOrNull()?.sets?.first() ?: PlannedSet()
                draft.change(page.routineId, exercise.copy(sets = exercise.sets + new))
                open(SetBlock(1, listOf(new), exercise.sets.size))
            })
        }
        UndoButton(draft)
        form.Fields("rest")
        LabHint("Leave it empty for your usual rest.")
        routine.exercises.getOrNull(place + 1)?.let { next ->
            LabCard(title = "Superset") {
                LabSwitchRow("In turns with ${next.exercise.name}", routine.isLinked(place), { draft.change(routine.withLink(place, it)) }, description = "One set of each, back to back")
            }
        }
        PlanTextField("Note (optional)", exercise.note.orEmpty(), { draft.change(page.routineId, exercise.copy(note = it.ifEmpty { null })) }, oneLine = false)
        if (exercise.exercise.countsReps) {
            // From the newest draft, because a second tap can come before the first one is shown.
            fun changeRule(change: (PlannedExercise) -> Progression?) {
                draft.exercise(page.routineId, page.planId)?.let { draft.change(page.routineId, it.copy(progression = change(it))) }
            }
            LabCard(title = "Next weight") {
                LabSwitchRow(
                    "Use a different rule here",
                    exercise.progression != null,
                    { on ->
                        form.select(null)
                        changeRule { if (on) it.progression ?: Progression() else null }
                    },
                    description = "Otherwise it follows the rule on the exercise's own page.",
                )
            }
            exercise.progression?.let { rule ->
                ProgressionEditor(rule, draft.opened.unit) { change -> changeRule { it.progression?.let(change) } }
            }
        }
        LabSecondaryButton("Swap for another exercise", onClick = {
            form.select(null)
            draft.page = Page.Swap(page.routineId, page.planId)
        })
        LabSecondaryButton("Remove from this workout", onClick = {
            draft.takeOut(exercise.exercise.name, draft.program.with(routine.without(exercise.id)))
            onBack()
        })
    }
}

private enum class Reps(val label: String) {
    RANGE("Range"), EXACT("Exact"), AT_LEAST("At least"), OPEN("Open");

    fun apply(set: PlannedSet) = when (this) {
        RANGE -> set
        EXACT -> (set.repsMin ?: set.repsMax).let { set.copy(repsMin = it, repsMax = it) }
        AT_LEAST -> set.copy(repsMin = set.repsMin ?: set.repsMax, repsMax = null)
        OPEN -> set.copy(repsMin = null, repsMax = null)
    }

    companion object {
        fun of(set: PlannedSet) = when {
            set.repsMin == null && set.repsMax == null -> OPEN
            set.repsMin == set.repsMax -> EXACT
            set.repsMax == null -> AT_LEAST
            else -> RANGE
        }
    }
}

private enum class Load(val label: String) {
    OPEN("Not fixed"), WEIGHT("Weight"), PERCENT("% of max");

    fun apply(set: PlannedSet) = set.copy(weightG = set.weightG.takeIf { this == WEIGHT }, percentTenths = set.percentTenths.takeIf { this == PERCENT })

    companion object {
        fun of(set: PlannedSet) = when {
            set.weightG != null -> WEIGHT
            set.percentTenths != null -> PERCENT
            else -> OPEN
        }
    }
}

// More than this can't be saved, and is a slip of the thumb anyway.
private const val MOST_SETS = 50
private const val MOST_GRAMS = 1_000_000L
private const val MOST_PERCENT = 2_000L

/** A number of sets that are the same, with the drop or rest-pause sets that go on from each. */
@Composable
internal fun SetsPage(page: Page.Sets, draft: Draft, onBack: () -> Unit) {
    val exercise = draft.exercise(page.routineId, page.planId) ?: return
    val unit = draft.opened.unit
    // Only these sets are read again, so two groups that become the same while typing don't melt together.
    val block = exercise.sets.drop(page.place).take(page.size).blocks().singleOrNull() ?: return
    var repsKinds by rememberSaveable(block.sets.size) { mutableStateOf(ArrayList(block.sets.map(Reps::of))) }
    var loadKinds by rememberSaveable(block.sets.size) { mutableStateOf(ArrayList(block.sets.map(Load::of))) }

    fun save(count: Int, sets: List<PlannedSet>) {
        val new = SetBlock(count, sets, page.place).all
        draft.change(page.routineId, exercise.copy(sets = exercise.sets.take(page.place) + new + exercise.sets.drop(page.place + page.size)))
        draft.page = page.copy(size = new.size)
    }

    fun save(part: Int, set: PlannedSet) = save(block.count, block.sets.mapIndexed { i, old -> if (i == part) set else old })

    val counts = PlanNumber("count", "Sets", block.count.toBigDecimal(), digits = 2) { typed -> save((typed?.toInt() ?: 1).coerceIn(1, MOST_SETS), block.sets) }
    val numbers = block.sets.mapIndexed { i, set -> numbersOf("$i", set, exercise, repsKinds[i], loadKinds[i], unit) { save(i, it) } }
    val form = rememberNumberForm(listOf(counts) + numbers.flatten())
    LabScreen(
        title = exercise.exercise.name,
        onBack = {
            form.commit()
            onBack()
        },
        bottom = {
            if (form.isTyping) {
                with(form) { Pad() }
            } else {
                LabButton("Done", onClick = onBack)
            }
        },
    ) {
        Text(block.copy(sets = block.sets.map(PlannedSet::tidy)).text(unit), style = MaterialTheme.typography.titleMedium)
        block.sets.forEachIndexed { i, set ->
            LabCard(title = if (i == 0) "Each set" else "Then a ${set.type.label.lowercase()}") {
                if (i == 0) {
                    LabChoice(listOf(SetType.WORKING, SetType.WARM_UP), set.type, { if (it == SetType.WORKING) "Working sets" else "Warm-up" }, { type ->
                        form.select(null)
                        save(0, set.copy(type = type))
                    })
                    form.Fields("count")
                }
                if (exercise.exercise.countsReps) {
                    LabHint("Reps")
                    LabChips(Reps.entries, setOf(repsKinds[i]), { it.label }, { kind ->
                        form.select(null)
                        repsKinds = ArrayList(repsKinds).apply { set(i, kind) }
                        save(i, kind.apply(set))
                    })
                }
                val ids = numbers[i].map { it.id }
                val (load, others) = ids.partition { it.endsWith("weight") || it.endsWith("percent") }
                for (row in others.filter { !it.endsWith("rir") }.chunked(2)) form.Fields(*row.toTypedArray())
                // A percentage of a max means nothing for cardio.
                val loads = if (!exercise.isCardio) Load.entries else if (SetField.WEIGHT in cardioFields(exercise.exerciseId, exercise.exercise) || loadKinds[i] != Load.OPEN) listOf(Load.OPEN, Load.WEIGHT) else null
                if (loads != null) LabHint("Weight")
                if (loads != null) LabChoice(loads, loadKinds[i], { it.label }, { kind ->
                    form.select(null)
                    loadKinds = ArrayList(loadKinds).apply { set(i, kind) }
                    save(i, kind.apply(set))
                })
                for (id in load) form.Fields(id)
                others.filter { it.endsWith("rir") }.forEach { form.Fields(it) }
                if (i > 0) LabSecondaryButton("Take this out", onClick = {
                    form.select(null)
                    save(block.count, block.sets.filterIndexed { other, _ -> other != i })
                })
            }
        }
        if (exercise.exercise.countsReps) {
            for (type in listOf(SetType.DROP, SetType.REST_PAUSE)) {
                LabSecondaryButton("Follow with a ${type.label.lowercase()}", onClick = {
                    form.select(null)
                    save(block.count, block.sets + PlannedSet(type))
                })
            }
        }
        LabSecondaryButton("Remove these sets", onClick = {
            val rest = exercise.copy(sets = exercise.sets.take(page.place) + exercise.sets.drop(page.place + page.size))
            draft.routine(page.routineId)?.let { routine ->
                draft.takeOut("those sets", draft.program.with(routine.copy(exercises = routine.exercises.map { if (it.id == rest.id) rest else it })))
            }
            onBack()
        })
    }
}

/** The numbers one set can have. The ids start with [part], which set of the group it is. */
private fun numbersOf(part: String, set: PlannedSet, planned: PlannedExercise, reps: Reps, load: Load, unit: WeightUnit, save: (PlannedSet) -> Unit): List<PlanNumber> = buildList {
    val exercise = planned.exercise
    fun whole(id: String, label: String, value: Long?, unit: String? = null, digits: Int = 3, step: Long = 1, change: (Long?) -> PlannedSet) =
        add(PlanNumber("$part-$id", label, value?.toBigDecimal(), unit, digits = digits, step = step.toBigDecimal()) { save(change(it?.toLong())) })

    if (exercise.countsReps) {
        when (reps) {
            Reps.RANGE -> {
                whole("min", "From", set.repsMin) { set.copy(repsMin = it) }
                whole("max", "To", set.repsMax) { set.copy(repsMax = it) }
            }
            Reps.EXACT -> whole("exact", "Reps", set.repsMin) { set.copy(repsMin = it, repsMax = it) }
            Reps.AT_LEAST -> whole("least", "At least", set.repsMin) { set.copy(repsMin = it) }
            Reps.OPEN -> Unit
        }
    }
    if (planned.isCardio) {
        addAll(cardioNumbers(part, set, planned, unit, save))
    } else if (exercise.tracking == Tracking.DISTANCE_TIME) {
        add(PlanNumber("$part-distance", "Distance", set.distanceCm?.let { BigDecimal.valueOf(it, 2) }, "m", decimals = 2, digits = 5, step = BigDecimal(5)) { save(set.copy(distanceCm = it?.scaled(2))) })
    }
    if (!exercise.countsReps && !planned.isCardio) whole("time", "Time", set.seconds, "seconds", digits = 4, step = 5) { set.copy(seconds = it) }
    when (load) {
        Load.OPEN -> Unit
        Load.WEIGHT -> add(
            PlanNumber("$part-weight", "Weight", set.weightG?.let(unit::shownLoad), unit.name.lowercase(), decimals = 2, digits = 4, step = BigDecimal("2.5")) {
                save(set.copy(weightG = it?.let(unit::toGrams)?.coerceAtMost(MOST_GRAMS)))
            },
        )
        Load.PERCENT -> add(
            PlanNumber("$part-percent", "Of your max", set.percentTenths?.let { BigDecimal.valueOf(it, 1) }, "%", decimals = 1, digits = 3, step = BigDecimal("2.5")) {
                save(set.copy(percentTenths = it?.scaled(1)?.takeIf { tenths -> tenths > 0 }?.coerceAtMost(MOST_PERCENT)))
            },
        )
    }
    if (exercise.countsReps) {
        add(PlanNumber("$part-rir", "Reps in reserve (optional)", set.rirTenths?.let { BigDecimal.valueOf(it, 1) }, decimals = 1, digits = 1, step = BigDecimal("0.5")) { save(set.copy(rirTenths = it?.scaled(1))) })
    }
}

/** Minutes, and miles or kilometers, because that is how anyone plans a run. */
private fun cardioNumbers(part: String, set: PlannedSet, planned: PlannedExercise, unit: WeightUnit, save: (PlannedSet) -> Unit): List<PlanNumber> = buildList {
    val (minutes, seconds) = set.seconds?.let { it / 60 to it % 60 } ?: (null to null)
    fun time(minutes: Long?, seconds: Long?) = save(set.copy(seconds = ((minutes ?: 0) * 60 + (seconds ?: 0).coerceAtMost(59)).takeIf { it > 0 }))
    add(PlanNumber("$part-minutes", "Time", minutes?.toBigDecimal(), "min", digits = 3) { time(it?.toLong(), seconds) })
    add(PlanNumber("$part-seconds", "And", seconds?.toBigDecimal(), "sec", digits = 2, step = BigDecimal(5)) { time(minutes, it?.toLong()) })
    if (planned.exercise.tracking == Tracking.DISTANCE_TIME) {
        val long = DistanceUnit.choices(unit).first()
        add(PlanNumber("$part-distance", "Distance", set.distanceCm?.let(long::shown), long.label, decimals = 2, digits = 3, step = BigDecimal("0.5")) { save(set.copy(distanceCm = it?.let(long::toCm))) })
    }
    val fields = cardioFields(planned.exerciseId, planned.exercise)
    if (SetField.LEVEL in fields) add(PlanNumber("$part-level", "Level", set.levelTenths?.let { BigDecimal.valueOf(it, 1) }, decimals = 1, digits = 3) { save(set.copy(levelTenths = it?.scaled(1))) })
    if (SetField.INCLINE in fields) add(PlanNumber("$part-incline", "Incline", set.inclineTenths?.let { BigDecimal.valueOf(it, 1) }, "%", decimals = 1, digits = 2, step = BigDecimal("0.5")) { save(set.copy(inclineTenths = it?.scaled(1))) })
}

private fun BigDecimal.scaled(decimals: Int) = movePointRight(decimals).setScale(0, RoundingMode.HALF_UP).toLong()
