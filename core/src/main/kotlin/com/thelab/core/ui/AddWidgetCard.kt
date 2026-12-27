package com.thelab.core.ui

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** For Settings: adds [widget] to the Home Screen without searching for it in the phone's own list. */
@Composable
fun AddWidgetCard(title: String, text: String, button: String, widget: Class<out AppWidgetProvider>) {
    val context = LocalContext.current
    val manager: AppWidgetManager = AppWidgetManager.getInstance(context) ?: return
    if (!manager.isRequestPinAppWidgetSupported) return
    LabCard(title = title, icon = LabIcons.widget) {
        LabHint(text)
        LabSecondaryButton(
            button,
            onClick = { manager.requestPinAppWidget(ComponentName(context, widget), null, null) },
            modifier = Modifier.padding(top = 8.dp),
            icon = LabIcons.add,
        )
    }
}
