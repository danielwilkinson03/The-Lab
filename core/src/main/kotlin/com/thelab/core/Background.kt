package com.thelab.core

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** Where the app does work that must go on when a screen closes, such as redrawing a widget after a save. */
object Background {
    private val one = OnePerApp { CoroutineScope(SupervisorJob() + Dispatchers.Default) }

    fun of(context: Context): CoroutineScope = one.of(context)

    /**
     * Stops all of it, and waits until it has. Only for the end of a test's app: a phone just ends the process.
     * Without this, the work would go on during the next test, and fail there because its app is gone.
     */
    fun stop(context: Context) = runBlocking {
        withTimeoutOrNull(5_000) { of(context).coroutineContext.job.cancelAndJoin() }
        Unit
    }
}
