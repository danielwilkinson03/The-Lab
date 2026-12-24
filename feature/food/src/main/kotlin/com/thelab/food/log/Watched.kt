package com.thelab.food.log

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.thelab.core.data.LabStore
import com.thelab.core.data.Reader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn

const val CANT_READ = "Your saved data can't be read right now. Nothing was deleted, and the app won't delete it."

/** [value] is `null` until it is first read. [failed] when the saved data can't be read. */
data class Watched<T>(val value: T?, val failed: Boolean = false)

/**
 * Reads saved data for a screen and keeps it up to date. It survives leaving the screen, so coming back shows
 * the page where it was. [key] names what [read] depends on. [prepare] is for slower work on what was read.
 */
@Composable
fun <A, B> watch(key: String, read: Reader.() -> A, prepare: suspend (A) -> B): Watched<B> {
    val app = LocalContext.current.applicationContext
    val model = viewModel(key = key) { WatchModel(LabStore.of(app), read, prepare) }
    val state by model.state.collectAsStateWithLifecycle()
    @Suppress("UNCHECKED_CAST") // The key belongs to one call, so the model is always the one made here.
    return state as Watched<B>
}

@Composable
fun <A> watch(key: String, read: Reader.() -> A): Watched<A> = watch(key, read) { it }

private class WatchModel<A, B>(store: LabStore, read: Reader.() -> A, prepare: suspend (A) -> B) : ViewModel() {
    val state = store.watch(read)
        .map { Watched(prepare(it)) }
        .retryWhen { _, _ ->
            // Damaged data must not close the app: Settings, where a backup can be restored, is still needed.
            emit(Watched(null, failed = true))
            delay(5000)
            true
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Watched(null))
}
