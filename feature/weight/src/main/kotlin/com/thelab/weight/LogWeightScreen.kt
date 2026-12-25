package com.thelab.weight

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.thelab.core.data.LabStore
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.Reader
import com.thelab.core.data.Record
import com.thelab.core.data.WEIGHT_TREND_DAY
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeighIn
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.preferences
import com.thelab.core.data.shown
import com.thelab.core.data.toGrams
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabNumberField
import com.thelab.core.ui.LabNumberPad
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberNumberEntry
import com.thelab.core.ui.rememberSaved
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import com.thelab.core.ui.textWithin
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.launch

private data class Before(
    val preferences: Preferences,
    val unitChosen: Boolean,
    /** The weigh-in being corrected. It can appear while the screen is open, when the other tab logs the same day. */
    val editing: Record<WeighIn>?,
    /** The last one up to this day, to start the number from. */
    val last: WeighIn?,
    /** Roughly what to expect, to notice a slip of the finger. */
    val expectedG: Long?,
)

/** Keeps a deleted weigh-in, so that Undo is still there after the screen turns or Android closes the app. */
private val DeletedSaver = listSaver<Record<WeighIn>?, String>(
    save = { deleted -> deleted?.run { listOf(id, "$rev", "${data.day}", "${data.at}", "${data.weightG}") }.orEmpty() },
    restore = { (id, rev, day, at, grams) ->
        Record(id, rev.toLong(), WeighIn(LocalDate.parse(day), OffsetDateTime.parse(at), grams.toLong()))
    },
)

private fun Reader.before(day: LocalDate, id: String?): Before {
    val last = latest(WEIGH_IN, day)?.data
    return Before(
        preferences = preferences(),
        unitChosen = get(PREFERENCES) != null,
        editing = if (id != null) get(WEIGH_IN, id) else between(WEIGH_IN, day, day).firstOrNull(),
        last = last,
        expectedG = latest(WEIGHT_TREND_DAY, day)?.data?.weightG ?: last?.weightG,
    )
}

@Composable
internal fun LogWeightScreen(key: LogWeight, onDone: () -> Unit) {
    val day = LocalDate.parse(key.day)
    val today = rememberToday()
    val saved = rememberSaved(key) { before(day, key.id) }
    var deleted by rememberSaveable(stateSaver = DeletedSaver) { mutableStateOf(null) }
    val before = saved.value
    when {
        before == null -> LabScreen("Weight", onBack = onDone) { if (saved.unreadable) LabUnreadable() }
        (key.id != null || deleted != null) && before.editing == null -> DeletedScreen(deleted, before.preferences.weightUnit, onDone)
        else -> EntryScreen(key, day, today, before, onDelete = { deleted = it }, onDone)
    }
}

@Composable
private fun EntryScreen(key: LogWeight, day: LocalDate, today: LocalDate, latest: Before, onDelete: (Record<WeighIn>) -> Unit, onDone: () -> Unit) {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    // Held still while saving, so that the screen doesn't change its title just before it closes.
    var savingWith by remember { mutableStateOf<Before?>(null) }
    val saving = savingWith != null
    val before = savingWith ?: latest
    val editing = before.editing
    var unit by rememberSaveable { mutableStateOf(before.preferences.weightUnit) }
    val entry = rememberNumberEntry((editing?.data ?: before.last)?.let { unit.shown(it.weightG) }, maxDecimals = 1, maxDigits = 3, key = key)
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    // The unusual number the owner was asked about. Saving the same one again means yes.
    var askedAbout by rememberSaveable { mutableStateOf<String?>(null) }

    fun save(grams: Long) {
        savingWith = before
        scope.launch {
            try {
                store.edit {
                    // The first weigh-in settles the unit it was typed in.
                    if (get(PREFERENCES) == null) set(PREFERENCES, preferences().copy(weightUnit = unit))
                    if (editing == null) add(WEIGH_IN, WeighIn(day, momentOn(day), grams))
                    else change(WEIGH_IN, editing.id, editing.data.copy(weightG = grams))
                }
                onDone()
            } catch (_: Exception) {
                message = "That didn't save. Nothing was changed. Try again."
                savingWith = null
            }
        }
    }

    fun onSave() {
        val typed = entry.value
        if (saving) return
        if (typed == null || typed.signum() == 0) {
            message = "Type your weight first."
            return
        }
        // The same number again must not move the saved weight by a rounding.
        val grams = editing?.data?.weightG?.takeIf { unit.shown(it).compareTo(typed) == 0 } ?: unit.toGrams(typed)
        val off = before.expectedG?.let { grams - it }
        if (off != null && abs(off) * 20 > before.expectedG && grams != editing?.data?.weightG && askedAbout != entry.text) {
            askedAbout = entry.text
            message = "That's ${unit.text(abs(off))} ${if (off > 0) "above" else "below"} your trend. If it's right, tap Save again."
            return
        }
        save(grams)
    }

    LabScreen(
        title = if (editing == null) "Log weight" else "Change weight",
        onBack = onDone,
        bottom = { LabNumberPad(entry, action = "Save", onAction = { onSave() }, step = BigDecimal("0.1")) },
    ) {
        LabNumberField(day.text(today), entry, selected = true, onSelect = {}, Modifier.fillMaxWidth(), unit = unit.name.lowercase())
        message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        if (editing == null && before.last != null) LabHint("Last weigh-in: ${unit.text(before.last.weightG)}, ${before.last.day.textWithin(today)}")
        if (!before.unitChosen) {
            LabChoice(WeightUnit.entries, unit, { it.name.lowercase() }, { unit = it })
            LabHint("You can change this later in Settings.")
        }
        if (editing != null) {
            LabHint("Saved now: ${unit.text(editing.data.weightG)}")
            LabSecondaryButton("Delete this weigh-in", enabled = !saving, onClick = {
                savingWith = before
                scope.launch {
                    try {
                        onDelete(editing)
                        store.edit { delete(WEIGH_IN, editing.id) }
                    } catch (_: Exception) {
                        message = "That didn't delete. Nothing was changed. Try again."
                        savingWith = null
                    }
                }
            })
        }
    }
}

@Composable
private fun DeletedScreen(deleted: Record<WeighIn>?, unit: WeightUnit, onDone: () -> Unit) {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    LabScreen("Weigh-in deleted", onBack = onDone, bottom = { LabButton("Done", onDone) }) {
        if (deleted != null) {
            LabHint("${unit.text(deleted.data.weightG)} is no longer in your trend.")
            LabSecondaryButton("Undo", onClick = {
                scope.launch {
                    try {
                        store.edit { undoDelete(WEIGH_IN, deleted) }
                        onDone()
                    } catch (_: Exception) {
                        failed = true
                    }
                }
            })
            if (failed) Text("That didn't come back. Try again.", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

/** Now, or noon for a day filled in later, when nobody knows the time. */
private fun momentOn(day: LocalDate): OffsetDateTime {
    val now = OffsetDateTime.now()
    return if (now.toLocalDate() == day) now else day.atTime(12, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime()
}
