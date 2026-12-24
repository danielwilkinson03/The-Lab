package com.thelab.core.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.thelab.core.LocalUnsavedWork

/**
 * Asks before a form is closed while something in it is [changed]: by the back gesture, a tap on its own tab, or
 * the form's own back arrow.
 *
 * @return what the form's own back arrow should do.
 */
@Composable
fun confirmLeaving(changed: Boolean, onLeave: () -> Unit): () -> Unit {
    var asking by rememberSaveable { mutableStateOf(false) }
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
