package com.thelab.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.thelab.claude.ClaudeSync
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.link
import com.thelab.core.ui.LabTheme
import com.thelab.food.FoodFeature
import com.thelab.food.targets.WeeklyTargets
import com.thelab.habits.HabitsFeature
import com.thelab.weight.WeightFeature
import com.thelab.workouts.WorkoutsFeature

/** Every feature in the app, hidden or not, in the order of the tabs. */
internal val FEATURES = listOf(FoodFeature, WeightFeature, WorkoutsFeature, HabitsFeature)

class MainActivity : ComponentActivity() {
    /** Where a widget or shortcut asked to go, until the app has gone there. */
    private var link by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // When Android brings the app back where it was, the link was already followed.
        if (savedInstanceState == null) link = intent.link
        val visibility = FeatureVisibility.load(this)
        setContent {
            CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
                KeepShortcuts(FEATURES)
                LabTheme { LabShell(FEATURES, link, onLinkOpened = { link = null }) }
            }
        }
    }

    /** Also when coming back: a new week may have begun, or a chat with Claude may just have suggested something. */
    override fun onStart() {
        super.onStart()
        ClaudeSync.of(this).checkSuggestions()
        WeeklyTargets.look(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.link?.let { link = it }
    }
}
