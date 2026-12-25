package com.thelab.core

import android.app.Application
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.CountDownLatch

@RunWith(RobolectricTestRunner::class)
class BackgroundTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Test
    fun stoppingWaitsForTheWorkToEnd() {
        assertSame(Background.of(app), Background.of(app))
        val started = CountDownLatch(1)
        var ended = 0
        Background.of(app).launch {
            try {
                started.countDown()
                awaitCancellation()
            } finally {
                Thread.sleep(200)
                ended++
            }
        }
        started.await()
        Background.stop(app)
        assertEquals(1, ended)
    }
}
