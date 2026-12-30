package com.thelab.core.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.thelab.core.FeaturePart
import com.thelab.core.R
import com.thelab.core.isShown
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One switch for the button on every screen. It belongs to no tab, so Settings lists it by itself. */
val ASK_CLAUDE_PART = FeaturePart("claude.ask", "Ask Claude button", "Shares a page's numbers with Claude, once you've seen the text")

/**
 * Goes in the `actions` of a [LabScreen]. Shows [text] and shares it with an app the owner picks. Nothing leaves the
 * phone before that.
 *
 * @param text the page's numbers in words, made with [askClaudeText] from the same functions as the page itself, so
 * that the two always match. `null` while there is nothing to share, which leaves the button out.
 */
@Composable
fun AskClaudeButton(text: String?) {
    if (text == null || !isShown(ASK_CLAUDE_PART)) return
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        LabHued(LabHue.PINK) { Icon(painterResource(R.drawable.ic_ask_claude), contentDescription = "Ask Claude", tint = LabTheme.hue) }
    }
    if (open) ShareDialog("Ask Claude", "This is everything that gets shared. Tap Share, pick Claude, then type your question there.", text) { open = false }
}

/**
 * Has Claude make something for the app, such as a program. What Claude makes only gets into the app as a suggestion
 * that the owner approves.
 *
 * @param label says what gets made, such as "Build one with Claude".
 * @param text the request, made with [buildWithClaudeText]. `null` leaves the button out.
 * @param startOpen shows the request right away, for when the owner already asked for it outside the app.
 */
@Composable
fun BuildWithClaudeButton(label: String, text: String?, startOpen: Boolean = false) {
    if (text == null || !isShown(ASK_CLAUDE_PART)) return
    var open by rememberSaveable { mutableStateOf(startOpen) }
    LabHued(LabHue.PINK) { LabSecondaryButton(label, onClick = { open = true }, icon = R.drawable.ic_ask_claude) }
    if (!open) return
    ShareDialog(
        title = label,
        hint = "This is everything that gets shared. Tap Share, pick Claude, and talk it through there. Once Claude is connected in Settings, its plan " +
            "shows up under Claude's suggestions on Today, and nothing changes until you approve it.",
        text = text,
    ) { open = false }
}

@Composable
private fun ShareDialog(title: String, hint: String, text: String, onClose: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LabHint(hint)
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shape = MaterialTheme.shapes.medium) {
                    Text(text, Modifier.fillMaxWidth().padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
                LabHint(KEEP_OUT_OF_TRAINING)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onClose()
                context.shareWithApp(text)
            }) { Text("Share") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

/** Belongs next to every button that shares something with Claude. */
const val KEEP_OUT_OF_TRAINING = "To keep your chats out of AI training, turn off \"Help improve our AI models\" in Claude's settings."

/**
 * Opens Android's share sheet. Show the owner everything that is in it first.
 *
 * @param picture of a `FileProvider`. Only the app that gets picked may read it. @param type what kind of picture it is.
 */
fun Context.shareWithApp(text: String?, picture: Uri? = null, type: String = "image/jpeg") {
    val share = Intent(Intent.ACTION_SEND).setType(if (picture == null) "text/plain" else type)
    if (text != null) share.putExtra(Intent.EXTRA_TEXT, text)
    if (picture != null) {
        share.putExtra(Intent.EXTRA_STREAM, picture).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        share.clipData = ClipData.newRawUri(null, picture)
    }
    startActivity(Intent.createChooser(share, null))
}

/** What goes to Claude: where the numbers come from, then [lines]. A `null` line is left out. */
fun askClaudeText(vararg lines: String?): String =
    (listOf("From The Lab, the app I track my food, weight, workouts and habits in. These are the numbers for my question.", "") + lines.filterNotNull())
        .joinToString("\n")

/** Like [askClaudeText], but starts with what Claude should make, and how it gets into the app. */
fun buildWithClaudeText(request: String, vararg lines: String?): String = (
    listOf(
        request,
        "When we agree, suggest it with the connector of The Lab, the app I track my training in, so that I can approve it there. If you don't have that connector, write it out for me instead.",
        "",
    ) + lines.filterNotNull()
    ).joinToString("\n")

/** Such as "Sat, Apr 5, 2031". Claude may read it on another day, so "today" is not enough. */
fun LocalDate.inFull(): String = format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US))

/**
 * A name from a food database or from typing, as one short line. It could hold text aimed at Claude, so it gets the
 * same cleaning as in the relay's `cleanText`.
 */
fun String.asName(most: Int): String {
    val clean = Normalizer.normalize(this, Normalizer.Form.NFC)
        .replace(HIDDEN) { if (it.value.any { char -> char.isWhitespace() }) " " else "" }
        .trim()
    return if (clean.codePointCount(0, clean.length) <= most) clean else clean.substring(0, clean.offsetByCodePoints(0, most)).trim()
}

/** Everything invisible, and every kind of space and line break. */
private val HIDDEN = Regex("[\\p{C}\\p{Z}]+")
