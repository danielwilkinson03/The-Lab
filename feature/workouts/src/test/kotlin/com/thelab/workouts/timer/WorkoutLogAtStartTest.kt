package com.thelab.workouts.timer

import android.content.Context
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thelab.core.Background
import com.thelab.workouts.session.WorkoutLog
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class WorkoutLogAtStartTest {
    /** A tap on the timer's notification can need the workout log at the same moment as the first screen, which must not close the app. */
    @Test
    fun theFirstScreenCanReadTheWorkoutLogWhileTheNotificationAsksForItToo() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        RestTimer.of(app).keepUpToDate()
        val screen = Snapshot.takeMutableSnapshot()
        try {
            thread { WorkoutLog.of(app) }.join()
            screen.enter { assertNull(WorkoutLog.of(app).lastChange) }
        } finally {
            screen.dispose()
            Background.stop(app)
        }
    }
}
