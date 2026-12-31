package com.thelab.claude

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.thelab.claude.Connection.Phase
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabSwitchRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Sets up, shows and ends the private copy of the data that Claude reads. */
@Composable
fun ClaudeConnectionScreen(onOpenSuggestions: () -> Unit, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext
    ClaudeConnectionScreen(viewModel { ClaudeConnectionModel(ClaudeSync.of(app)) }, onOpenSuggestions, onBack)
}

@Composable
internal fun ClaudeConnectionScreen(model: ClaudeConnectionModel, onOpenSuggestions: () -> Unit, onBack: () -> Unit) {
    val connection by model.connection.collectAsStateWithLifecycle()
    LabScreen(title = "Claude connection", onBack = onBack) {
        val now = connection
        when (now?.phase) {
            null -> {
                LabHint(
                    "Claude can answer from your real numbers. The Lab keeps a private copy of what you choose in your own " +
                        "Cloudflare account, and Claude reads that copy. The original stays on this phone.",
                )
                LabHint(
                    "This is optional, and everything you log works without it. Setting up a copy is technical, and each person needs " +
                        "their own: never use someone else's setup line, or your data ends up in their account.",
                )
                SectionsCard(model.newSections, null) { model.newSections = it }
                SetupCard(model, knownAddress = null)
            }
            Phase.CONNECTED -> {
                StatusCard(model, now)
                SectionsCard(now.sections, now.confirmed, model::setSections)
                LabCard(title = "Claude's suggestions", icon = LabIcons.checklist, onClick = onOpenSuggestions) {
                    LabHint("Claude can suggest food or water to log, meals for the days ahead, new targets, a habit or a change to your program. Nothing changes until you approve it.")
                    LabHint("It can also add a recipe: give it a link, a photo of a cookbook page or a pasted list.")
                }
                SignInCard(model, now)
                DisconnectCard(model)
            }
            Phase.CUT_OFF -> {
                LabCard(title = "This phone was cut off", icon = LabIcons.warning) {
                    LabHint(
                        "Your private copy no longer accepts this phone, because its setup code was changed or removed. Everything " +
                            "you logged is still here. Enter the new setup code to connect again.",
                    )
                }
                SetupCard(model, knownAddress = now.address)
                DisconnectCard(model)
            }
            Phase.DISCONNECTING -> DisconnectingCard(model, now)
        }
    }
}

@Composable
private fun SectionsCard(sections: Sections, confirmed: Sections?, onChange: (Sections) -> Unit) {
    LabCard(title = "What Claude can read", icon = LabIcons.show) {
        LabSwitchRow("Food", sections.nutrition, { onChange(sections.copy(nutrition = it)) }, description = "Meals, macros, calories burned, water, planned meals, and your own foods and recipes")
        LabSwitchRow("Weight", sections.weight, { onChange(sections.copy(weight = it)) }, description = "Weigh-ins and the trend")
        LabSwitchRow("Goals", sections.goals, { onChange(sections.copy(goals = it)) }, description = "Bulk or cut phases and daily targets")
        LabSwitchRow(
            "Habits", sections.habits, { onChange(sections.copy(habits = it)) },
            description = "Check-offs, amounts, schedules and strength, also of habits that tick themselves",
        )
        LabSwitchRow(
            "Workouts", sections.workouts, { onChange(sections.copy(workouts = it)) },
            description = "Workouts, programs, strength and set goals, lighter weeks, when things are on hold, your exercises and gyms",
        )
        val leaving = confirmed != null &&
            (confirmed.nutrition && !sections.nutrition || confirmed.weight && !sections.weight || confirmed.goals && !sections.goals ||
                confirmed.habits && !sections.habits || confirmed.workouts && !sections.workouts)
        LabHint(
            if (leaving) "What you switched off is still in the copy. It's deleted as soon as your private copy can be reached."
            else "Switching one off deletes it from the copy, never from this phone. Names and times of meals are included, notes and photos never are.",
        )
    }
}

@Composable
private fun SetupCard(model: ClaudeConnectionModel, knownAddress: String?) {
    LabCard(title = if (knownAddress == null) "Connect" else "Connect again", icon = LabIcons.link) {
        LabHint(
            if (knownAddress == null) "Paste the setup line for your private copy under Address. It fills in both fields."
            else "Ask Claude, in your project for this app, for a new setup line. Paste it here.",
        )
        val ready = !model.busy && model.setupCode.isNotBlank() && (knownAddress != null || model.address.isNotBlank())
        val focus = LocalFocusManager.current
        val connect = {
            focus.clearFocus() // Closes the keyboard, which would cover the answer.
            model.connect(knownAddress)
        }
        val plain = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri)
        if (knownAddress == null) {
            OutlinedTextField(
                value = model.address,
                onValueChange = model::typeAddress,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Address") },
                singleLine = true,
                keyboardOptions = plain.copy(imeAction = ImeAction.Next),
            )
        }
        OutlinedTextField(
            value = model.setupCode,
            onValueChange = model::typeSetupCode,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Setup code") },
            singleLine = true,
            keyboardOptions = plain.copy(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (ready) connect() }),
        )
        Message(model.message)
        LabButton(
            if (model.busy) "Connecting…" else "Connect",
            onClick = connect,
            modifier = Modifier.padding(top = 8.dp),
            enabled = ready,
        )
    }
}

@Composable
private fun StatusCard(model: ClaudeConnectionModel, connection: Connection) {
    val rev by model.latestRev.collectAsStateWithLifecycle()
    LabCard(title = "Your private copy", icon = LabIcons.backup) {
        val copiedAt = connection.copiedAt?.let { "Last copied: ${dateAndTime(it)}." }
        val behind = rev != null && rev != connection.syncedRev
        Text(
            when {
                model.busy -> "Copying…"
                connection.problem != null -> explain(connection.problem)
                copiedAt == null -> "The first copy hasn't finished yet."
                connection.running != null -> "The copy isn't complete yet. It carries on by itself."
                behind || connection.sections != connection.confirmed -> "Your latest changes will be copied in a moment."
                else -> "Up to date."
            },
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (copiedAt != null) LabHint(copiedAt)
        LabHint("This happens by itself after you log something, and every few hours.")
        LabSecondaryButton("Copy now", onClick = model::copyNow, modifier = Modifier.padding(top = 8.dp), enabled = !model.busy, icon = LabIcons.automatic)
    }
}

private fun explain(problem: Problem) = when (problem) {
    Problem.UNREACHABLE -> "Your private copy couldn't be reached. Nothing is lost, and the app keeps trying."
    Problem.RELAY_FAILED -> "Your private copy had a problem, or used up its free limit for today. Nothing is lost, and the app keeps trying."
    Problem.REFUSED -> "Your private copy and this version of the app don't fit together. Nothing is lost, but one of them needs an update."
    Problem.KEY_LOST -> "This phone lost its key, so it can't delete the copy itself. Delete it in your Cloudflare account."
    Problem.PHONE_FAILED -> "Something went wrong on this phone. Nothing is lost, and the app keeps trying."
}

@Composable
private fun SignInCard(model: ClaudeConnectionModel, connection: Connection) {
    val connector = "${connection.address}/mcp"
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    LabCard(title = "Sign Claude in", icon = LabIcons.link) {
        LabHint("You do this once, on claude.ai on the web or in Claude on a computer. Add a custom connector with this address:")
        Text(connector, fontFamily = FontFamily.Monospace)
        LabSecondaryButton("Copy the address", onClick = {
            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Connector address", connector))) }
        }, icon = LabIcons.copy)
        LabHint("Then press Connect there. It asks for a code from this screen.")
        val code = model.signInCode
        if (code != null) {
            Text(code.code, style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Monospace)
            LabHint("Works once, until ${time(code.expiresAt)}. Type it only on the page you opened yourself: anyone with this code can read your copy.")
        }
        Message(model.signInMessage)
        LabSecondaryButton(
            if (code == null) "Get a sign-in code" else "Get a new code",
            onClick = model::getSignInCode,
            enabled = !model.gettingCode,
        )
    }
}

@Composable
private fun DisconnectCard(model: ClaudeConnectionModel) {
    var asking by remember { mutableStateOf(false) }
    LabCard(title = "Disconnect", icon = LabIcons.unlink) {
        LabHint("Deletes the copy and ends Claude's access. Everything you logged stays on this phone.")
        LabSecondaryButton("Disconnect and delete the copy", onClick = { asking = true })
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Delete the copy?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Claude can't read your data after this. Nothing on this phone is deleted.")
                    Text("Cloudflare can still restore the copy for 7 days, but only from your own Cloudflare account. What is already in a Claude chat stays there until you delete that chat.")
                    Text("To connect again, you'll need a new setup code.")
                }
            },
            confirmButton = { TextButton(onClick = { asking = false; model.disconnect() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DisconnectingCard(model: ClaudeConnectionModel, connection: Connection) {
    var asking by remember { mutableStateOf(false) }
    LabCard(title = "Not disconnected yet", icon = LabIcons.warning) {
        val problem = connection.problem
        Text(
            when (problem) {
                null -> "Deleting the copy…"
                Problem.KEY_LOST -> explain(problem)
                else -> "The copy is not deleted yet, because it couldn't be reached. Nothing new is sent, and the app keeps trying until it's gone."
            },
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (problem != Problem.KEY_LOST) {
            LabSecondaryButton("Try again now", onClick = model::copyNow, modifier = Modifier.padding(top = 8.dp), enabled = !model.busy)
        }
        if (problem != null) LabSecondaryButton("I deleted it in Cloudflare", onClick = { asking = true })
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Is the copy really gone?") },
            text = { Text("Only continue if you deleted the Worker and its database in your Cloudflare account. The app stops trying, so anything still there would stay, and Claude could still read it.") },
            confirmButton = { TextButton(onClick = { asking = false; model.forget() }) { Text("It's gone") } },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Message(text: String?) {
    if (text != null) Text(text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

private fun dateAndTime(instant: String) = local(instant).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))

private fun time(instant: String) = local(instant).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

private fun local(instant: String) = OffsetDateTime.parse(instant).atZoneSameInstant(ZoneId.systemDefault())

internal class ClaudeConnectionModel(private val sync: ClaudeSync) : ViewModel() {
    val connection = sync.connection

    /** `null` until it is known, or when the saved data can't be read, which the backup card explains. */
    val latestRev = sync.latestRev().catch { }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    var newSections by mutableStateOf(Sections(nutrition = true, weight = true, goals = true, habits = true, workouts = true))
    var address by mutableStateOf("")
        private set
    var setupCode by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var signInCode by mutableStateOf<SignInCode?>(null)
        private set
    var signInMessage by mutableStateOf<String?>(null)
        private set
    var gettingCode by mutableStateOf(false)
        private set
    private var hidingCode: Job? = null

    /** A setup line, `address#code`, fills in both. */
    fun typeAddress(text: String) {
        address = text.substringBefore('#')
        if ('#' in text) setupCode = text.substringAfter('#').trim()
    }

    /** A code has no `#`, so what comes before one is the address of a setup line. The phone may know it already. */
    fun typeSetupCode(text: String) {
        if ('#' in text) typeAddress(text) else setupCode = text
    }

    /** @param knownAddress the address to connect to again. Leave it out to use what was typed. */
    fun connect(knownAddress: String?) {
        if (busy) return
        val relay = knownAddress ?: relayAddress(address)
        if (relay == null) {
            message = "That address doesn't look right. It should look like the-lab-relay.example.workers.dev."
            return
        }
        busy = true
        message = null
        viewModelScope.launch {
            try {
                message = connectProblem { sync.finishEvenIfClosed { connect(relay, setupCode) { connection.value?.sections ?: newSections } } }
                if (message == null) {
                    setupCode = ""
                    sync.finishEvenIfClosed { run() }
                }
            } finally {
                busy = false
            }
        }
    }

    private suspend fun connectProblem(connect: suspend () -> Unit): String? = try {
        connect()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: RelayRefused) {
        when {
            e.code == "wrong_setup_code" -> "That setup code isn't right. Check it and try again."
            e.code == "setup_code_used" -> "That setup code was already used. Ask Claude, in your project for this app, for a new setup line."
            e.status >= 500 -> explain(Problem.RELAY_FAILED)
            else -> explain(Problem.REFUSED)
        }
    } catch (_: IOException) {
        "That address couldn't be reached. Check it and your internet connection, then try again."
    } catch (_: Exception) {
        "Something went wrong on this phone. Try again."
    }

    fun setSections(sections: Sections) {
        sync.setSections(sections)
        copyNow()
    }

    fun disconnect() {
        signInCode = null
        sync.disconnect()
        copyNow()
    }

    fun forget() = sync.forget()

    /** Also finishes a disconnect. */
    fun copyNow() {
        busy = true
        viewModelScope.launch {
            try {
                sync.finishEvenIfClosed { run() }
            } finally {
                busy = false
            }
        }
    }

    fun getSignInCode() {
        gettingCode = true
        signInMessage = null
        viewModelScope.launch {
            try {
                val code = sync.finishEvenIfClosed { newSignInCode() }
                signInCode = code
                hidingCode?.cancel()
                hidingCode = launch {
                    delay(Duration.between(Instant.now(), Instant.parse(code.expiresAt)).toMillis().coerceAtLeast(0))
                    signInCode = null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                signInMessage = "There's no code right now, because your private copy couldn't be reached. Try again in a moment."
            } finally {
                gettingCode = false
            }
        }
    }
}
