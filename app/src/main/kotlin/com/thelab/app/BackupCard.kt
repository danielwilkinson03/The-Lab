package com.thelab.app

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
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
import com.thelab.core.data.openBackup
import com.thelab.core.data.restoreBackup
import com.thelab.core.data.saveBackup
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabSecondaryButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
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
        LabHint(status?.let(::describe) ?: "")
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

    model.opened?.let { backup ->
        AlertDialog(
            onDismissRequest = model::cancelRestore,
            title = { Text("Restore this backup?") },
            text = {
                Text(
                    "It was saved on ${date(backup.savedAt)} and has ${count(backup.size)}.\n\n" +
                        "Entries you added since then stay. Where the phone and the backup have the same entry, the newer version is kept.",
                )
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
    val status = store.watch { backupStatus() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    /** A checked backup, waiting for the owner to say yes. */
    var opened by mutableStateOf<Backup?>(null)
        private set

    fun save(file: Uri) = run("The backup didn't save. Try again, or choose another place.") {
        store.saveBackup(
            at = OffsetDateTime.now(),
            // "wt" replaces the whole file. Without the t, a longer old file would keep its end.
            write = { files.openOutputStream(file, "wt") ?: throw FileNotFoundException() },
            read = { files.openInputStream(file) ?: throw FileNotFoundException() },
        )
        "Backup saved and checked."
    }

    fun open(file: Uri) = run("That file couldn't be opened. Nothing was changed.") {
        opened = openBackup { files.openInputStream(file) ?: throw FileNotFoundException() }
        null
    }

    fun restore() {
        val backup = opened ?: return
        opened = null
        run("The backup couldn't be restored. Nothing was changed.") {
            val result = store.restoreBackup(backup)
            if (result.added + result.updated == 0) "Everything in that backup is already here."
            else "Restored. ${count(result.added)} added and ${result.updated} updated."
        }
    }

    fun cancelRestore() {
        opened = null
    }

    private fun run(failed: String, block: suspend () -> String?) {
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
                failed
            } finally {
                busy = false
            }
        }
    }
}
