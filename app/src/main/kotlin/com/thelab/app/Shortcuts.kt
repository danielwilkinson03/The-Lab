package com.thelab.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.thelab.core.FeaturePart
import com.thelab.core.LabFeature
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.publishShortcuts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val SHORTCUTS_PART = FeaturePart("app.shortcuts", "Shortcuts on the app's icon", "Hold the icon on your Home Screen to scan food, weigh in or start a workout")

/** Keeps what holding the app's icon offers the same as what is shown in the app. */
@Composable
fun KeepShortcuts(features: List<LabFeature>) {
    val context = LocalContext.current
    val visibility = LocalFeatureVisibility.current
    val all = features.flatMap { it.shortcuts }
    val usable = features.filter { visibility.isShown(it.id) }.flatMap { it.shortcuts }.filter { it.part == null || visibility.isShown(it.part!!.id) }
    val offered = if (visibility.isShown(SHORTCUTS_PART.id)) usable else emptyList()
    LaunchedEffect(usable, offered) {
        withContext(Dispatchers.Default) { publishShortcuts(context, all, usable, offered) }
    }
}
