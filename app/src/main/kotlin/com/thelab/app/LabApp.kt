package com.thelab.app

import android.app.Application
import com.thelab.claude.ClaudeSync
import com.thelab.core.Background
import com.thelab.core.ui.ShareCards
import com.thelab.food.photo.MealPhotos
import com.thelab.food.targets.WeeklyTargets
import com.thelab.food.today.FoodWidgets
import com.thelab.food.usual.UsualMealAsks
import com.thelab.habits.HabitsOutside
import com.thelab.workouts.timer.RestTimer

/** Runs before any screen, and also when Android starts the app only to work in the background. */
class LabApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ClaudeSync.of(this).keepUpToDate()
        AutoBackup.of(this).keepUpToDate()
        WeekReady.keepUpToDate(this)
        ExperimentMornings.keepUpToDate(this)
        WeeklyTargets.keepUpToDate(this)
        FoodWidgets.keepUpToDate(this)
        UsualMealAsks.keepUpToDate(this)
        MealPhotos.deleteOld(this)
        ShareCards.deleteOld(this)
        HabitsOutside.keepUpToDate(this)
        RestTimer.of(this).keepUpToDate()
    }

    /** Only tests get here. A phone ends the process instead. */
    override fun onTerminate() {
        Background.stop(this)
        super.onTerminate()
    }
}
