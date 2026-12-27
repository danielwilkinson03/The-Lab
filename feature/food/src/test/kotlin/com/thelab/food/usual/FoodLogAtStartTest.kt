package com.thelab.food.usual

import android.content.Context
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thelab.core.Background
import com.thelab.food.log.FoodLog
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class FoodLogAtStartTest {
    /** The work for the notification can need the food log at the same moment as the first screen, which must not close the app. */
    @Test
    fun theFirstScreenCanReadTheFoodLogWhileTheNotificationAsksForItToo() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        UsualMealAsks.keepUpToDate(app)
        val screen = Snapshot.takeMutableSnapshot()
        try {
            thread { FoodLog.of(app) }.join()
            screen.enter { assertNull(FoodLog.of(app).lastChange) }
        } finally {
            screen.dispose()
            Background.stop(app)
        }
    }
}
