package com.thelab.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.ui.LabTheme
import com.thelab.food.FoodFeature
import com.thelab.habits.HabitsFeature
import com.thelab.weight.WeightFeature
import com.thelab.workouts.WorkoutsFeature

/** Every feature in the app, hidden or not, in the order of the tabs. */
private val features = listOf(FoodFeature, WeightFeature, WorkoutsFeature, HabitsFeature)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val visibility = FeatureVisibility.load(this)
        setContent {
            CompositionLocalProvider(LocalFeatureVisibility provides visibility) {
                LabTheme { LabShell(features) }
            }
        }
    }
}
