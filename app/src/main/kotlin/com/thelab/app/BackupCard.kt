package com.thelab.app

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.thelab.core.data.BadBackup
import com.thelab.core.data.Backup
import com.thelab.core.data.BackupStatus
import com.thelab.core.data.LabStore
import com.thelab.core.data.RestorePlan
import com.thelab.core.data.openBackup
import com.thelab.core.data.planRestore
import com.thelab.core.data.restoreBackup
import com.thelab.core.data.saveBackup
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabSwitchRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.FileNotFoundException
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Saves a backup wherever the owner chooses, and brings one back. Android's own file screens do the choosing. */
@Composable
fun BackupCard() {
    val app = LocalContext.current.applicationContext
    val model = viewModel { BackupModel(LabStore.of(app), app.contentResolver) }
    val save = rememberLauncherForActivityResult(CreateDocument("application/gzip")) { it?.let(model::save) }
    val open = rememberLauncherForActivityResult(OpenDocument()) { it?.let(model::open) }
    val status by model.status.collectAsStateWithLifecycle()

    LabCard(title = "Backup") {
        LabHint(status ?: "")
        LabHint("A backup file holds everything you've logged. Anyone who opens it can read it, so keep it somewhere private.")
        LabSecondaryButton(
            "Save a backup",
            onClick = { save.launch("the-lab-backup-${LocalDate.now()}.gz") },
            modifier = Modifier.padding(top = 8.dp),
            enabled = !model.busy,
        )
        // Any type of file, because some places forget what type a backup is.
        LabSecondaryButton("Restore a backup", onClick = { open.launch(arrayOf("*/*")) }, enabled = !model.busy)
        model.message?.let { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    }

    model.opened?.let { (backup, plan) ->
        AlertDialog(
            onDismissRequest = model::cancelRestore,
            title = { Text("Restore this backup?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("It was saved on ${date(backup.savedAt)} and has ${count(backup.size)}.")
                    Text("Entries you added since then stay. Where the phone and the backup have the same entry, the newer version is kept.")
                    if (plan.deletedSince > 0) {
                        LabSwitchRow(
                            label = "Bring back deleted entries",
                            checked = model.bringBackDeleted,
                            onChange = { model.bringBackDeleted = it },
                            description = "You deleted ${count(plan.deletedSince)} after this backup.",
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = model::restore) { Text("Restore") } },
            dismissButton = { TextButton(onClick = model::cancelRestore) { Text("Cancel") } },
        )
    }
}

private fun describe(status: BackupStatus): String {
    val at = status.at
    return when {
        at == null && status.changedSince == 0 -> "Nothing to back up yet."
        at == null -> "Not backed up yet."
        status.changedSince == 0 -> "Last backup: ${date(at)}. Nothing has changed since."
        else -> "Last backup: ${date(at)}. You've made changes since."
    }
}

private fun date(at: OffsetDateTime) = at.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))

private fun count(records: Int) = if (records == 1) "1 record" else "%,d records".format(records)

private class BackupModel(private val store: LabStore, private val files: ContentResolver) : ViewModel() {
    val status = store.watch { backupStatus() }.map(::describe)
        // Without this, damaged data would close the app on the one screen that can help.
        .retryWhen { _, _ ->
            emit("Your saved data can't be read right now. Nothing was deleted, and the app won't delete it.")
            delay(5000)
            true
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    /** A checked backup, waiting for the owner to say yes. */
    var opened by mutableStateOf<Pair<Backup, RestorePlan>?>(null)
        private set
    var bringBackDeleted by mutableStateOf(false)

    fun save(file: Uri) {
        var started = false
        run({
            if (started) "The backup didn't save, and the file you chose can't be used as one. Try again, or choose another place."
            else "The backup didn't save. Nothing was written to the file you chose."
        }) {
            store.saveBackup(
                at = OffsetDateTime.now(),
                // "wt" replaces the whole file. Without the t, a longer old file would keep its end.
                write = {
                    val output = files.openOutputStream(file, "wt") ?: throw FileNotFoundException()
                    started = true
                    output
                },
                read = { files.openInputStream(file) ?: throw FileNotFoundException() },
            )
            "Backup saved and checked."
        }
    }

    fun open(file: Uri) {
        var read = false
        run({
            if (read) "That backup is fine, but the data on this phone can't be read right now. Nothing was changed."
            else "That file couldn't be opened. Nothing was changed."
        }) {
            val backup = openBackup { files.openInputStream(file) ?: throw FileNotFoundException() }
            read = true
            bringBackDeleted = false
            opened = backup to store.planRestore(backup)
            null
        }
    }

    fun restore() {
        val (backup, plan) = opened ?: return
        val withDeleted = bringBackDeleted
        opened = null
        run({ "The backup couldn't be restored. Nothing was changed." }) {
            store.restoreBackup(backup, withDeleted)
            val added = plan.added + if (withDeleted) plan.deletedSince else 0
            if (added + plan.updated == 0) "There was nothing to restore from that backup."
            else "Restored. ${count(added)} added and ${plan.updated} updated."
        }
    }

    fun cancelRestore() {
        opened = null
    }

    private fun run(failed: () -> String, block: suspend () -> String?) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            message = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: BadBackup) {
                when (e.reason) {
                    BadBackup.Reason.NOT_A_BACKUP -> "That file isn't a backup from The Lab. Nothing was changed."
                    BadBackup.Reason.DAMAGED -> "That backup is damaged or incomplete, so it can't be used. Nothing was changed."
                    BadBackup.Reason.NEWER_APP -> "That backup is from a newer version of The Lab. Update the app, then try again."
                }
            } catch (_: Exception) {
                failed()
            } finally {
                busy = false
            }
        }
    }
}
