package com.thelab.core

import android.annotation.SuppressLint
import android.content.Context
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Something the app has only one of, made the first time it is needed.
 *
 * Tests start many apps in turn, and work left over from an earlier one may still ask for its own. That must not give
 * the next app a second one, whose screens would miss what happens in the first. So each app keeps the one it has for
 * as long as anything uses it.
 */
class OnePerApp<T : Any>(private val make: (app: Context) -> T) {
    @SuppressLint("StaticFieldLeak") // Only ever holds the app itself.
    private var current: Pair<Context, T>? = null
    private val inUse = WeakHashMap<Context, WeakReference<T>>()

    @Synchronized
    fun of(context: Context): T {
        val app = context.applicationContext
        current?.let { (owner, one) -> if (owner === app) return one }
        val one = inUse[app]?.get() ?: make(app).also { inUse[app] = WeakReference(it) }
        return one.also { current = app to it }
    }
}
