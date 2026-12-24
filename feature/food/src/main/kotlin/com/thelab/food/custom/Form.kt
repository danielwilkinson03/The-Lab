package com.thelab.food.custom

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.thelab.core.LocalUnsavedWork
import com.thelab.core.data.EntryKind
import com.thelab.core.data.LabStore
import com.thelab.core.data.Record
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.NumberEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import java.util.UUID

/** What a form can do with its record. Outlives turning the phone or looking at another tab, and so does its Undo. */
@Stable
internal class Editor<T : Any>(private val store: LabStore, private val kind: EntryKind<T>, private val id: String?) : ViewModel() {
    var problem by mutableStateOf<String?>(null)
        private set
    var deleted by mutableStateOf<Record<T>?>(null)
        private set

    /** Set when the form is finished. Nothing can be saved after that, so a double tap can't add a food twice. */
    var savedId by mutableStateOf<String?>(null)
        private set
    private var busy = false

    fun save(data: T) = run("That didn't save. Check for a number that is far too large.") {
        savedId = store.edit { if (id == null) add(kind, data) else id.also { change(kind, it, data) } }
    }

    fun delete() = run("That couldn't be deleted.") {
        deleted = store.edit { get(kind, id!!).also { delete(kind, id) } }
    }

    fun undoDelete() = run("That couldn't be brought back.") {
        store.edit { undoDelete(kind, deleted!!) }
        savedId = id
    }

    private fun run(failed: String, block: suspend () -> Unit) {
        if (busy || savedId != null) return
        busy = true
        problem = null
        // Starts at once, so that a tap is saved even if the screen closes right after it.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                problem = failed
            } finally {
                busy = false
            }
        }
    }
}

/** Loads the record to edit, or none when [id] is null, and shows [form] for it. */
@Composable
internal fun <T : Any> EditRecord(
    kind: EntryKind<T>,
    id: String?,
    noun: String,
    onBack: () -> Unit,
    onSaved: (id: String) -> Unit,
    form: @Composable (saved: T?, editor: Editor<T>) -> Unit,
) {
    val app = LocalContext.current.applicationContext
    val store = remember { LabStore.of(app) }
    // Each opened form gets its own, because a recipe can open a new food on top of itself, more than once.
    val opened = rememberSaveable { UUID.randomUUID().toString() }
    val editor = viewModel(key = opened) { Editor(store, kind, id) }
    val finished by rememberUpdatedState(onSaved)
    LaunchedEffect(editor.savedId) { editor.savedId?.let { finished(it) } }
    // Read once, not watched: a form that is being filled in must not change by itself.
    val saved by produceState<Result<Record<T>?>?>(if (id == null) Result.success(null) else null) {
        if (id != null) value = runCatching { store.read { get(kind, id) } }
    }
    val loaded = saved
    val deleted = editor.deleted
    when {
        deleted != null -> LabScreen(title = "Deleted", onBack = onBack) {
            Text("This $noun is gone from your list. Everything you already logged with it stays as it was.")
            LabSecondaryButton("Undo", editor::undoDelete)
            editor.problem?.let { Text(it) }
        }
        loaded == null -> LabScreen(title = "", onBack = onBack) {}
        loaded.isFailure -> LabScreen(title = "Can't open this", onBack = onBack) {
            Text("Your saved data can't be read right now. Nothing was deleted.")
        }
        id != null && loaded.getOrNull() == null -> LabScreen(title = "Deleted", onBack = onBack) {
            Text("This $noun was deleted.")
        }
        else -> form(loaded.getOrNull()?.data, editor)
    }
}

/**
 * Asks before throwing away what was typed. [typed] is everything on the form.
 * @return what the form's own back arrow should do.
 */
@Composable
internal fun confirmLeaving(typed: List<String>, onLeave: () -> Unit): () -> Unit {
    val atStart = rememberSaveable { ArrayList(typed) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val changed = typed != atStart
    BackHandler(enabled = changed) { asking = true }
    val unsaved = LocalUnsavedWork.current
    DisposableEffect(changed) {
        val ask = { asking = true }
        if (changed) unsaved.add(ask)
        onDispose { unsaved.remove(ask) }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Leave without saving?") },
            text = { Text("What you typed here will be lost.") },
            confirmButton = { TextButton(onClick = { asking = false }) { Text("Keep editing") } },
            dismissButton = {
                TextButton(
                    onClick = {
                        asking = false
                        onLeave()
                    },
                ) { Text("Leave") }
            },
        )
    }
    return { if (changed) asking = true else onLeave() }
}

internal class FormNumber(val label: String, val unit: String?, val entry: NumberEntry)

/** Which of a form's numbers the pad types into. None while the phone's keyboard is open for a name. */
@Stable
internal class FormNumbers(val all: List<FormNumber>, selected: Int?, private val onSelect: (Int?) -> Unit) {
    val selected = selected?.takeIf { it in all.indices }

    fun select(index: Int?) = onSelect(index)

    fun isSelected(number: FormNumber) = selected != null && all[selected] === number
}

@Composable
internal fun rememberFormNumbers(vararg numbers: FormNumber): FormNumbers {
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    val focus = LocalFocusManager.current
    return FormNumbers(numbers.toList(), selected) {
        if (it != null) {
            focus.clearFocus()
            numbers[it].entry.select()
        }
        selected = it
    }
}

/** Two numbers next to each other. */
@Composable
internal fun NumberRow(numbers: FormNumbers, first: FormNumber, second: FormNumber?) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (number in listOf(first, second)) {
            if (number == null) {
                Spacer(Modifier.weight(1f))
                continue
            }
            val view = remember { BringIntoViewRequester() }
            val selected = numbers.isSelected(number)
            // "Next" can move to a number that is scrolled off the screen.
            LaunchedEffect(selected) { if (selected) view.bringIntoView() }
            LabNumberField(
                label = number.label,
                entry = number.entry,
                selected = selected,
                onSelect = { numbers.select(numbers.all.indexOf(number)) },
                modifier = Modifier.weight(1f).bringIntoViewRequester(view),
                unit = number.unit,
            )
        }
    }
}

/** For the bottom of the form. "Next" goes through the numbers in order. */
@Composable
internal fun ColumnScope.FormPad(numbers: FormNumbers) {
    val selected = numbers.selected ?: return
    val last = selected == numbers.all.lastIndex
    LabNumberPad(
        entry = numbers.all[selected].entry,
        action = if (last) "Done" else "Next",
        onAction = { numbers.select(if (last) null else selected + 1) },
    )
}

@Composable
internal fun NameField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    numbers: FormNumbers,
    hint: String? = null,
    capitals: KeyboardCapitalization = KeyboardCapitalization.Sentences,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) numbers.select(null) },
        label = { Text(label) },
        supportingText = hint?.let { { LabHint(it) } },
        keyboardOptions = KeyboardOptions(capitalization = capitals, imeAction = ImeAction.Next),
        singleLine = true,
    )
}
