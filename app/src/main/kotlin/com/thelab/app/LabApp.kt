package com.thelab.app

import android.app.Application
import com.thelab.claude.ClaudeSync

/** Runs before any screen, and also when Android starts the app only to work in the background. */
class LabApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ClaudeSync.of(this).keepUpToDate()
    }
}
