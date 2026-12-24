package com.thelab.core.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thelab.core.data.LabStore
import com.thelab.core.data.Reader
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import java.time.LocalDate

/** What a screen read. [value] is `null` for a moment while it loads, and for as long as [unreadable] is true. */
class Saved<out T>(val value: T?, val unreadable: Boolean = false)

/**
 * Reads saved data for a screen, and again after every save or when a [keys] value changes. Damaged data shows as
 * [Saved.unreadable] instead of closing the app, so that Settings and its backup stay within reach.
 */
@Composable
fun <T : Any> rememberSaved(vararg keys: Any?, read: Reader.() -> T): Saved<T> {
    val app = LocalContext.current.applicationContext
    val saved by remember(app, *keys) {
        LabStore.of(app).watch(read)
            .map { Saved(it) }
            .retryWhen { _, _ ->
                emit(Saved(null, unreadable = true))
                delay(5000)
                true
            }
    }.collectAsStateWithLifecycle(Saved(null))
    return saved
}

/** Show this when [Saved.unreadable] is true. */
@Composable
fun LabUnreadable() = LabHint("Your saved data can't be read right now. Nothing was deleted, and the app won't delete it.")

/** Today's date. Changes at midnight, and is checked again whenever the owner comes back to the app. */
@Composable
fun rememberToday(): LocalDate {
    var today by remember { mutableStateOf(LocalDate.now()) }
    val context = LocalContext.current
    LifecycleResumeEffect(context) {
        today = LocalDate.now()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                today = LocalDate.now()
            }
        }
        val changes = IntentFilter(Intent.ACTION_DATE_CHANGED).apply { addAction(Intent.ACTION_TIMEZONE_CHANGED) }
        context.registerReceiver(receiver, changes, Context.RECEIVER_NOT_EXPORTED)
        onPauseOrDispose { context.unregisterReceiver(receiver) }
    }
    return today
}
