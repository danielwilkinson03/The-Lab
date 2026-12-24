package com.thelab.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.thelab.core.ui.LabTheme
import com.thelab.food.FoodFeature
import com.thelab.habits.HabitsFeature
import com.thelab.workouts.WorkoutsFeature

/** Every feature in the app, in the order of the tabs. */
private val features = listOf(FoodFeature, WorkoutsFeature, HabitsFeature)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            LabTheme { LabShell(features) }
        }
    }
}
