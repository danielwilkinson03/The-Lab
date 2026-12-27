package com.thelab.app

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.thelab.claude.ClaudeSync
import com.thelab.core.data.BadBackup
import com.thelab.core.data.Backup
import com.thelab.core.data.BackupStatus
import com.thelab.core.data.COPIES_KEPT
import com.thelab.core.data.PhoneCopy
import com.thelab.core.data.RestorePlan
import com.thelab.core.data.isReadable
import com.thelab.core.data.openBackup
import com.thelab.core.data.planRestore
import com.thelab.core.data.replaceUnreadable
import com.thelab.core.data.restoreBackup
import com.thelab.core.data.saveBackup
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabSwitchRow
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberNotificationPermission
import com.thelab.core.ui.rememberToday
import com.thelab.core.ui.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Shows the automatic backups, saves one wherever the owner chooses, and brings one back. Android's own file screens do
 * the choosing.
 */
@Composable
fun BackupCard() {
    val app = LocalContext.current.applicationContext
    val model = viewModel { BackupModel(app) }
    val save = rememberLauncherForActivityResult(CreateDocument("application/gzip")) { it?.let(model::save) }
    val open = rememberLauncherForActivityResult(OpenDocument()) { it?.let(model::open) }
    val status by model.status.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val today = rememberToday()

    LabCard(title = "Backup", icon = LabIcons.backup) {
        problem?.let { Text(it.text, color = MaterialTheme.colorScheme.error) }
        when (val now = status) {
            null -> LabHint("")
            is Status.Unreadable -> if (problem != AutoBackup.Problem.UNREADABLE) LabUnreadable()
            is Status.Known -> {
                LabHint(lastBackup(now, today))
                if (now.copies.isNotEmpty()) LabHint("Copies kept: ${now.copies.size}")
                LabHint("The app saves a backup by itself on days when something changed, and keeps the last $COPIES_KEPT days.")
            }
        }
        val warnings = rememberNotificationPermission()
        if (!warnings.allowed) {
            LabHint("Android doesn't let The Lab warn you when a backup fails.")
            TextButton(onClick = warnings.ask) { Text("Allow notifications") }
        }
        LabSecondaryButton("Save one now", onClick = model::saveNow, modifier = Modifier.padding(top = 8.dp), enabled = !model.busy, icon = LabIcons.backup)
        LabSecondaryButton("Restore a backup", onClick = model::choose, enabled = !model.busy, icon = LabIcons.history)
        model.message?.let { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }

        LabHint(
            "These copies are only on this phone. If you lose it or delete the app, they're gone too. So now and then, save one " +
                "to a file somewhere else. Anyone who opens that file can read it, so keep it private.",
            modifier = Modifier.padding(top = 12.dp),
        )
        (status as? Status.Known)?.let { now -> LabHint(now.file.at?.let { "Last saved to a file: ${time(it, today)}." } ?: "Not saved to a file yet.") }
        LabSecondaryButton("Save to a file", onClick = { save.launch("the-lab-backup-${LocalDate.now()}.gz") }, enabled = !model.busy, icon = LabIcons.file)
    }

    if (model.choosing) {
        AlertDialog(
            onDismissRequest = model::cancelRestore,
            title = { Text("Which backup?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    model.copies.forEach { copy ->
                        TextButton(onClick = { model.open(copy) }) { Text(time(copy.at.atZone(ZoneId.systemDefault()).toOffsetDateTime(), today)) }
                    }
                    if (model.copies.isEmpty()) Text("There are no automatic backups on this phone yet.")
                }
            },
            // Any type of file, because some places forget what type a backup is.
            confirmButton = { TextButton(onClick = { model.cancelRestore(); open.launch(arrayOf("*/*")) }) { Text("Choose a file") } },
            dismissButton = { TextButton(onClick = model::cancelRestore) { Text("Cancel") } },
        )
    }

    model.opened?.let { (backup, plan) ->
        AlertDialog(
            onDismissRequest = model::cancelRestore,
            title = { Text(if (plan == null) "Replace the damaged data?" else "Restore this backup?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("It was saved on ${date(backup.savedAt)} and has ${count(backup.size)}.")
                    if (plan == null) {
                        Text("The data on this phone can't be read. The app will start again from this backup, without anything you logged after it.")
                        Text("The damaged data isn't deleted. It stays on the phone, in case more of it can be rescued.")
                    } else {
                        Text("Entries you added since then stay. Where the phone and the backup have the same entry, the newer version is kept.")
                    }
                    if (plan != null && plan.deletedSince > 0) {
                        LabSwitchRow(
                            label = "Bring back deleted entries",
                            checked = model.bringBackDeleted,
                            onChange = { model.bringBackDeleted = it },
                            description = "You deleted ${count(plan.deletedSince)} after this backup.",
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = model::restore) { Text(if (plan == null) "Replace" else "Restore") } },
            dismissButton = { TextButton(onClick = model::cancelRestore) { Text("Cancel") } },
        )
    }
}

/** On the Today screen, only while the automatic backup is failing. */
@Composable
fun BackupProblemCard(onOpen: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val problem by remember(app) { AutoBackup.of(app).problem }.collectAsStateWithLifecycle()
    problem?.let { LabCard(title = "Backup failed", icon = LabIcons.warning, onClick = onOpen) { LabHint(it.text) } }
}

private sealed interface Status {
    /** [phone] is the automatic backup, [file] the one the owner saved. */
    data class Known(val phone: BackupStatus, val file: BackupStatus, val copies: List<PhoneCopy>) : Status
    data object Unreadable : Status
}

private fun lastBackup(status: Status.Known, today: LocalDate): String {
    // The list decides: what isn't there any more doesn't count as a backup.
    val at = status.copies.firstOrNull()?.at?.atZone(ZoneId.systemDefault())?.toOffsetDateTime()
    return when {
        at == null && status.phone.changedSince == 0 && status.phone.at == null -> "Nothing to back up yet."
        at == null -> "Not backed up yet."
        status.phone.changedSince == 0 -> "Last backup: ${time(at, today)}. Nothing has changed since."
        else -> "Last backup: ${time(at, today)}. You've made changes since."
    }
}

/** Such as "Today, 3:10 AM". */
private fun time(at: OffsetDateTime, today: LocalDate) =
    "${at.toLocalDate().text(today)}, ${at.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))}"

private fun date(at: OffsetDateTime) = at.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))

private fun count(records: Int) = if (records == 1) "1 record" else "%,d records".format(records)

private class BackupModel(private val app: Context) : ViewModel() {
    private val backups = AutoBackup.of(app)
    private val store = backups.store
    private val files = app.contentResolver

    val problem = backups.problem

    val status: StateFlow<Status?> = store.watch { backupStatus(automatic = true) to backupStatus() }
        .map<_, Status> { (phone, file) -> Status.Known(phone, file, backups.copies.all()) }
        // Without this, damaged data would close the app on the one screen that can help.
        .retryWhen { _, _ ->
            emit(Status.Unreadable)
            delay(5000)
            true
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    /** Whether the owner is picking a backup, from [copies] or from a file. */
    var choosing by mutableStateOf(false)
        private set
    var copies by mutableStateOf(emptyList<PhoneCopy>())
        private set

    /** A checked backup, waiting for the owner to say yes. Without a plan, it would replace data that can't be read. */
    var opened by mutableStateOf<Pair<Backup, RestorePlan?>?>(null)
        private set
    var bringBackDeleted by mutableStateOf(false)

    fun saveNow() = run({ "The backup didn't save. Your earlier ones are still there." }) {
        if (!backups.saveNow()) throw IOException()
        "Backup saved and checked."
    }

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

    fun choose() = run({ "The backups on this phone couldn't be listed." }) {
        copies = withContext(Dispatchers.IO) { backups.copies.all() }
        choosing = true
        null
    }

    fun open(copy: PhoneCopy) = open(copy::open)

    fun open(file: Uri) = open { files.openInputStream(file) ?: throw FileNotFoundException() }

    private fun open(read: () -> InputStream) {
        choosing = false
        run({ "That backup couldn't be opened. Nothing was changed." }) {
            val backup = openBackup(read)
            bringBackDeleted = false
            opened = backup to if (store.isReadable()) store.planRestore(backup) else null
            null
        }
    }

    fun restore() {
        val (backup, plan) = opened ?: return
        val withDeleted = bringBackDeleted
        opened = null
        run({ "The backup couldn't be restored. Nothing was changed." }) {
            if (plan == null) {
                store.replaceUnreadable(backup)
                ClaudeSync.of(app).startOver()
                return@run "Replaced. ${count(backup.size)} restored."
            }
            store.restoreBackup(backup, withDeleted)
            val added = plan.added + if (withDeleted) plan.deletedSince else 0
            if (added + plan.updated == 0) "There was nothing to restore from that backup."
            else "Restored. ${count(added)} added and ${plan.updated} updated."
        }
    }

    fun cancelRestore() {
        choosing = false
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
